package com.example.ui

import android.app.Application
import androidx.compose.runtime.Immutable
import androidx.lifecycle.*
import com.example.data.engine.*
import com.example.data.local.*
import com.example.data.registry.*
import com.example.shizuku.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.*

enum class BackgroundAppFilter(val labelZh: String) { ALL("全部"), RUNNING("运行中"), UNOPTIMIZED("电池未受限"), THIRD_PARTY("第三方"), RESTRICTED("已限制") }
enum class LaunchGateState { CHECKING, READY, SETUP_REQUIRED }
@Immutable data class TunerUiState(
    val launchGateState: LaunchGateState = LaunchGateState.CHECKING, val bypassedGate: Boolean = false, val deviceProfile: DeviceTelemetryProfile? = null,
    val shizukuStatus: ShizukuStatus = ShizukuStatus.NOT_INSTALLED, val systemSettings: List<LiveSystemSettingState> = emptyList(),
    val smartManagerFeatures: List<SmartManagerFeatureState> = emptyList(), val managedApps: List<ManagedAppState> = emptyList(),
    val bloatwareItems: List<DetectedBloatwareState> = emptyList(), val telemetryItems: List<DetectedTelemetryState> = emptyList(),
    val shakeAdApps: List<DetectedShakeAdAppState> = emptyList(), val allSnapshots: List<OperationSnapshotEntity> = emptyList(),
    val activeSnapshots: List<OperationSnapshotEntity> = emptyList(), val installedBloatCount: Int = 0, val activeTelemetryCount: Int = 0,
    val activeShakeAdRiskCount: Int = 0, val restrictedClipboardCount: Int = 0, val restrictedNetworkCount: Int = 0, val preExistingModifiedCount: Int = 0,
    val preferences: TunerPreferences = TunerPreferences(), val isScanning: Boolean = true, val isBusy: Boolean = false, val lastScanAtMillis: Long = 0L,
    val selectedSettingSubcategory: SettingSubcategory? = null, val appSearchQuery: String = "", val appFilter: BackgroundAppFilter = BackgroundAppFilter.ALL,
    val componentSearchQuery: String = "", val exportedScriptText: String? = null, val latestOutcome: OperationActionOutcome? = null
)

class TunerViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = TunerRepository(application, AppDatabase.getInstance(application).operationSnapshotDao(), ShizukuBridge(application), DeviceInspector(application))
    private val shizukuBridge = repository.shizukuBridge; private val prefsRepository = TunerPreferencesRepository(application)
    private val _uiState = MutableStateFlow(TunerUiState()); val uiState: StateFlow<TunerUiState> = _uiState.asStateFlow()
    private val _thermalState = MutableStateFlow(ThermalDiagnosticSnapshot()); val thermalState: StateFlow<ThermalDiagnosticSnapshot> = _thermalState.asStateFlow()
    private val inspectMutex = Mutex(); private var lastShizukuScanned = false; private var hasCompletedAnyScan = false

    init {
        shizukuBridge.register()
        when (val s = shizukuBridge.refreshStatus()) {
            ShizukuStatus.READY -> _uiState.update { it.copy(shizukuStatus = s, launchGateState = LaunchGateState.READY) }
            ShizukuStatus.NOT_INSTALLED -> _uiState.update { it.copy(shizukuStatus = s, launchGateState = LaunchGateState.SETUP_REQUIRED) }
            else -> viewModelScope.launch { delay(120L); if (_uiState.value.launchGateState == LaunchGateState.CHECKING) syncShizukuStatus(shizukuBridge.refreshStatus(), false) }
        }
        viewModelScope.launch { shizukuBridge.status.collectLatest { syncShizukuStatus(it) } }
        viewModelScope.launch { prefsRepository.preferences.collectLatest { p -> _uiState.update { it.copy(preferences = p) } } }
        viewModelScope.launch {
            repository.allSnapshots.collectLatest { snaps ->
                _uiState.update { it.copy(allSnapshots = snaps, activeSnapshots = snaps.filter { s -> s.status == OperationStatus.APPLIED }) }
                val ready = _uiState.value.shizukuStatus == ShizukuStatus.READY
                if ((!ready || lastShizukuScanned) && !(ready && !hasCompletedAnyScan)) refreshInspection(snaps, false)
            }
        }
    }
    override fun onCleared() { super.onCleared(); shizukuBridge.unregister() }

    private suspend fun syncShizukuStatus(st: ShizukuStatus, allowChecking: Boolean = true) {
        val ready = st == ShizukuStatus.READY
        _uiState.update { it.copy(shizukuStatus = st, launchGateState = when { ready -> LaunchGateState.READY; allowChecking && it.launchGateState == LaunchGateState.CHECKING -> LaunchGateState.CHECKING; else -> LaunchGateState.SETUP_REQUIRED }) }
        if (ready && !lastShizukuScanned) { lastShizukuScanned = true; refreshInspection(_uiState.value.allSnapshots, true) }
    }
    fun onResumeRefresh() = viewModelScope.launch {
        syncShizukuStatus(shizukuBridge.refreshStatus()); val s = _uiState.value
        if (s.preferences.autoLockSettings && s.activeSnapshots.isNotEmpty() && hasCompletedAnyScan) refreshInspection(s.allSnapshots, false, checkDrift = true) else refreshThermalOnly()
    }
    fun recheckEnvironment() = viewModelScope.launch {
        _uiState.update { it.copy(isScanning = true) }; val st = shizukuBridge.refreshStatus(); val ready = st == ShizukuStatus.READY
        _uiState.update { it.copy(shizukuStatus = st, launchGateState = if (ready) LaunchGateState.READY else LaunchGateState.SETUP_REQUIRED, isScanning = ready) }
        if (ready) { lastShizukuScanned = true; refreshInspection(_uiState.value.allSnapshots, true) }
    }
    fun refreshAll(userInitiated: Boolean = true) = viewModelScope.launch {
        _uiState.update { it.copy(isScanning = true) }; lastShizukuScanned = shizukuBridge.refreshStatus() == ShizukuStatus.READY; refreshInspection(_uiState.value.allSnapshots, true)
        if (userInitiated) _uiState.update { val msg = if (it.preExistingModifiedCount > 0) "本机扫描完成：发现 ${it.preExistingModifiedCount} 项重装前或系统内已修改的生效调校，支持直接还原或接管进账本" else "本机扫描完成：已探测 ${it.managedApps.size} 款应用、${it.systemSettings.size} 项系统参数及遥测/摇一摇特征"; it.copy(isScanning = false, lastScanAtMillis = System.currentTimeMillis(), latestOutcome = OperationActionOutcome(true, msg, execMode())) }
    }
    fun refreshThermalOnly() = viewModelScope.launch { val s = _uiState.value; _thermalState.value = repository.inspector.inspectThermalDiagnostics(shizukuBridge, s.managedApps, s.systemSettings, s.smartManagerFeatures, s.activeTelemetryCount) }

    private suspend fun refreshInspection(snapshots: List<OperationSnapshotEntity>, forceRescan: Boolean, checkDrift: Boolean = forceRescan) = inspectMutex.withLock {
        val active = snapshots.filter { it.status == OperationStatus.APPLIED }; val keyMap = HashMap<String, Long>(active.size * 2); val netModes = HashMap<String, AppNetworkMode>()
        for (s in active) { keyMap[s.operationKey] = s.id; if (s.operationKey.startsWith("net:") && s.operationKey != "net:global_data_saver") netModes[s.operationKey.removePrefix("net:")] = if (s.appliedValue == "block-all") AppNetworkMode.BLOCK_ALL else AppNetworkMode.RESTRICT_BACKGROUND }
        var b = repository.inspector.inspectAllFast(keyMap, shizukuBridge, forceRescan, netModes); var restoredDrift = 0
        if (checkDrift && _uiState.value.preferences.autoLockSettings && active.isNotEmpty()) { restoredDrift = repository.verifyAndLockDriftedSettings(active, b.settings, b.smartManager); if (restoredDrift > 0) b = repository.inspector.inspectAllFast(keyMap, shizukuBridge, false, netModes) }
        hasCompletedAnyScan = true; val activeTel = b.telemetry.count { it.isInstalled && it.isEnabled }
        _thermalState.value = repository.inspector.inspectThermalDiagnostics(shizukuBridge, b.apps, b.settings, b.smartManager, activeTel)
        _uiState.update { cur ->
            val pre = b.settings.count { it.isDifferentFromDefault && !it.isModifiedByUser } + b.smartManager.count { it.isModifiedOutsideDb } + b.bloat.count { it.isInstalled && !it.isEnabled && it.appliedSnapshotId == null } + b.telemetry.count { it.isInstalled && !it.isEnabled && it.appliedSnapshotId == null } + b.shakeAds.count { it.isDisabledByTuner && it.appliedSnapshotId == null } + b.apps.count { it.isBackgroundRestrictedByTuner && it.appliedSnapshotId == null } + b.apps.count { it.isClipboardRestrictedByTuner && it.clipboardSnapshotId == null } + b.apps.count { it.isNetworkRestrictedByTuner && it.networkSnapshotId == null }
            cur.copy(deviceProfile = b.profile, systemSettings = b.settings, smartManagerFeatures = b.smartManager, managedApps = b.apps, bloatwareItems = b.bloat, telemetryItems = b.telemetry, shakeAdApps = b.shakeAds, installedBloatCount = b.bloat.count { it.isInstalled && it.isEnabled }, activeTelemetryCount = activeTel, activeShakeAdRiskCount = b.shakeAds.count { !it.isDisabledByTuner && it.riskTier != ShakeAdRiskTier.LOW }, restrictedClipboardCount = b.apps.count { it.isClipboardRestrictedByTuner }, restrictedNetworkCount = b.apps.count { it.isNetworkRestrictedByTuner }, preExistingModifiedCount = pre, isScanning = false, lastScanAtMillis = System.currentTimeMillis(), latestOutcome = if (restoredDrift > 0) OperationActionOutcome(true, "锁固守护：检测到系统重置了 $restoredDrift 项已调校参数（如 0.5x 动画倍速），已自动恢复锁定", execMode()) else cur.latestOutcome)
        }
    }

    private fun runAct(rebind: Boolean = false, block: suspend () -> OperationActionOutcome) = viewModelScope.launch { _uiState.update { it.copy(isBusy = true) }; val out = block(); _uiState.update { it.copy(isBusy = false, latestOutcome = out) }; if (rebind) refreshInspection(_uiState.value.allSnapshots, false, false) }
    private fun execMode() = if (_uiState.value.shizukuStatus == ShizukuStatus.READY) ExecutionMode.SHIZUKU else ExecutionMode.GUIDED_STAGE
    fun continueOfflinePreview() = _uiState.update { it.copy(bypassedGate = true) }
    fun applySystemSetting(d: SystemSettingDefinition, v: String) = runAct { repository.applySystemSetting(d, v) }
    fun restoreSettingDefault(d: SystemSettingDefinition) = runAct(true) { repository.restoreSystemSettingDefault(d) }
    fun toggleSmartManagerFeature(f: SmartManagerFeatureState, on: Boolean) = runAct(true) { repository.toggleSmartManagerFeature(f, on) }
    fun toggleBackgroundRestriction(a: ManagedAppState, r: Boolean) = runAct(!r && a.appliedSnapshotId == null) { repository.toggleBackgroundRestriction(a.packageName, a.appName, r) }
    fun toggleClipboardPermission(a: ManagedAppState, r: Boolean) = runAct(!r && a.clipboardSnapshotId == null) { repository.toggleClipboardPermission(a.packageName, a.appName, r) }
    fun setNetworkMode(a: ManagedAppState, m: AppNetworkMode) = runAct(m == AppNetworkMode.ALLOW && a.networkSnapshotId == null) { repository.setAppNetworkMode(a.packageName, a.appName, a.uid, m) }
    fun toggleGlobalDataSaver(on: Boolean) = runAct(true) { repository.toggleGlobalDataSaver(on) }
    fun disableShakeAd(a: DetectedShakeAdAppState) = runAct(true) { repository.disableShakeAdBehavior(a) }
    fun restoreShakeAd(a: DetectedShakeAdAppState) = runAct(true) { repository.restoreShakeAdBehavior(a) }
    fun forceStopApp(pkg: String, name: String) = runAct(true) { repository.forceStopApp(pkg, name) }
    fun disableBloatware(i: DetectedBloatwareState) = runAct { repository.stopAndDisableComponent(i.packageName, i.installedAppLabel ?: i.titleZh, OperationCategory.BLOATWARE_AD) }
    fun disableTelemetry(i: DetectedTelemetryState) = runAct { repository.stopAndDisableComponent(i.packageName, i.titleZh, OperationCategory.CARRIER_TELEMETRY) }
    fun restorePackageComponent(pkg: String, title: String) = runAct(true) { repository.restorePackageComponent(pkg, title) }
    fun applyPreset(id: String) = runAct(true) { repository.applyPreset(id) }
    fun enableDeepPowerSaving() = runAct(true) { repository.enableDeepPowerSaving(_uiState.value.managedApps) }
    fun undoSnapshot(id: Long) = runAct(true) { repository.undoSnapshot(id) }
    fun redoSnapshot(id: Long) = runAct(true) { repository.redoSnapshot(id) }
    fun undoAllApplied() = runAct(true) { repository.undoAllApplied() }
    fun syncPreExistingChangesToLedger() = runAct { val s = _uiState.value; repository.syncPreExistingChangesToLedger(s.systemSettings, s.smartManagerFeatures, s.bloatwareItems, s.telemetryItems, s.shakeAdApps, s.managedApps) }
    fun batchRestrictThirdPartyClipboard() = runAct { repository.batchRestrictThirdPartyClipboard(_uiState.value.managedApps) }
    fun batchDisableHighRiskShakeAds() = runAct(true) { repository.batchDisableHighRiskShakeAds(_uiState.value.shakeAdApps) }
    fun batchDisableSafeBloatware() = runAct { repository.batchDisableComponents(_uiState.value.bloatwareItems.filter { it.isInstalled && it.isEnabled && it.riskLevel == ComponentRiskLevel.SAFE && it.appliedSnapshotId == null }.map { Triple(it.packageName, it.installedAppLabel ?: it.titleZh, OperationCategory.BLOATWARE_AD) }, "当前设备上没有可批量停用的安全预装/广告组件", "已批量可逆停用 %d 项安全预装与广告组件") }
    fun batchDisableSafeTelemetry() = runAct { repository.batchDisableComponents(_uiState.value.telemetryItems.filter { it.isInstalled && it.isEnabled && it.riskLevel == ComponentRiskLevel.SAFE && it.appliedSnapshotId == null }.map { Triple(it.packageName, it.titleZh, OperationCategory.CARRIER_TELEMETRY) }, "未检测到处于启用状态的安全级遥测组件", "已批量停止并冻结 %d 项安全级运营商与系统遥测组件") }
    fun clearUndoneHistory() = viewModelScope.launch { repository.clearUndoneHistory() }
    fun exportUndoScript() = viewModelScope.launch { _uiState.update { it.copy(exportedScriptText = repository.buildUndoScriptText()) } }
    fun dismissExportedScript() = _uiState.update { it.copy(exportedScriptText = null) }
    fun requestShizukuPermission() { shizukuBridge.requestPermission(); recheckEnvironment() }
    fun setSettingSubcategoryFilter(s: SettingSubcategory?) = _uiState.update { it.copy(selectedSettingSubcategory = s) }
    fun setAppSearchQuery(q: String) = _uiState.update { it.copy(appSearchQuery = q) }
    fun setAppFilter(f: BackgroundAppFilter) = _uiState.update { it.copy(appFilter = f) }
    fun setComponentSearchQuery(q: String) = _uiState.update { it.copy(componentSearchQuery = q) }
    fun setOnlyShowInstalled(v: Boolean) = viewModelScope.launch { prefsRepository.setOnlyShowInstalled(v) }
    fun setAutoLockSettings(v: Boolean) = viewModelScope.launch { prefsRepository.setAutoLockSettings(v) }
    fun setThemeMode(m: ThemeModePreference) = viewModelScope.launch { prefsRepository.setThemeMode(m) }
    fun dismissOutcomeBanner() = _uiState.update { it.copy(latestOutcome = null) }
}
