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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.*
import java.util.concurrent.atomic.AtomicBoolean

enum class BackgroundAppFilter(val labelZh: String) { ALL("全部"), RUNNING("运行中"), UNOPTIMIZED("未优化"), THIRD_PARTY("第三方"), RESTRICTED("已管控") }
enum class LaunchGateState { CHECKING, READY, SETUP_REQUIRED }
@Immutable data class TunerUiState(
    val launchGateState: LaunchGateState = LaunchGateState.CHECKING, val bypassedGate: Boolean = false, val deviceProfile: DeviceTelemetryProfile? = null,
    val shizukuStatus: ShizukuStatus = ShizukuStatus.NOT_INSTALLED, val canWriteSecureSettings: Boolean = false, val systemSettings: List<LiveSystemSettingState> = emptyList(),
    val smartManagerFeatures: List<SmartManagerFeatureState> = emptyList(), val managedApps: List<ManagedAppState> = emptyList(),
    val bloatwareItems: List<DetectedBloatwareState> = emptyList(), val telemetryItems: List<DetectedTelemetryState> = emptyList(),
    val shakeAdApps: List<DetectedShakeAdAppState> = emptyList(), val allSnapshots: List<OperationSnapshotEntity> = emptyList(),
    val activeSnapshots: List<OperationSnapshotEntity> = emptyList(), val installedBloatCount: Int = 0, val activeTelemetryCount: Int = 0,
    val activeShakeAdRiskCount: Int = 0, val restrictedClipboardCount: Int = 0, val restrictedNetworkCount: Int = 0, val preExistingModifiedCount: Int = 0,
    val preferences: TunerPreferences = TunerPreferences(), val isScanning: Boolean = true, val isBusy: Boolean = false, val lastScanAtMillis: Long = 0L,
    val selectedSettingSubcategory: SettingSubcategory? = null, val purifyTab: Int = 0, val appSearchQuery: String = "", val appFilter: BackgroundAppFilter = BackgroundAppFilter.ALL,
    val componentSearchQuery: String = "", val exportedScriptText: String? = null, val latestOutcome: OperationActionOutcome? = null
)

class TunerViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = TunerRepository(application, AppDatabase.getInstance(application).operationSnapshotDao(), ShizukuBridge(application), DeviceInspector(application))
    private val shizukuBridge = repository.shizukuBridge; private val prefsRepository = TunerPreferencesRepository(application)
    private val _uiState = MutableStateFlow(TunerUiState(deviceProfile = repository.inspector.readDeviceProfile(), canWriteSecureSettings = repository.inspector.canWriteSecureSettings())); val uiState: StateFlow<TunerUiState> = _uiState.asStateFlow()
    private val _thermalState = MutableStateFlow(ThermalDiagnosticSnapshot()); val thermalState: StateFlow<ThermalDiagnosticSnapshot> = _thermalState.asStateFlow()
    private val _restoreProgress = MutableStateFlow<RestoreProgressState?>(null); val restoreProgress: StateFlow<RestoreProgressState?> = _restoreProgress.asStateFlow()
    private val cancelRestoreFlag = AtomicBoolean(false)
    private val inspectMutex = Mutex(); private var lastShizukuScanned = false; private var hasCompletedAnyScan = false

    init {
        shizukuBridge.register()
        when (val s = shizukuBridge.refreshStatus()) {
            ShizukuStatus.READY -> _uiState.update { it.copy(shizukuStatus = s, launchGateState = LaunchGateState.READY) }
            else -> viewModelScope.launch {
                val settled = shizukuBridge.awaitBinderAndRefresh(550L)
                syncShizukuStatus(settled, allowChecking = false)
            }
        }
        viewModelScope.launch { shizukuBridge.status.collect { st -> viewModelScope.launch { syncShizukuStatus(st) } } }
        viewModelScope.launch {
            uiState.map { it.launchGateState == LaunchGateState.SETUP_REQUIRED && !it.bypassedGate }.distinctUntilChanged().collectLatest { watching ->
                if (watching) while (isActive) {
                    delay(1400L)
                    val st = shizukuBridge.refreshStatus()
                    if (st == ShizukuStatus.READY) { syncShizukuStatus(st, allowChecking = false); break }
                }
            }
        }
        viewModelScope.launch { prefsRepository.preferences.collectLatest { p -> _uiState.update { it.copy(preferences = p) } } }
        viewModelScope.launch {
            repository.allSnapshots.collectLatest { snaps ->
                _uiState.update { it.copy(allSnapshots = snaps, activeSnapshots = snaps.filter { s -> s.status == OperationStatus.APPLIED }) }
                val ready = _uiState.value.shizukuStatus == ShizukuStatus.READY
                if ((!ready || lastShizukuScanned) && !(ready && !hasCompletedAnyScan)) refreshInspection(snaps, forceRescan = false, checkDrift = false, refreshThermal = false)
            }
        }
    }
    override fun onCleared() { super.onCleared(); shizukuBridge.unregister() }

    private suspend fun syncShizukuStatus(st: ShizukuStatus, allowChecking: Boolean = true) {
        val ready = st == ShizukuStatus.READY
        _uiState.update { it.copy(shizukuStatus = st, launchGateState = when { ready -> LaunchGateState.READY; allowChecking && it.launchGateState == LaunchGateState.CHECKING -> LaunchGateState.CHECKING; else -> LaunchGateState.SETUP_REQUIRED }) }
        if (ready && !lastShizukuScanned) { lastShizukuScanned = true; refreshInspection(_uiState.value.allSnapshots, forceRescan = true) }
    }
    fun onResumeRefresh() = viewModelScope.launch {
        val st = if (_uiState.value.shizukuStatus == ShizukuStatus.READY) shizukuBridge.refreshStatus() else shizukuBridge.awaitBinderAndRefresh(450L)
        syncShizukuStatus(st, allowChecking = false); val s = _uiState.value
        val profileNow = repository.inspector.readDeviceProfile()
        _uiState.update { it.copy(deviceProfile = profileNow, canWriteSecureSettings = repository.inspector.canWriteSecureSettings()) }
        if (st == ShizukuStatus.READY && s.preferences.autoLockSettings && s.activeSnapshots.isNotEmpty() && hasCompletedAnyScan) refreshInspection(s.allSnapshots, forceRescan = false, checkDrift = true)
        else {
            if (!stReady(st) && s.bypassedGate) refreshInspection(s.allSnapshots, forceRescan = false, checkDrift = false, refreshThermal = true)
            else refreshThermalOnly()
        }
    }
    private fun stReady(st: ShizukuStatus) = st == ShizukuStatus.READY

    fun recheckEnvironment() = viewModelScope.launch {
        _uiState.update { it.copy(isScanning = true) }
        val st = shizukuBridge.awaitBinderAndRefresh(900L); val ready = st == ShizukuStatus.READY
        syncShizukuStatus(st, allowChecking = false)
        if (!ready) _uiState.update { it.copy(isScanning = false) }
    }
    fun refreshAll(userInitiated: Boolean = true) = viewModelScope.launch {
        _uiState.update { it.copy(isScanning = true) }
        val ready = shizukuBridge.refreshStatus() == ShizukuStatus.READY
        lastShizukuScanned = ready
        refreshInspection(_uiState.value.allSnapshots, forceRescan = true)
        if (userInitiated) _uiState.update {
            val msg = if (!ready) "离线概览已刷新（仅展示本机可确定读取的系统状态）"
            else if (it.preExistingModifiedCount > 0) "扫描完成：发现 ${it.preExistingModifiedCount} 项系统内已有调校"
            else "扫描完成：已探测 ${it.managedApps.size} 款应用 · ${it.systemSettings.size} 项参数"
            it.copy(isScanning = false, lastScanAtMillis = System.currentTimeMillis(), latestOutcome = OperationActionOutcome(true, msg, execMode()))
        }
    }
    fun refreshThermalOnly() = viewModelScope.launch {
        val s = _uiState.value
        _thermalState.value = repository.inspector.inspectThermalDiagnostics(shizukuBridge, s.managedApps, s.systemSettings, s.smartManagerFeatures, s.activeTelemetryCount)
    }

    private suspend fun refreshInspection(snapshots: List<OperationSnapshotEntity>, forceRescan: Boolean, checkDrift: Boolean = forceRescan, refreshThermal: Boolean = forceRescan) = inspectMutex.withLock {
        val active = snapshots.filter { it.status == OperationStatus.APPLIED }; val keyMap = HashMap<String, Long>(active.size * 2); val netModes = HashMap<String, AppNetworkMode>()
        for (s in active) { keyMap[s.operationKey] = s.id; if (s.operationKey.startsWith("net:") && s.operationKey != "net:global_data_saver") netModes[s.operationKey.removePrefix("net:")] = if (s.appliedValue == "block-all") AppNetworkMode.BLOCK_ALL else AppNetworkMode.RESTRICT_BACKGROUND }
        val ready = shizukuBridge.isReadyFast()
        var b = repository.inspector.inspectAllFast(keyMap, shizukuBridge, forceRescan, netModes, ready); var restoredDrift = 0
        if (ready && checkDrift && _uiState.value.preferences.autoLockSettings && active.isNotEmpty()) {
            restoredDrift = repository.verifyAndLockDriftedSettings(active, b.settings, b.smartManager)
            if (restoredDrift > 0) b = repository.inspector.inspectAllFast(keyMap, shizukuBridge, false, netModes, true)
        }
        hasCompletedAnyScan = true; val activeTel = b.telemetry.count { it.isInstalled && it.isEnabled }
        if (refreshThermal || _thermalState.value.sampledAtMillis == 0L) {
            _thermalState.value = repository.inspector.inspectThermalDiagnostics(shizukuBridge, b.apps, b.settings, b.smartManager, activeTel)
        }
        val canSecure = repository.inspector.canWriteSecureSettings()
        _uiState.update { cur ->
            val pre = if (!ready) b.settings.count { it.isDifferentFromDefault && !it.isModifiedByUser }
            else b.settings.count { it.isDifferentFromDefault && !it.isModifiedByUser } + b.smartManager.count { it.isModifiedOutsideDb } + b.bloat.count { it.isInstalled && !it.isEnabled && it.appliedSnapshotId == null } + b.telemetry.count { it.isInstalled && !it.isEnabled && it.appliedSnapshotId == null } + b.shakeAds.count { it.isDisabledByTuner && it.appliedSnapshotId == null } + b.apps.count { it.isBackgroundRestrictedByTuner && it.appliedSnapshotId == null } + b.apps.count { it.isClipboardRestrictedByTuner && it.clipboardSnapshotId == null } + b.apps.count { it.isNetworkRestrictedByTuner && it.networkSnapshotId == null }
            cur.copy(deviceProfile = b.profile, canWriteSecureSettings = canSecure, systemSettings = b.settings, smartManagerFeatures = b.smartManager, managedApps = b.apps, bloatwareItems = b.bloat, telemetryItems = b.telemetry, shakeAdApps = b.shakeAds, installedBloatCount = b.bloat.count { it.isInstalled && it.isEnabled }, activeTelemetryCount = activeTel, activeShakeAdRiskCount = b.shakeAds.count { !it.isDisabledByTuner && it.riskTier != ShakeAdRiskTier.LOW }, restrictedClipboardCount = b.apps.count { it.isClipboardRestrictedByTuner }, restrictedNetworkCount = b.apps.count { it.isNetworkRestrictedByTuner }, preExistingModifiedCount = pre, isScanning = false, lastScanAtMillis = System.currentTimeMillis(), latestOutcome = if (restoredDrift > 0) OperationActionOutcome(true, "锁固守护：已自动恢复 $restoredDrift 项被系统重置的参数", execMode()) else cur.latestOutcome)
        }
    }

    private fun runAct(rebindDirect: Boolean = false, block: suspend () -> OperationActionOutcome) = viewModelScope.launch {
        _uiState.update { it.copy(isBusy = true) }
        val out = block()
        _uiState.update { it.copy(isBusy = false, latestOutcome = out) }
        if (rebindDirect && out.success) refreshInspection(_uiState.value.allSnapshots, forceRescan = false, checkDrift = false, refreshThermal = false)
    }
    private fun execMode() = if (_uiState.value.shizukuStatus == ShizukuStatus.READY) ExecutionMode.SHIZUKU else ExecutionMode.GUIDED_STAGE
    fun continueOfflinePreview() = viewModelScope.launch {
        _uiState.update { it.copy(bypassedGate = true) }
        refreshInspection(_uiState.value.allSnapshots, forceRescan = false, checkDrift = false, refreshThermal = true)
    }
    fun openEnvironmentGuide() = viewModelScope.launch {
        val st = shizukuBridge.awaitBinderAndRefresh(550L)
        if (st == ShizukuStatus.READY) syncShizukuStatus(st, allowChecking = false)
        else _uiState.update { it.copy(shizukuStatus = st, bypassedGate = false, launchGateState = LaunchGateState.SETUP_REQUIRED) }
    }
    fun applySystemSetting(d: SystemSettingDefinition, v: String) = runAct(true) { repository.applySystemSetting(d, v) }
    fun restoreSettingDefault(d: SystemSettingDefinition) = runAct(true) { repository.restoreSystemSettingDefault(d) }

    fun toggleSmartManagerFeature(f: SmartManagerFeatureState, on: Boolean) = runAct { repository.toggleSmartManagerFeature(f, on) }
    fun toggleBackgroundRestriction(a: ManagedAppState, r: Boolean) = runAct(!r && a.appliedSnapshotId == null) { repository.toggleBackgroundRestriction(a.packageName, a.appName, r) }
    fun toggleClipboardPermission(a: ManagedAppState, r: Boolean) = runAct(!r && a.clipboardSnapshotId == null) { repository.toggleClipboardPermission(a.packageName, a.appName, r) }
    fun setNetworkMode(a: ManagedAppState, m: AppNetworkMode) = runAct(m == AppNetworkMode.ALLOW && a.networkSnapshotId == null) { repository.setAppNetworkMode(a.packageName, a.appName, a.uid, m) }
    fun toggleGlobalDataSaver(on: Boolean) = runAct { repository.toggleGlobalDataSaver(on) }
    fun disableShakeAd(a: DetectedShakeAdAppState) = runAct { repository.disableShakeAdBehavior(a) }
    fun restoreShakeAd(a: DetectedShakeAdAppState) = runAct(a.appliedSnapshotId == null) { repository.restoreShakeAdBehavior(a) }
    fun forceStopApp(pkg: String, name: String) = runAct(true) { repository.forceStopApp(pkg, name) }
    fun disableBloatware(i: DetectedBloatwareState) = runAct { repository.stopAndDisableComponent(i.packageName, i.installedAppLabel ?: i.titleZh, OperationCategory.BLOATWARE_AD) }
    fun disableTelemetry(i: DetectedTelemetryState) = runAct { repository.stopAndDisableComponent(i.packageName, i.titleZh, OperationCategory.CARRIER_TELEMETRY) }
    fun restorePackageComponent(pkg: String, title: String) = runAct(true) { repository.restorePackageComponent(pkg, title) }
    fun applyPreset(id: String) = runAct { repository.applyPreset(id) }
    fun enableDeepPowerSaving() = runAct { repository.enableDeepPowerSaving(_uiState.value.managedApps) }
    fun undoSnapshot(id: Long) = runAct(true) { repository.undoSnapshot(id) }
    fun redoSnapshot(id: Long) = runAct(true) { repository.redoSnapshot(id) }
    fun undoAllApplied() = runAct(true) {
        cancelRestoreFlag.set(false)
        repository.undoAllApplied(
            onProgress = { _restoreProgress.value = it },
            isCancelled = { cancelRestoreFlag.get() }
        )
    }
    fun cancelRestoreAll() { cancelRestoreFlag.set(true) }
    fun dismissRestoreProgress() {
        if (_restoreProgress.value?.isRunning != true) _restoreProgress.value = null
    }
    fun syncPreExistingChangesToLedger() = runAct { val s = _uiState.value; repository.syncPreExistingChangesToLedger(s.systemSettings, s.smartManagerFeatures, s.bloatwareItems, s.telemetryItems, s.shakeAdApps, s.managedApps) }
    fun batchRestrictThirdPartyClipboard() = runAct { repository.batchRestrictThirdPartyClipboard(_uiState.value.managedApps) }
    fun batchDisableHighRiskShakeAds() = runAct { repository.batchDisableHighRiskShakeAds(_uiState.value.shakeAdApps) }
    fun batchDisableSafeBloatware() = runAct { repository.batchDisableComponents(_uiState.value.bloatwareItems.filter { it.isInstalled && it.isEnabled && it.riskLevel == ComponentRiskLevel.SAFE && it.appliedSnapshotId == null }.map { Triple(it.packageName, it.installedAppLabel ?: it.titleZh, OperationCategory.BLOATWARE_AD) }, "当前没有可批量停用的安全预装组件", "已批量停用 %d 项安全预装组件") }
    fun batchDisableSafeTelemetry() = runAct { repository.batchDisableComponents(_uiState.value.telemetryItems.filter { it.isInstalled && it.isEnabled && it.riskLevel == ComponentRiskLevel.SAFE && it.appliedSnapshotId == null }.map { Triple(it.packageName, it.titleZh, OperationCategory.CARRIER_TELEMETRY) }, "当前没有活跃的安全级遥测组件", "已批量停用 %d 项安全级遥测组件") }
    fun clearUndoneHistory() = viewModelScope.launch { repository.clearUndoneHistory() }
    fun exportUndoScript() = viewModelScope.launch { _uiState.update { it.copy(exportedScriptText = repository.buildUndoScriptText()) } }
    fun dismissExportedScript() = _uiState.update { it.copy(exportedScriptText = null) }
    fun requestShizukuPermission() = viewModelScope.launch {
        val st = shizukuBridge.requestPermission()
        if (st == ShizukuStatus.READY) syncShizukuStatus(st, allowChecking = false) else _uiState.update { it.copy(shizukuStatus = st) }
    }
    fun setSettingSubcategoryFilter(s: SettingSubcategory?) = _uiState.update { it.copy(selectedSettingSubcategory = s) }
    fun setPurifyTab(tab: Int) = _uiState.update { it.copy(purifyTab = tab.coerceIn(0, 3)) }
    fun setAppSearchQuery(q: String) = _uiState.update { it.copy(appSearchQuery = q) }
    fun setAppFilter(f: BackgroundAppFilter) = _uiState.update { it.copy(appFilter = f) }
    fun setComponentSearchQuery(q: String) = _uiState.update { it.copy(componentSearchQuery = q) }
    fun setOnlyShowInstalled(v: Boolean) = viewModelScope.launch { prefsRepository.setOnlyShowInstalled(v) }
    fun setAutoLockSettings(v: Boolean) = viewModelScope.launch { prefsRepository.setAutoLockSettings(v) }
    fun setShowDetails(v: Boolean) = viewModelScope.launch { prefsRepository.setShowDetails(v) }
    fun setThemeMode(m: ThemeModePreference) = viewModelScope.launch { prefsRepository.setThemeMode(m) }
    fun dismissOutcomeBanner() = _uiState.update { it.copy(latestOutcome = null) }
}
