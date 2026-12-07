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

enum class AppNetworkMode(val labelZh: String, val badgeZh: String) { ALLOW("允许联网", "正常联网"), RESTRICT_BACKGROUND("限制后台", "已限制后台联网"), BLOCK_ALL("完全断网", "已完全禁止联网 (Chain 3)") }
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

class DeviceInspector(private val context: Context) {
    @Volatile private var cachedInventory: CachedDeviceInventory? = null
    @Volatile private var cachedProbe = LiveSystemAuditProbe()
    @Volatile private var liveDisabledShakePkgs: Set<String> = emptySet()
    private val scanMutex = Mutex()

    fun readDeviceProfile(): DeviceTelemetryProfile {
        val mfg = Build.MANUFACTURER.orEmpty(); val csc = prop("ro.csc.sales_code").ifBlank { prop("ril.sales_code") }.ifBlank { "未知" }; val oneUi = prop("ro.build.version.oneui").toIntOrNull()
        val uiLabel = when { oneUi != null && oneUi >= 10000 -> "One UI ${oneUi / 10000}.${(oneUi % 10000) / 100}"; mfg.equals("samsung", true) -> "One UI (已识别三星框架)"; else -> "标准 Android ${Build.VERSION.RELEASE} (兼容模式)" }
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager; val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        return DeviceTelemetryProfile(mfg.ifBlank { "Android" }, Build.MODEL.orEmpty().ifBlank { "Unknown" }, Build.VERSION.RELEASE.orEmpty(), Build.VERSION.SDK_INT, Build.DISPLAY.orEmpty(), uiLabel, csc, mfg.equals("samsung", true) || Build.BRAND.equals("samsung", true), csc in setOf("CHC", "CHM", "CHU", "CTC", "CHN") || Build.DISPLAY.contains("CHC", true), runCatching { tm?.simOperatorName?.ifBlank { tm.networkOperatorName } }.getOrNull()?.takeIf { it.isNotBlank() } ?: "未插入 SIM / 离线", runCatching { Settings.System.canWrite(context) }.getOrDefault(false), runCatching { cm?.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED }.getOrDefault(false))
    }

    suspend fun probeActiveSystemStateViaShizuku(shizukuBridge: ShizukuBridge): LiveSystemAuditProbe = withContext(Dispatchers.IO) {
        if (shizukuBridge.refreshStatus() != ShizukuStatus.READY) return@withContext LiveSystemAuditProbe().also { cachedProbe = it }
        val script = "echo ::D::; pm list packages -d; echo ::A::; pm list packages; echo ::B::; cmd appops query-op --user 0 RUN_ANY_IN_BACKGROUND ignore 2>/dev/null || cmd appops query-op RUN_ANY_IN_BACKGROUND ignore; echo ::C::; cmd appops query-op --user 0 READ_CLIPBOARD ignore 2>/dev/null || cmd appops query-op READ_CLIPBOARD ignore; echo ::S::; cmd appops query-op --user 0 BODY_SENSORS ignore 2>/dev/null; cmd appops query-op --user 0 ACTIVITY_RECOGNITION ignore 2>/dev/null; echo ::N::; cmd netpolicy list restrict-background-blacklist; echo ::F::; (dumpsys connectivity trafficcontroller 2>/dev/null | grep -A 25 'OEM_DENY_3' || dumpsys network_management 2>/dev/null | grep -A 25 'OEM_DENY_3')"
        val sec = splitSections(shizukuBridge.executeShell(script).stdout)
        val blocked = Regex("\\b(\\d{5,6})\\b").findAll(sec["F"].orEmpty()).mapNotNull { it.groupValues[1].toIntOrNull() }.filter { it >= 10000 }.toSet()
        LiveSystemAuditProbe(parsePkgLines(sec["D"]), parseAppOps(sec["B"]), parseAppOps(sec["C"]), parseAppOps(sec["S"]), sec["N"].orEmpty().split(Regex("\\s+")).mapNotNull { it.trim().toIntOrNull() }.toSet(), blocked, parsePkgLines(sec["A"])).also { cachedProbe = it }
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
            k.startsWith("net:") && k != "net:global_data_saver" -> Regex("UID (\\d+)").find(e.targetIdentifier)?.groupValues?.get(1)?.toIntOrNull()?.let { patchProbeNetworkMode(it, if (isUndone) AppNetworkMode.ALLOW else if (e.appliedValue == "block-all") AppNetworkMode.BLOCK_ALL else AppNetworkMode.RESTRICT_BACKGROUND) }
        }
    }

    suspend fun inspectAllFast(activeSnapshotsByKey: Map<String, Long>, shizukuBridge: ShizukuBridge, forcePackageRescan: Boolean, activeNetworkModes: Map<String, AppNetworkMode> = emptyMap()) = withContext(Dispatchers.IO) {
        val (probe, inv) = scanMutex.withLock { val need = forcePackageRescan || cachedInventory == null; val p = if (need) probeActiveSystemStateViaShizuku(shizukuBridge) else cachedProbe; p to if (need) scanFullInventoryOnce(p).also { cachedInventory = it } else cachedInventory!! }
        if (forcePackageRescan) refreshLiveDisabledShakeSet(inv.shakeAds)
        val settingsJob = async { inspectSystemSettings(activeSnapshotsByKey) }; val smJob = async { inspectSmartManagerFeatures(activeSnapshotsByKey, probe) }; val pm = context.packageManager
        FullInspectionBundle(readDeviceProfile(), probe, settingsJob.await(), smJob.await(), rebindApps(inv.launcherPackages, activeSnapshotsByKey, probe, activeNetworkModes),
            inv.bloatBase.map { it.copy(isEnabled = it.isEnabled && it.packageName !in probe.disabledPackages, appliedSnapshotId = activeSnapshotsByKey["pkg:${it.packageName}"]) }.sortedWith(compareByDescending<DetectedBloatwareState> { it.isInstalled }.thenByDescending { it.isEnabled }.thenBy { it.riskLevel }),
            rebindTelemetry(inv.telemetryBase, activeSnapshotsByKey, probe),
            inv.shakeAds.map { a -> val s = activeSnapshotsByKey["shake:${a.packageName}"]; val off = a.packageName in liveDisabledShakePkgs || (a.matchedAdComponents.isNotEmpty() && isAnyCompDisabledLocal(pm, a.packageName, a.matchedAdComponents)); a.copy(isDisabledByTuner = s != null || off || (a.matchedAdComponents.isEmpty() && a.packageName in probe.sensorRestrictedPackages), appliedSnapshotId = s) }.sortedWith(compareBy<DetectedShakeAdAppState> { it.riskTier }.thenByDescending { it.isDisabledByTuner }.thenBy { it.appName }))
    }

    private fun refreshLiveDisabledShakeSet(shakeAds: List<DetectedShakeAdAppState>) { val pm = context.packageManager; liveDisabledShakePkgs = shakeAds.filter { it.matchedAdComponents.isNotEmpty() && isAnyCompDisabledLocal(pm, it.packageName, it.matchedAdComponents) }.mapTo(HashSet()) { it.packageName } }
    private fun isAnyCompDisabledLocal(pm: PackageManager, pkg: String, comps: List<String>) = comps.any { comp -> runCatching { pm.getComponentEnabledSetting(ComponentName(pkg, comp)) }.getOrDefault(0).let { it == PackageManager.COMPONENT_ENABLED_STATE_DISABLED || it == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER } }

    fun readSettingRawValue(ns: SettingNamespace, key: String, companionKey: String? = null): String? {
        fun get(k: String) = runCatching { val r = context.contentResolver; when (ns) { SettingNamespace.GLOBAL -> Settings.Global.getString(r, k); SettingNamespace.SECURE -> Settings.Secure.getString(r, k); SettingNamespace.SYSTEM -> Settings.System.getString(r, k) } }.getOrNull()
        return get(key) ?: companionKey?.let(::get)
    }

    suspend fun inspectSystemSettings(activeSnapshotsByKey: Map<String, Long>) = withContext(Dispatchers.IO) {
        OneUiCatalog.systemSettings.map { d -> val raw = readSettingRawValue(d.namespace, d.key, d.companionKey); val id = activeSnapshotsByKey["setting:${d.namespace.cliName}:${d.key}"]; LiveSystemSettingState(d, raw ?: d.defaultFallbackValue, raw != null, id != null, raw != null && raw != d.defaultFallbackValue, id) }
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
        val knownTel = OneUiCatalog.carrierTelemetryRegistry.mapTo(HashSet()) { it.packageName }; val knownBloat = OneUiCatalog.bloatwareRegistry.mapTo(HashSet()) { it.packageName }
        val keywords = listOf("systemhelper", "antifraud", "fanzha", "telemetry", "diag", "analytics", "cmcc", "unicom", "chinatelecom", "softsim", "omc")
        val launcherInfos = queryLauncherActivities(pm).mapNotNull { it.activityInfo }.filter { it.packageName != context.packageName }.distinctBy { it.packageName }; val launcherSet = launcherInfos.mapTo(HashSet()) { it.packageName }
        val thirdPartyFlags = PackageManager.GET_PERMISSIONS or PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS or PackageManager.GET_PROVIDERS
        val parsed = launcherInfos.chunked((launcherInfos.size / 8).coerceAtLeast(10)).map { batch ->
            async(Dispatchers.Default) {
                batch.mapNotNull { actInfo ->
                    val pkg = actInfo.packageName; val preSys = actInfo.applicationInfo?.let { (it.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0 } ?: false
                    val info = getPkgInfo(pm, pkg, if (preSys) PackageManager.GET_PERMISSIONS else thirdPartyFlags) ?: getPkgInfo(pm, pkg, PackageManager.GET_PERMISSIONS) ?: return@mapNotNull null
                    val ai = info.applicationInfo ?: return@mapNotNull null; val label = runCatching { pm.getApplicationLabel(ai).toString() }.getOrDefault(pkg)
                    val isSys = (ai.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0; val perms = info.requestedPermissions.orEmpty(); val stopped = (ai.flags and ApplicationInfo.FLAG_STOPPED) != 0
                    Triple(ManagedAppState(pkg, label, ai.uid, isSys, stopped, pkg in running, runCatching { pwr?.isIgnoringBatteryOptimizations(pkg) ?: false }.getOrDefault(false), perms.any { it == Manifest.permission.INTERNET }, false),
                        if (!isSys) detectShakeAdFromPkgInfo(pm, info, pkg, label, perms) else null,
                        if (pkg !in knownTel && pkg !in knownBloat) buildDynamicTelemetryHit(pm, pkg, label, ai.enabled, stopped, running, keywords) else null)
                }
            }
        }.awaitAll().flatten()
        val apps = ArrayList<ManagedAppState>(parsed.size); val shakes = ArrayList<DetectedShakeAdAppState>(); val dynTel = ArrayList<DetectedTelemetryState>()
        for ((a, s, t) in parsed) { apps.add(a); if (s != null) shakes.add(s); if (t != null) dynTel.add(t) }
        for (pkg in probe.allInstalledPackages) if (pkg != context.packageName && pkg !in launcherSet && pkg !in knownTel && pkg !in knownBloat) buildDynamicTelemetryHit(pm, pkg, null, pkg !in probe.disabledPackages, false, running, keywords)?.let(dynTel::add)
        CachedDeviceInventory(apps, shakes, bloatDef.await(), telDef.await() + dynTel)
    }

    private fun buildDynamicTelemetryHit(pm: PackageManager, pkg: String, cachedLabel: String?, defEn: Boolean, stopped: Boolean, running: Set<String>, keywords: List<String>): DetectedTelemetryState? {
        val lower = pkg.lowercase(); if (keywords.none { lower.contains(it) }) return null
        val isAF = lower.contains("systemhelper") || lower.contains("antifraud") || lower.contains("fanzha")
        val ci = getPkgInfo(pm, pkg, PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS); val ai = ci?.applicationInfo; val label = cachedLabel ?: ai?.let { runCatching { pm.getApplicationLabel(it).toString() }.getOrNull() } ?: pkg
        return DetectedTelemetryState(pkg, if (isAF) "$label (疑似反诈 / SystemHelper 插件)" else "$label (动态特征命中)", if (isAF) "运营商反诈 / 启发式识别" else "启发式特征检测", ComponentRiskLevel.CAUTION, if (isAF) "检测到无桌面图标的 SystemHelper/反诈特征后台组件，可通过 Shizuku 立即停止、冻结并随时还原。" else "包名或组件结构包含遥测/运营商特征标识，建议按需核查后台服务与广播。", true, ai?.enabled ?: defEn, ai?.let { (it.flags and ApplicationInfo.FLAG_STOPPED) != 0 } ?: stopped, pkg in running, ci?.receivers?.size ?: 0, ci?.services?.size ?: 0, true)
    }

    private fun detectShakeAdFromPkgInfo(pm: PackageManager, ci: PackageInfo, pkg: String, label: String, perms: Array<out String>): DetectedShakeAdAppState? {
        val sensorPerms = perms.filter { it.endsWith("HIGH_SAMPLING_RATE_SENSORS") || it.endsWith("BODY_SENSORS") || it.endsWith("ACTIVITY_RECOGNITION") }
        val sdks = linkedSetOf<String>(); val comps = linkedSetOf<String>()
        listOf(ci.activities, ci.services, ci.receivers, ci.providers).forEach { arr -> arr?.forEach { c -> for (sig in OneUiCatalog.shakeAdSdkSignatures) if (c.name.contains(sig.prefix)) { sdks.add(sig.sdkNameZh); if (comps.size < 32) comps.add(c.name) } } }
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
        }.sortedWith(compareByDescending<ManagedAppState> { it.isBackgroundRestrictedByTuner || it.isClipboardRestrictedByTuner || it.isNetworkRestrictedByTuner }.thenByDescending { it.isRunningProcess }.thenBy { it.isSystemApp }.thenBy { it.appName })

    private fun rebindTelemetry(base: List<DetectedTelemetryState>, snaps: Map<String, Long>, probe: LiveSystemAuditProbe) = base.map { it.copy(isEnabled = it.isEnabled && it.packageName !in probe.disabledPackages, appliedSnapshotId = snaps["pkg:${it.packageName}"]) }.sortedWith(compareByDescending<DetectedTelemetryState> { it.isInstalled }.thenByDescending { it.isRunning }.thenByDescending { it.isEnabled }.thenBy { it.riskLevel })
    private fun isPkgEnabledLocal(pm: PackageManager, pkg: String, info: ApplicationInfo) = info.enabled && runCatching { pm.getApplicationEnabledSetting(pkg) }.getOrDefault(0).let { it != PackageManager.COMPONENT_ENABLED_STATE_DISABLED && it != PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER }
    private fun splitSections(output: String): Map<String, String> { val m = mutableMapOf<String, StringBuilder>(); var c = ""; for (l in output.lineSequence()) if (l.startsWith("::") && l.endsWith("::") && l.length >= 5) { c = l.substring(2, l.length - 2); m.getOrPut(c) { StringBuilder() } } else if (c.isNotEmpty()) m.getOrPut(c) { StringBuilder() }.appendLine(l); return m.mapValues { it.value.toString() } }
    private fun parsePkgLines(s: String?) = s.orEmpty().lineSequence().map { it.trim() }.filter { it.startsWith("package:") }.map { it.removePrefix("package:").trim() }.toSet()
    private fun parseAppOps(s: String?) = s.orEmpty().lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("No ") && !it.contains(" ") && it.contains(".") }.toSet()
    private fun queryLauncherActivities(pm: PackageManager) = runCatching { val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER); if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) pm.queryIntentActivities(i, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong())) else @Suppress("DEPRECATION") pm.queryIntentActivities(i, PackageManager.MATCH_ALL) }.getOrDefault(emptyList())
    private fun readRunningProcessPackages() = runCatching { val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager; @Suppress("DEPRECATION") am?.runningAppProcesses?.flatMap { it.pkgList?.toList().orEmpty() }?.toSet() }.getOrNull().orEmpty()
    private fun getPkgInfo(pm: PackageManager, pkg: String, flags: Int) = runCatching { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(flags.toLong())) else @Suppress("DEPRECATION") pm.getPackageInfo(pkg, flags) }.getOrNull()
    private fun prop(k: String) = runCatching { Class.forName("android.os.SystemProperties").getMethod("get", String::class.java, String::class.java).invoke(null, k, "") as? String ?: "" }.getOrDefault("").trim()
}
