package com.example.data.engine

import android.Manifest
import android.app.ActivityManager
import android.content.*
import android.content.pm.*
import android.net.ConnectivityManager
import android.os.*
import android.provider.Settings
import android.telephony.TelephonyManager
import com.example.data.local.OperationSnapshotEntity
import com.example.data.registry.*
import com.example.shizuku.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.*
import java.io.File
import java.util.Locale

enum class AppNetworkMode(val labelZh: String, val badgeZh: String) { ALLOW("允许联网", "正常联网"), RESTRICT_BACKGROUND("限制后台", "已限制后台联网"), BLOCK_ALL("完全断网", "已完全禁止联网 (Chain 3)") }
enum class ThermalSeverity(val labelZh: String) { COOL("温度清凉"), NORMAL("温控正常"), WARM("轻微发热"), HOT("明显发热"), CRITICAL("高温限频") }
enum class ThermalActionTarget { POWER_SAVER, BACKGROUND_APPS, SYSTEM_SETTINGS, COMPONENTS }
data class HeatingSuggestion(val titleZh: String, val detailZh: String, val actionLabelZh: String? = null, val actionTarget: ThermalActionTarget? = null)
data class ThermalDiagnosticSnapshot(
    val cpuTempC: Float? = null, val motherboardTempC: Float? = null, val gpuTempC: Float? = null, val batteryTempC: Float? = null, val skinTempC: Float? = null,
    val cpuSensorSource: String? = null, val motherboardSensorSource: String? = null, val isCharging: Boolean = false, val chargeTypeLabel: String = "电池供电",
    val batteryLevelPct: Int = -1, val powerThermalStatus: Int = 0, val thermalStatusLabelZh: String = "正常", val thermalHeadroom: Float? = null,
    val severity: ThermalSeverity = ThermalSeverity.NORMAL, val heatingCauses: List<String> = emptyList(), val suggestions: List<HeatingSuggestion> = emptyList(), val sampledAtMillis: Long = 0L
)
data class DeviceTelemetryProfile(val manufacturer: String, val model: String, val androidVersion: String, val sdkInt: Int, val buildDisplay: String, val oneUiVersionLabel: String, val cscCode: String, val isSamsungDevice: Boolean, val isChinaRom: Boolean, val carrierOperatorName: String, val canWriteSystemSettings: Boolean, val isDataSaverEnabled: Boolean)
data class LiveSystemAuditProbe(val disabledPackages: Set<String> = emptySet(), val backgroundRestrictedPackages: Set<String> = emptySet(), val clipboardRestrictedPackages: Set<String> = emptySet(), val sensorRestrictedPackages: Set<String> = emptySet(), val networkRestrictedUids: Set<Int> = emptySet(), val blockedNetworkUids: Set<Int> = emptySet(), val allInstalledPackages: Set<String> = emptySet())
data class LiveSystemSettingState(val definition: SystemSettingDefinition, val currentValue: String, val isRawPresent: Boolean, val isModifiedByUser: Boolean, val isDifferentFromDefault: Boolean, val appliedSnapshotId: Long? = null) { val isActiveOrModified get() = isModifiedByUser || isDifferentFromDefault }
data class ManagedAppState(val packageName: String, val appName: String, val uid: Int, val isSystemApp: Boolean, val isStopped: Boolean, val isRunningProcess: Boolean, val isIgnoringBatteryOptimization: Boolean, val hasInternetPermission: Boolean, val isBackgroundRestrictedByTuner: Boolean, val appliedSnapshotId: Long? = null, val isClipboardRestrictedByTuner: Boolean = false, val clipboardSnapshotId: Long? = null, val networkMode: AppNetworkMode = AppNetworkMode.ALLOW, val networkSnapshotId: Long? = null) { val isNetworkRestrictedByTuner get() = networkMode != AppNetworkMode.ALLOW }
data class DetectedBloatwareState(val packageName: String, val titleZh: String, val installedAppLabel: String?, val category: BloatCategory, val riskLevel: ComponentRiskLevel, val descriptionZh: String, val isInstalled: Boolean, val isEnabled: Boolean, val isStopped: Boolean, val isRunning: Boolean, val componentCountLabel: String, val appliedSnapshotId: Long? = null) { val isControlledOrDisabled get() = appliedSnapshotId != null || (isInstalled && !isEnabled) }
data class DetectedTelemetryState(val packageName: String, val titleZh: String, val carrierOrSourceZh: String, val riskLevel: ComponentRiskLevel, val behaviorZh: String, val isInstalled: Boolean, val isEnabled: Boolean, val isStopped: Boolean, val isRunning: Boolean, val receiverCount: Int, val serviceCount: Int, val isDynamicHeuristicHit: Boolean = false, val appliedSnapshotId: Long? = null) { val isControlledOrDisabled get() = appliedSnapshotId != null || (isInstalled && !isEnabled) }
enum class ShakeAdRiskTier(val labelZh: String) { HIGH("高风险 · 传感器权限 + 广告SDK"), MEDIUM("中风险 · 含开屏/摇一摇广告SDK"), LOW("提示 · 申请高频传感器权限") }
data class DetectedShakeAdAppState(val packageName: String, val appName: String, val riskTier: ShakeAdRiskTier, val detectedSdks: List<String>, val detectedSensorPermissions: List<String>, val matchedAdComponents: List<String>, val isDisabledByTuner: Boolean, val appliedSnapshotId: Long? = null)
data class SmartManagerFeatureState(val definition: SmartManagerFeatureDef, val isInstalledOrSupported: Boolean, val isCurrentlyEnabled: Boolean, val isModifiedOutsideDb: Boolean, val rawValueLabel: String, val appliedSnapshotId: Long? = null)
data class FullInspectionBundle(val profile: DeviceTelemetryProfile, val probe: LiveSystemAuditProbe, val settings: List<LiveSystemSettingState>, val smartManager: List<SmartManagerFeatureState>, val apps: List<ManagedAppState>, val bloat: List<DetectedBloatwareState>, val telemetry: List<DetectedTelemetryState>, val shakeAds: List<DetectedShakeAdAppState>)
private data class CachedDeviceInventory(val launcherPackages: List<ManagedAppState>, val shakeAds: List<DetectedShakeAdAppState>, val bloatBase: List<DetectedBloatwareState>, val telemetryBase: List<DetectedTelemetryState>)
private data class ThermalZoneSlot(val path: String, val type: String)
private data class CachedThermalNodes(val cpu: ThermalZoneSlot? = null, val board: ThermalZoneSlot? = null, val gpu: ThermalZoneSlot? = null, val skin: ThermalZoneSlot? = null, val viaShizuku: Boolean = false)

class DeviceInspector(private val context: Context) {
    @Volatile private var cachedInventory: CachedDeviceInventory? = null
    @Volatile private var cachedProbe = LiveSystemAuditProbe()
    @Volatile private var liveDisabledShakePkgs: Set<String> = emptySet()
    @Volatile private var cachedThermalNodes: CachedThermalNodes? = null
    @Volatile private var directThermalChecked = false
    private val scanMutex = Mutex()
    private val thermalMutex = Mutex()

    private val baseProfile: DeviceTelemetryProfile by lazy {
        val mfg = Build.MANUFACTURER.orEmpty(); val csc = prop("ro.csc.sales_code").ifBlank { prop("ril.sales_code") }.ifBlank { "未知" }; val oneUi = prop("ro.build.version.oneui").toIntOrNull()
        val uiLabel = when { oneUi != null && oneUi >= 10000 -> "One UI ${oneUi / 10000}.${(oneUi % 10000) / 100}"; mfg.equals("samsung", true) -> "One UI (已识别三星框架)"; else -> "标准 Android ${Build.VERSION.RELEASE} (兼容模式)" }
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        val carrier = runCatching { tm?.simOperatorName?.ifBlank { tm.networkOperatorName } }.getOrNull()?.takeIf { it.isNotBlank() } ?: "未插入 SIM / 离线"
        DeviceTelemetryProfile(mfg.ifBlank { "Android" }, Build.MODEL.orEmpty().ifBlank { "Unknown" }, Build.VERSION.RELEASE.orEmpty(), Build.VERSION.SDK_INT, Build.DISPLAY.orEmpty(), uiLabel, csc, mfg.equals("samsung", true) || Build.BRAND.equals("samsung", true), csc in CHN_CSC || Build.DISPLAY.contains("CHC", true), carrier, false, false)
    }

    fun readDeviceProfile(): DeviceTelemetryProfile {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        return baseProfile.copy(
            canWriteSystemSettings = runCatching { Settings.System.canWrite(context) }.getOrDefault(false),
            isDataSaverEnabled = runCatching { cm?.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED }.getOrDefault(false)
        )
    }

    suspend fun probeActiveSystemStateViaShizuku(shizukuBridge: ShizukuBridge): LiveSystemAuditProbe = withContext(Dispatchers.IO) {
        if (shizukuBridge.refreshStatus() != ShizukuStatus.READY) return@withContext LiveSystemAuditProbe().also { cachedProbe = it }
        val script = "echo ::D::; pm list packages -d; echo ::A::; pm list packages; echo ::B::; cmd appops query-op --user 0 RUN_ANY_IN_BACKGROUND ignore 2>/dev/null || cmd appops query-op RUN_ANY_IN_BACKGROUND ignore; echo ::C::; cmd appops query-op --user 0 READ_CLIPBOARD ignore 2>/dev/null || cmd appops query-op READ_CLIPBOARD ignore; echo ::S::; cmd appops query-op --user 0 BODY_SENSORS ignore 2>/dev/null; cmd appops query-op --user 0 ACTIVITY_RECOGNITION ignore 2>/dev/null; echo ::N::; cmd netpolicy list restrict-background-blacklist; echo ::F::; (dumpsys connectivity trafficcontroller 2>/dev/null | grep -A 25 'OEM_DENY_3' || dumpsys network_management 2>/dev/null | grep -A 25 'OEM_DENY_3')"
        val sec = splitSections(shizukuBridge.executeShell(script).stdout)
        val blocked = NUM_5_6_REGEX.findAll(sec["F"].orEmpty()).mapNotNull { it.groupValues[1].toIntOrNull() }.filter { it >= 10000 }.toSet()
        LiveSystemAuditProbe(parsePkgLines(sec["D"]), parseAppOps(sec["B"]), parseAppOps(sec["C"]), parseAppOps(sec["S"]), sec["N"].orEmpty().split(WS_REGEX).mapNotNull { it.trim().toIntOrNull() }.toSet(), blocked, parsePkgLines(sec["A"])).also { cachedProbe = it }
    }

    fun patchProbePackageDisabled(pkg: String, disabled: Boolean) {
        cachedProbe = cachedProbe.copy(disabledPackages = if (disabled) cachedProbe.disabledPackages + pkg else cachedProbe.disabledPackages - pkg)
        cachedInventory = cachedInventory?.let { i -> i.copy(bloatBase = i.bloatBase.map { if (it.packageName == pkg) it.copy(isEnabled = !disabled) else it }, telemetryBase = i.telemetryBase.map { if (it.packageName == pkg) it.copy(isEnabled = !disabled) else it }) }
    }
    fun patchProbeAppOps(pkg: String, prefix: String, restricted: Boolean) {
        fun upd(s: Set<String>) = if (restricted) s + pkg else s - pkg
        cachedProbe = when (prefix) { "bg" -> cachedProbe.copy(backgroundRestrictedPackages = upd(cachedProbe.backgroundRestrictedPackages)); "clip" -> cachedProbe.copy(clipboardRestrictedPackages = upd(cachedProbe.clipboardRestrictedPackages)); "shake" -> cachedProbe.copy(sensorRestrictedPackages = upd(cachedProbe.sensorRestrictedPackages)); else -> cachedProbe }
        if (prefix == "shake") liveDisabledShakePkgs = upd(liveDisabledShakePkgs)
    }
    fun patchProbeNetworkMode(uid: Int, mode: AppNetworkMode) {
        if (uid <= 0) return
        cachedProbe = when (mode) {
            AppNetworkMode.ALLOW -> cachedProbe.copy(networkRestrictedUids = cachedProbe.networkRestrictedUids - uid, blockedNetworkUids = cachedProbe.blockedNetworkUids - uid)
            AppNetworkMode.RESTRICT_BACKGROUND -> cachedProbe.copy(networkRestrictedUids = cachedProbe.networkRestrictedUids + uid, blockedNetworkUids = cachedProbe.blockedNetworkUids - uid)
            AppNetworkMode.BLOCK_ALL -> cachedProbe.copy(networkRestrictedUids = cachedProbe.networkRestrictedUids - uid, blockedNetworkUids = cachedProbe.blockedNetworkUids + uid)
        }
    }
    fun patchAppStopped(pkg: String) { cachedInventory = cachedInventory?.let { it.copy(launcherPackages = it.launcherPackages.map { a -> if (a.packageName == pkg) a.copy(isStopped = true, isRunningProcess = false) else a }) } }
    fun patchAfterSnapshotChange(e: OperationSnapshotEntity, isUndone: Boolean) {
        val k = e.operationKey
        when {
            k.startsWith("pkg:") || k.startsWith("sm:") -> { val p = if (k.startsWith("pkg:")) k.removePrefix("pkg:") else e.targetIdentifier; if (p.contains('.')) patchProbePackageDisabled(p, !isUndone) }
            k.startsWith("bg:") -> patchProbeAppOps(k.removePrefix("bg:"), "bg", !isUndone); k.startsWith("clip:") -> patchProbeAppOps(k.removePrefix("clip:"), "clip", !isUndone); k.startsWith("shake:") -> patchProbeAppOps(k.removePrefix("shake:"), "shake", !isUndone)
            k.startsWith("net:") && k != "net:global_data_saver" -> UID_REGEX.find(e.targetIdentifier)?.groupValues?.get(1)?.toIntOrNull()?.let { patchProbeNetworkMode(it, if (isUndone) AppNetworkMode.ALLOW else if (e.appliedValue == "block-all") AppNetworkMode.BLOCK_ALL else AppNetworkMode.RESTRICT_BACKGROUND) }
        }
    }

    suspend fun inspectAllFast(activeSnapshotsByKey: Map<String, Long>, shizukuBridge: ShizukuBridge, forcePackageRescan: Boolean, activeNetworkModes: Map<String, AppNetworkMode> = emptyMap()) = withContext(Dispatchers.IO) {
        val (probe, inv) = scanMutex.withLock {
            val need = forcePackageRescan || cachedInventory == null
            val p = if (need) probeActiveSystemStateViaShizuku(shizukuBridge) else cachedProbe
            p to if (need) scanFullInventoryOnce(p).also { cachedInventory = it } else cachedInventory!!
        }
        if (forcePackageRescan) refreshLiveDisabledShakeSet(inv.shakeAds)
        val settingsJob = async { inspectSystemSettings(activeSnapshotsByKey) }
        val smJob = async { inspectSmartManagerFeatures(activeSnapshotsByKey, probe) }
        FullInspectionBundle(
            readDeviceProfile(), probe, settingsJob.await(), smJob.await(),
            rebindApps(inv.launcherPackages, activeSnapshotsByKey, probe, activeNetworkModes),
            inv.bloatBase.map { it.copy(isEnabled = it.isEnabled && it.packageName !in probe.disabledPackages, appliedSnapshotId = activeSnapshotsByKey["pkg:${it.packageName}"]) }.sortedWith(BLOAT_SORT),
            rebindTelemetry(inv.telemetryBase, activeSnapshotsByKey, probe),
            inv.shakeAds.map { a -> val s = activeSnapshotsByKey["shake:${a.packageName}"]; val off = a.packageName in liveDisabledShakePkgs; a.copy(isDisabledByTuner = s != null || off || (a.matchedAdComponents.isEmpty() && a.packageName in probe.sensorRestrictedPackages), appliedSnapshotId = s) }.sortedWith(SHAKE_SORT)
        )
    }

    suspend fun inspectThermalDiagnostics(
        shizukuBridge: ShizukuBridge? = null,
        apps: List<ManagedAppState> = emptyList(),
        settings: List<LiveSystemSettingState> = emptyList(),
        smartManager: List<SmartManagerFeatureState> = emptyList(),
        activeTelemetryCount: Int = 0
    ): ThermalDiagnosticSnapshot = withContext(Dispatchers.IO) {
        val batIntent = runCatching { context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }.getOrNull()
        val rawBatT = batIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        val batteryTempC = if (rawBatT in 50..1200) rawBatT / 10f else null
        val plugged = batIntent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val status = batIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = plugged != 0 || status == BatteryManager.BATTERY_STATUS_CHARGING
        val chargeType = when (plugged) {
            BatteryManager.BATTERY_PLUGGED_AC -> "AC 快充"
            BatteryManager.BATTERY_PLUGGED_USB -> "USB 充电"
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> "无线充电"
            else -> if (status == BatteryManager.BATTERY_STATUS_CHARGING) "充电中" else "电池供电"
        }
        val lvl = batIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val batteryPct = if (lvl >= 0 && scale > 0) (lvl * 100 / scale).coerceIn(0, 100) else -1

        val pwr = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val pwrStatus = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) runCatching { pwr?.currentThermalStatus ?: 0 }.getOrDefault(0) else 0
        val headroom = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) runCatching { pwr?.getThermalHeadroom(10) }.getOrNull()?.takeIf { !it.isNaN() && it >= 0f } else null

        val zoneTemps = readThermalZoneTempsFast(shizukuBridge)
        analyzeHeatingDiagnostics(
            cpuTempC = zoneTemps.cpuTempC,
            motherboardTempC = zoneTemps.motherboardTempC,
            gpuTempC = zoneTemps.gpuTempC,
            batteryTempC = batteryTempC,
            skinTempC = zoneTemps.skinTempC,
            cpuSensorSource = zoneTemps.cpuSource,
            motherboardSensorSource = zoneTemps.boardSource,
            isCharging = isCharging,
            chargeTypeLabel = chargeType,
            batteryLevelPct = batteryPct,
            powerThermalStatus = pwrStatus,
            thermalHeadroom = headroom,
            runningThirdPartyApps = apps.filter { !it.isSystemApp && it.isRunningProcess }.map { it.appName },
            unoptimizedAppsCount = apps.count { !it.isSystemApp && it.isIgnoringBatteryOptimization },
            activeTelemetryCount = activeTelemetryCount,
            enhancedProcessingOn = smartManager.any { it.definition.id == "sm_enhanced_processing" && it.isCurrentlyEnabled },
            freezerDisabled = settings.firstOrNull { it.definition.id == "cached_apps_freezer" }?.currentValue != "enabled",
            wirelessScanOn = settings.any { (it.definition.id == "wifi_scan_always" || it.definition.id == "ble_scan_always") && it.currentValue == "1" }
        )
    }

    private data class ThermalZoneReadings(val cpuTempC: Float? = null, val motherboardTempC: Float? = null, val gpuTempC: Float? = null, val skinTempC: Float? = null, val cpuSource: String? = null, val boardSource: String? = null)

    private suspend fun readThermalZoneTempsFast(shizukuBridge: ShizukuBridge?): ThermalZoneReadings = thermalMutex.withLock {
        val shizukuReady = shizukuBridge?.refreshStatus() == ShizukuStatus.READY
        var nodes = cachedThermalNodes
        if (nodes == null && !directThermalChecked) {
            directThermalChecked = true
            nodes = discoverThermalNodesDirect()
            if (nodes != null) cachedThermalNodes = nodes
        }
        if ((nodes == null || (nodes.viaShizuku && !shizukuReady)) && shizukuReady && shizukuBridge != null) {
            nodes = discoverThermalNodesShizuku(shizukuBridge)
            if (nodes != null) cachedThermalNodes = nodes
        } else if (nodes != null && nodes.cpu == null && nodes.board == null && shizukuReady && !nodes.viaShizuku && shizukuBridge != null) {
            discoverThermalNodesShizuku(shizukuBridge)?.let { nodes = it; cachedThermalNodes = it }
        }
        val active = nodes ?: return@withLock ThermalZoneReadings()
        if (!active.viaShizuku) {
            return@withLock ThermalZoneReadings(
                cpuTempC = active.cpu?.let { parseThermalTemp(runCatching { File(it.path, "temp").readText() }.getOrNull()) },
                motherboardTempC = active.board?.let { parseThermalTemp(runCatching { File(it.path, "temp").readText() }.getOrNull()) },
                gpuTempC = active.gpu?.let { parseThermalTemp(runCatching { File(it.path, "temp").readText() }.getOrNull()) },
                skinTempC = active.skin?.let { parseThermalTemp(runCatching { File(it.path, "temp").readText() }.getOrNull()) },
                cpuSource = active.cpu?.type,
                boardSource = active.board?.type
            )
        }
        if (!shizukuReady || shizukuBridge == null) return@withLock ThermalZoneReadings()
        val slots = listOfNotNull(active.cpu?.let { "cpu" to it }, active.board?.let { "board" to it }, active.gpu?.let { "gpu" to it }, active.skin?.let { "skin" to it })
        if (slots.isEmpty()) return@withLock ThermalZoneReadings()
        val cmd = slots.joinToString("; ") { (k, s) -> "echo \"$k:\$(cat ${s.path}/temp 2>/dev/null)\"" }
        val out = shizukuBridge.executeShell(cmd).stdout
        val vals = HashMap<String, Float>(4)
        for (line in out.lineSequence()) {
            val idx = line.indexOf(':')
            if (idx > 0) parseThermalTemp(line.substring(idx + 1))?.let { vals[line.substring(0, idx).trim()] = it }
        }
        ThermalZoneReadings(vals["cpu"], vals["board"], vals["gpu"], vals["skin"], active.cpu?.type, active.board?.type)
    }

    private fun discoverThermalNodesDirect(): CachedThermalNodes? {
        val dir = File("/sys/class/thermal")
        val zones = dir.listFiles { f -> f.name.startsWith("thermal_zone") } ?: return null
        val discovered = zones.mapNotNull { z ->
            val type = runCatching { File(z, "type").readText().trim() }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val v = parseThermalTemp(runCatching { File(z, "temp").readText() }.getOrNull()) ?: return@mapNotNull null
            if (v !in 5f..120f) return@mapNotNull null
            ThermalZoneSlot(z.absolutePath, type)
        }
        return matchThermalNodes(discovered, viaShizuku = false)
    }

    private suspend fun discoverThermalNodesShizuku(bridge: ShizukuBridge): CachedThermalNodes? {
        val cmd = "for z in /sys/class/thermal/thermal_zone*; do t=\$(cat \"\$z/type\" 2>/dev/null); v=\$(cat \"\$z/temp\" 2>/dev/null); [ -n \"\$t\" ] && [ -n \"\$v\" ] && echo \"\$z|\$t|\$v\"; done"
        val res = bridge.executeShell(cmd)
        if (!res.isSuccess && res.stdout.isBlank()) return null
        val discovered = res.stdout.lineSequence().mapNotNull { line ->
            val parts = line.split('|')
            if (parts.size < 3) return@mapNotNull null
            val path = parts[0].trim(); val type = parts[1].trim()
            val v = parseThermalTemp(parts[2]) ?: return@mapNotNull null
            if (path.isEmpty() || type.isEmpty() || v !in 5f..120f) return@mapNotNull null
            ThermalZoneSlot(path, type)
        }.toList()
        return matchThermalNodes(discovered, viaShizuku = true)
    }

    private fun matchThermalNodes(slots: List<ThermalZoneSlot>, viaShizuku: Boolean): CachedThermalNodes? {
        if (slots.isEmpty()) return null
        fun pick(prefs: List<String>) = prefs.firstNotNullOfOrNull { kw -> slots.firstOrNull { it.type.contains(kw, ignoreCase = true) } }
        val cpu = pick(listOf("cpu-0", "cpuss", "cpu0", "big", "prime", "cpucl", "tsens_tz_sensor", "cpu", "ap-therm", "soc"))
        val board = pick(listOf("pcb", "board", "quiet-therm", "quiet_therm", "xo-therm", "xo_therm", "ap_therm", "sys_therm", "pm8", "pmic"))
        val gpu = pick(listOf("gpuss", "g3d", "gpu", "kgsl"))
        val skin = pick(listOf("skin", "shell", "rear", "display_therm"))
        if (cpu == null && board == null && gpu == null && skin == null) return null
        return CachedThermalNodes(cpu, board, gpu, skin, viaShizuku)
    }

    fun analyzeHeatingDiagnostics(
        cpuTempC: Float?, motherboardTempC: Float?, gpuTempC: Float?, batteryTempC: Float?, skinTempC: Float?,
        cpuSensorSource: String? = null, motherboardSensorSource: String? = null, isCharging: Boolean = false,
        chargeTypeLabel: String = "电池供电", batteryLevelPct: Int = -1, powerThermalStatus: Int = 0,
        thermalHeadroom: Float? = null, runningThirdPartyApps: List<String> = emptyList(),
        unoptimizedAppsCount: Int = 0, activeTelemetryCount: Int = 0, enhancedProcessingOn: Boolean = false,
        freezerDisabled: Boolean = false, wirelessScanOn: Boolean = false, sampledAtMillis: Long = System.currentTimeMillis()
    ): ThermalDiagnosticSnapshot {
        val peakChip = listOfNotNull(cpuTempC, motherboardTempC, gpuTempC).maxOrNull()
        val severity = when {
            powerThermalStatus >= 3 || (peakChip ?: 0f) >= 65f || (batteryTempC ?: 0f) >= 44f -> ThermalSeverity.CRITICAL
            powerThermalStatus == 2 || (peakChip ?: 0f) >= 52f || (batteryTempC ?: 0f) >= 40f -> ThermalSeverity.HOT
            powerThermalStatus == 1 || (peakChip ?: 0f) >= 44f || (batteryTempC ?: 0f) >= 37f || (skinTempC ?: 0f) >= 39f -> ThermalSeverity.WARM
            (peakChip ?: 34f) < 34f && (batteryTempC ?: 32f) < 32f && powerThermalStatus == 0 -> ThermalSeverity.COOL
            else -> ThermalSeverity.NORMAL
        }
        val statusLabel = when (powerThermalStatus) {
            1 -> "轻度温控 (LIGHT)"
            2 -> "中度限频 (MODERATE)"
            3 -> "重度限频 (SEVERE)"
            4 -> "紧急降频 (CRITICAL)"
            in 5..6 -> "过热预警 (EMERGENCY)"
            else -> "正常 (NONE)"
        }
        val causes = buildList {
            if (isCharging && (batteryTempC ?: 0f) >= 36.5f) add("充电叠加发热（$chargeTypeLabel · 电池 ${fmtC(batteryTempC)}），快充或边充边用会抬高电池与主板温度")
            if (powerThermalStatus >= 2 || (cpuTempC ?: 0f) >= 52f) add("处理器高负载（CPU ${fmtC(cpuTempC)} · 系统状态：$statusLabel），芯片高频运行导致热量累积")
            if ((motherboardTempC ?: 0f) >= 42f) add("主板区域偏热（${fmtC(motherboardTempC)}），通常由电源管理 IC 负载、射频基带或持续后台唤醒引起")
            if (runningThirdPartyApps.isNotEmpty() && (severity >= ThermalSeverity.WARM || runningThirdPartyApps.size >= 3)) add("检测到 ${runningThirdPartyApps.size} 款第三方应用仍在后台活跃（如 ${runningThirdPartyApps.take(3).joinToString("、")}）")
            if (enhancedProcessingOn) add("智能管理器「增强处理」已开启，非游戏场景会提升 CPU/GPU 调度激进度并增加温升")
            if (wirelessScanOn) add("WLAN/蓝牙「随时扫描」处于开启状态，息屏及后台会周期性唤醒主板射频模块")
            if (activeTelemetryCount > 0 && severity >= ThermalSeverity.WARM) add("仍有 $activeTelemetryCount 项运营商或系统遥测组件保持启用，易引起间歇性后台唤醒")
            if (isEmpty()) add(if (isCharging) "当前整机温控受控（$chargeTypeLabel），暂无异常高负载发热源" else "当前设备温度平稳，CPU/主板与后台唤醒均处于健康区间")
        }
        val suggestions = buildList {
            if (runningThirdPartyApps.isNotEmpty() || freezerDisabled) add(HeatingSuggestion("开启一键省电与墓碑冻结", "启用 cached_apps_freezer 强制冻结后台缓存进程，快速切断 CPU 空转与发热源。", "一键省电", ThermalActionTarget.POWER_SAVER))
            if (runningThirdPartyApps.isNotEmpty() || unoptimizedAppsCount > 0) add(HeatingSuggestion("管控高耗电与未受限后台应用", "前往「权限后台」筛选运行中或未受电池优化限制的第三方应用，强行停止或限制后台。", "去管控", ThermalActionTarget.BACKGROUND_APPS))
            if (enhancedProcessingOn || wirelessScanOn) add(HeatingSuggestion("关闭高功耗调度与无线后台扫描", "在「系统智管」中关闭增强处理、WLAN/蓝牙后台扫描，显著降低主板与电源模块温升。", "去调整", ThermalActionTarget.SYSTEM_SETTINGS))
            if (isCharging && (batteryTempC ?: 0f) >= 36.5f) add(HeatingSuggestion("暂停边充边重度使用", "当前处于$chargeTypeLabel，建议避免高负载游戏或录像，取下厚重保护壳有助于主板散热。"))
            if (activeTelemetryCount > 0 && severity >= ThermalSeverity.WARM) add(HeatingSuggestion("停用遥测与自启动广告服务", "前往「净化检测」冻结 DiagMon/运营商遥测与摇一摇广告组件，减少周期唤醒。", "去净化", ThermalActionTarget.COMPONENTS))
            if (isEmpty()) add(HeatingSuggestion("温控健康 · 保持当前净化配置", "维持墓碑冻结与按需联网策略即可持续保持低功耗和较低机身温度。"))
        }
        return ThermalDiagnosticSnapshot(cpuTempC, motherboardTempC, gpuTempC, batteryTempC, skinTempC, cpuSensorSource, motherboardSensorSource, isCharging, chargeTypeLabel, batteryLevelPct, powerThermalStatus, statusLabel, thermalHeadroom, severity, causes, suggestions, sampledAtMillis)
    }

    private fun refreshLiveDisabledShakeSet(shakeAds: List<DetectedShakeAdAppState>) { val pm = context.packageManager; liveDisabledShakePkgs = shakeAds.filter { it.matchedAdComponents.isNotEmpty() && isAnyCompDisabledLocal(pm, it.packageName, it.matchedAdComponents) }.mapTo(HashSet()) { it.packageName } }
    private fun isAnyCompDisabledLocal(pm: PackageManager, pkg: String, comps: List<String>) = comps.any { comp -> runCatching { pm.getComponentEnabledSetting(ComponentName(pkg, comp)) }.getOrDefault(0).let { it == PackageManager.COMPONENT_ENABLED_STATE_DISABLED || it == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER } }

    fun readSettingRawValue(ns: SettingNamespace, key: String): String? = runCatching {
        val r = context.contentResolver
        when (ns) { SettingNamespace.GLOBAL -> Settings.Global.getString(r, key); SettingNamespace.SECURE -> Settings.Secure.getString(r, key); SettingNamespace.SYSTEM -> Settings.System.getString(r, key) }
    }.getOrNull()

    suspend fun inspectSystemSettings(activeSnapshotsByKey: Map<String, Long>) = withContext(Dispatchers.IO) {
        OneUiCatalog.systemSettings.map { d -> val raw = readSettingRawValue(d.namespace, d.key); val id = activeSnapshotsByKey["setting:${d.namespace.cliName}:${d.key}"]; LiveSystemSettingState(d, raw ?: d.defaultFallbackValue, raw != null, id != null, raw != null && raw != d.defaultFallbackValue, id) }
    }

    suspend fun inspectSmartManagerFeatures(activeSnapshotsByKey: Map<String, Long>, probe: LiveSystemAuditProbe = LiveSystemAuditProbe()) = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        OneUiCatalog.smartManagerFeatures.map { def ->
            val snapId = activeSnapshotsByKey["sm:${def.id}"]
            if (def.controlType == SmartManagerControlType.PACKAGE_COMPONENT) {
                val info = getPkgInfo(pm, def.targetKeyOrPackage, 0)?.applicationInfo; val inst = info != null
                val en = info != null && isPkgEnabledLocal(pm, def.targetKeyOrPackage, info) && def.targetKeyOrPackage !in probe.disabledPackages; val modOut = inst && !en && snapId == null
                SmartManagerFeatureState(def, inst, if (snapId != null) false else en, modOut, when { snapId != null -> "已停用 · 可还原"; modOut -> "本机已停用 (重装前或外部修改)"; !inst -> "本机未内置该子组件"; en -> "组件运行/启用中"; else -> "组件已停用" }, snapId)
            } else {
                val ns = def.settingNamespace ?: SettingNamespace.GLOBAL; val raw = readSettingRawValue(ns, def.targetKeyOrPackage); val en = if (raw != null) raw == def.enabledValue else def.defaultEnabled
                SmartManagerFeatureState(def, true, en, raw != null && en != def.defaultEnabled && snapId == null, "${ns.cliName}.${def.targetKeyOrPackage} = ${raw ?: "默认(${if (def.defaultEnabled) def.enabledValue else def.disabledValue})"}", snapId)
            }
        }
    }

    suspend fun inspectCarrierTelemetry(activePkgSnapshots: Map<String, Long>, probe: LiveSystemAuditProbe = LiveSystemAuditProbe()) = withContext(Dispatchers.IO) {
        val inv = if (probe.allInstalledPackages.isNotEmpty() || cachedInventory == null) scanFullInventoryOnce(probe).also { cachedInventory = it } else cachedInventory!!; rebindTelemetry(inv.telemetryBase, activePkgSnapshots, probe)
    }

    private suspend fun scanFullInventoryOnce(probe: LiveSystemAuditProbe): CachedDeviceInventory = coroutineScope {
        val pm = context.packageManager; val pwr = context.getSystemService(Context.POWER_SERVICE) as? PowerManager; val running = readRunningProcessPackages()
        val bloatDef = async(Dispatchers.Default) { scanBloatBase(running) }; val telDef = async(Dispatchers.Default) { scanStaticTelemetryBase(running, probe) }
        val launcherInfos = queryLauncherActivities(pm).mapNotNull { it.activityInfo }.filter { it.packageName != context.packageName }.distinctBy { it.packageName }
        val launcherSet = launcherInfos.mapTo(HashSet(launcherInfos.size)) { it.packageName }
        val thirdPartyFlags = PackageManager.GET_PERMISSIONS or PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS or PackageManager.GET_PROVIDERS
        val parsed = launcherInfos.chunked((launcherInfos.size / 8).coerceAtLeast(10)).map { batch ->
            async(Dispatchers.Default) {
                batch.mapNotNull { actInfo ->
                    val pkg = actInfo.packageName; val preSys = actInfo.applicationInfo?.let { (it.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0 } ?: false
                    val info = getPkgInfo(pm, pkg, if (preSys) PackageManager.GET_PERMISSIONS else thirdPartyFlags) ?: getPkgInfo(pm, pkg, PackageManager.GET_PERMISSIONS) ?: return@mapNotNull null
                    val ai = info.applicationInfo ?: return@mapNotNull null; val label = runCatching { pm.getApplicationLabel(ai).toString() }.getOrDefault(pkg)
                    val isSys = (ai.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0; val perms = info.requestedPermissions.orEmpty(); val stopped = (ai.flags and ApplicationInfo.FLAG_STOPPED) != 0
                    Triple(
                        ManagedAppState(pkg, label, ai.uid, isSys, stopped, pkg in running, runCatching { pwr?.isIgnoringBatteryOptimizations(pkg) ?: false }.getOrDefault(false), Manifest.permission.INTERNET in perms, false),
                        if (!isSys) detectShakeAdFromPkgInfo(pm, info, pkg, label, perms) else null,
                        if (pkg !in KNOWN_TEL_PKGS && pkg !in KNOWN_BLOAT_PKGS) buildDynamicTelemetryHit(pm, pkg, label, ai.enabled, stopped, running, info) else null
                    )
                }
            }
        }.awaitAll().flatten()
        val apps = ArrayList<ManagedAppState>(parsed.size); val shakes = ArrayList<DetectedShakeAdAppState>(); val dynTel = ArrayList<DetectedTelemetryState>()
        for ((a, s, t) in parsed) { apps.add(a); if (s != null) shakes.add(s); if (t != null) dynTel.add(t) }
        for (pkg in probe.allInstalledPackages) if (pkg != context.packageName && pkg !in launcherSet && pkg !in KNOWN_TEL_PKGS && pkg !in KNOWN_BLOAT_PKGS) buildDynamicTelemetryHit(pm, pkg, null, pkg !in probe.disabledPackages, false, running)?.let(dynTel::add)
        CachedDeviceInventory(apps, shakes, bloatDef.await(), telDef.await() + dynTel)
    }

    private fun buildDynamicTelemetryHit(pm: PackageManager, pkg: String, cachedLabel: String?, defEn: Boolean, stopped: Boolean, running: Set<String>, preFetched: PackageInfo? = null): DetectedTelemetryState? {
        if (TEL_KEYWORDS.none { pkg.contains(it, ignoreCase = true) }) return null
        val isAF = pkg.contains("systemhelper", true) || pkg.contains("antifraud", true) || pkg.contains("fanzha", true)
        val ci = preFetched ?: getPkgInfo(pm, pkg, PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS); val ai = ci?.applicationInfo
        val label = cachedLabel ?: ai?.let { runCatching { pm.getApplicationLabel(it).toString() }.getOrNull() } ?: pkg
        return DetectedTelemetryState(pkg, if (isAF) "$label (疑似反诈 / SystemHelper 插件)" else "$label (动态特征命中)", if (isAF) "运营商反诈 / 启发式识别" else "启发式特征检测", ComponentRiskLevel.CAUTION, if (isAF) "检测到无桌面图标的 SystemHelper/反诈特征后台组件，可通过 Shizuku 立即停止、冻结并随时还原。" else "包名或组件结构包含遥测/运营商特征标识，建议按需核查后台服务与广播。", true, ai?.enabled ?: defEn, ai?.let { (it.flags and ApplicationInfo.FLAG_STOPPED) != 0 } ?: stopped, pkg in running, ci?.receivers?.size ?: 0, ci?.services?.size ?: 0, true)
    }

    private fun detectShakeAdFromPkgInfo(pm: PackageManager, ci: PackageInfo, pkg: String, label: String, perms: Array<out String>): DetectedShakeAdAppState? {
        val sensorPerms = perms.filter { it.endsWith("HIGH_SAMPLING_RATE_SENSORS") || it.endsWith("BODY_SENSORS") || it.endsWith("ACTIVITY_RECOGNITION") }
        val sdks = linkedSetOf<String>(); val comps = linkedSetOf<String>()
        fun scanComps(arr: Array<out ComponentInfo>?) {
            if (arr == null) return
            for (c in arr) {
                val n = c.name
                for (sig in OneUiCatalog.shakeAdSdkSignatures) {
                    if (n.contains(sig.prefix)) { sdks.add(sig.sdkNameZh); if (comps.size < 32) comps.add(n); break }
                }
            }
        }
        scanComps(ci.activities); scanComps(ci.services); scanComps(ci.receivers); scanComps(ci.providers)
        if (sdks.isEmpty() && sensorPerms.isEmpty()) return null
        val tier = when { sdks.isNotEmpty() && sensorPerms.isNotEmpty() -> ShakeAdRiskTier.HIGH; sdks.isNotEmpty() -> ShakeAdRiskTier.MEDIUM; else -> ShakeAdRiskTier.LOW }
        return DetectedShakeAdAppState(pkg, label, tier, sdks.toList(), sensorPerms.map { it.substringAfterLast('.') }, comps.toList(), isAnyCompDisabledLocal(pm, pkg, comps.toList()))
    }

    private fun scanBloatBase(running: Set<String>) = OneUiCatalog.bloatwareRegistry.map { e ->
        val pm = context.packageManager; val pi = getPkgInfo(pm, e.packageName, PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS); val ai = pi?.applicationInfo
        val inst = ai != null; val en = ai != null && isPkgEnabledLocal(pm, e.packageName, ai); val svc = pi?.services?.size ?: 0; val rcv = pi?.receivers?.size ?: 0
        DetectedBloatwareState(e.packageName, e.titleZh, ai?.let { runCatching { pm.getApplicationLabel(it).toString() }.getOrNull() }, e.category, e.riskLevel, e.descriptionZh, inst, en, ai?.let { (it.flags and ApplicationInfo.FLAG_STOPPED) != 0 } ?: true, e.packageName in running, when { !inst -> "本机未安装"; !en -> "本机已冻结 · 服务 $svc / 广播 $rcv"; else -> "服务 $svc · 广播 $rcv" })
    }

    private fun scanStaticTelemetryBase(running: Set<String>, probe: LiveSystemAuditProbe) = OneUiCatalog.carrierTelemetryRegistry.map { e ->
        val pm = context.packageManager; val pi = getPkgInfo(pm, e.packageName, PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS); val ai = pi?.applicationInfo
        val inst = ai != null || e.packageName in probe.allInstalledPackages; val en = when { ai != null -> isPkgEnabledLocal(pm, e.packageName, ai); inst -> e.packageName !in probe.disabledPackages; else -> false }
        DetectedTelemetryState(e.packageName, e.titleZh, e.carrierOrSourceZh, e.riskLevel, e.behaviorZh, inst, en, ai?.let { (it.flags and ApplicationInfo.FLAG_STOPPED) != 0 } ?: true, e.packageName in running, pi?.receivers?.size ?: 0, pi?.services?.size ?: 0)
    }

    private fun rebindApps(base: List<ManagedAppState>, snaps: Map<String, Long>, probe: LiveSystemAuditProbe, netModes: Map<String, AppNetworkMode>) =
        base.map { a ->
            val bgId = snaps["bg:${a.packageName}"]; val clipId = snaps["clip:${a.packageName}"]; val netId = snaps["net:${a.packageName}"]
            val mode = when { netId != null -> netModes[a.packageName] ?: if (a.uid in probe.blockedNetworkUids) AppNetworkMode.BLOCK_ALL else AppNetworkMode.RESTRICT_BACKGROUND; a.uid in probe.blockedNetworkUids -> AppNetworkMode.BLOCK_ALL; a.uid in probe.networkRestrictedUids -> AppNetworkMode.RESTRICT_BACKGROUND; else -> AppNetworkMode.ALLOW }
            a.copy(isBackgroundRestrictedByTuner = bgId != null || a.packageName in probe.backgroundRestrictedPackages, appliedSnapshotId = bgId, isClipboardRestrictedByTuner = clipId != null || a.packageName in probe.clipboardRestrictedPackages, clipboardSnapshotId = clipId, networkMode = mode, networkSnapshotId = netId)
        }.sortedWith(APP_SORT)

    private fun rebindTelemetry(base: List<DetectedTelemetryState>, snaps: Map<String, Long>, probe: LiveSystemAuditProbe) = base.map { it.copy(isEnabled = it.isEnabled && it.packageName !in probe.disabledPackages, appliedSnapshotId = snaps["pkg:${it.packageName}"]) }.sortedWith(TEL_SORT)
    private fun isPkgEnabledLocal(pm: PackageManager, pkg: String, info: ApplicationInfo) = info.enabled && runCatching { pm.getApplicationEnabledSetting(pkg) }.getOrDefault(0).let { it != PackageManager.COMPONENT_ENABLED_STATE_DISABLED && it != PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER }
    private fun splitSections(output: String): Map<String, String> { val m = mutableMapOf<String, StringBuilder>(); var c = ""; for (l in output.lineSequence()) if (l.startsWith("::") && l.endsWith("::") && l.length >= 5) { c = l.substring(2, l.length - 2); m.getOrPut(c) { StringBuilder() } } else if (c.isNotEmpty()) m.getOrPut(c) { StringBuilder() }.appendLine(l); return m.mapValues { it.value.toString() } }
    private fun parsePkgLines(s: String?) = s.orEmpty().lineSequence().map { it.trim() }.filter { it.startsWith("package:") }.map { it.removePrefix("package:").trim() }.toSet()
    private fun parseAppOps(s: String?) = s.orEmpty().lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("No ") && !it.contains(" ") && it.contains(".") }.toSet()
    private fun queryLauncherActivities(pm: PackageManager) = runCatching { val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER); if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) pm.queryIntentActivities(i, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong())) else @Suppress("DEPRECATION") pm.queryIntentActivities(i, PackageManager.MATCH_ALL) }.getOrDefault(emptyList())
    private fun readRunningProcessPackages() = runCatching { val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager; @Suppress("DEPRECATION") am?.runningAppProcesses?.flatMap { it.pkgList?.toList().orEmpty() }?.toSet() }.getOrNull().orEmpty()
    private fun getPkgInfo(pm: PackageManager, pkg: String, flags: Int) = runCatching { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(flags.toLong())) else @Suppress("DEPRECATION") pm.getPackageInfo(pkg, flags) }.getOrNull()
    private fun prop(k: String) = runCatching { Class.forName("android.os.SystemProperties").getMethod("get", String::class.java, String::class.java).invoke(null, k, "") as? String ?: "" }.getOrDefault("").trim()

    companion object {
        private val NUM_5_6_REGEX = Regex("\\b(\\d{5,6})\\b")
        private val WS_REGEX = Regex("\\s+")
        private val UID_REGEX = Regex("UID (\\d+)")
        private val CHN_CSC = setOf("CHC", "CHM", "CHU", "CTC", "CHN")
        private val KNOWN_TEL_PKGS = OneUiCatalog.carrierTelemetryRegistry.mapTo(HashSet()) { it.packageName }
        private val KNOWN_BLOAT_PKGS = OneUiCatalog.bloatwareRegistry.mapTo(HashSet()) { it.packageName }
        private val TEL_KEYWORDS = listOf("systemhelper", "antifraud", "fanzha", "telemetry", "diag", "analytics", "cmcc", "unicom", "chinatelecom", "softsim", "omc")
        private val APP_SORT = compareByDescending<ManagedAppState> { it.isBackgroundRestrictedByTuner || it.isClipboardRestrictedByTuner || it.isNetworkRestrictedByTuner }.thenByDescending { it.isRunningProcess }.thenBy { it.isSystemApp }.thenBy { it.appName }
        private val BLOAT_SORT = compareByDescending<DetectedBloatwareState> { it.isInstalled }.thenByDescending { it.isEnabled }.thenBy { it.riskLevel }
        private val TEL_SORT = compareByDescending<DetectedTelemetryState> { it.isInstalled }.thenByDescending { it.isRunning }.thenByDescending { it.isEnabled }.thenBy { it.riskLevel }
        private val SHAKE_SORT = compareBy<DetectedShakeAdAppState> { it.riskTier }.thenByDescending { it.isDisabledByTuner }.thenBy { it.appName }

        fun parseThermalTemp(rawText: String?): Float? {
            val raw = rawText?.trim()?.toFloatOrNull() ?: return null
            val c = when {
                raw in 5000f..125000f -> raw / 1000f
                raw in 150f..1250f -> raw / 10f
                raw in 5f..125f -> raw
                else -> return null
            }
            return (kotlin.math.round(c * 10f) / 10f)
        }

        private fun fmtC(v: Float?) = if (v != null) String.format(Locale.US, "%.1f°C", v) else "--"
    }
}
