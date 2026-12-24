package com.example.data.engine

import android.content.Context
import android.provider.Settings
import androidx.compose.runtime.Immutable
import com.example.data.local.*
import com.example.data.registry.*
import com.example.shizuku.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class OperationActionOutcome(val success: Boolean, val messageZh: String, val executionMode: ExecutionMode, val adbCommandPreview: String? = null)

@Immutable
data class RestoreProgressState(
    val isRunning: Boolean = false,
    val total: Int = 0,
    val completed: Int = 0,
    val succeeded: Int = 0,
    val failed: Int = 0,
    val currentTitle: String = "",
    val currentCategory: String = "",
    val finished: Boolean = false,
    val cancelled: Boolean = false,
    val summaryMessage: String = "",
    val failedTitles: List<String> = emptyList()
)

class TunerRepository(private val context: Context, private val dao: OperationSnapshotDao, val shizukuBridge: ShizukuBridge, val inspector: DeviceInspector) {
    val allSnapshots = dao.observeAll(); val activeSnapshots = dao.observeApplied()
    private fun canWriteSys() = runCatching { Settings.System.canWrite(context) }.getOrDefault(false)
    private fun canWriteSecure() = inspector.canWriteSecureSettings()
    private fun shizukuReady() = shizukuBridge.isReadyFast() || shizukuBridge.refreshStatus() == ShizukuStatus.READY
    private fun modeNow() = if (shizukuReady()) ExecutionMode.SHIZUKU else ExecutionMode.GUIDED_STAGE
    private fun q(s: String) = "'${s.replace("'", "'\\''")}'"
    private fun putCmd(ns: SettingNamespace, k: String, v: String) = "settings put ${ns.cliName} $k ${if (v.isEmpty() || v.contains(' ') || v.contains(',')) "\"$v\"" else v}"
    private fun bgCmd(p: String, on: Boolean) = if (on) "cmd appops set $p RUN_ANY_IN_BACKGROUND ignore && am set-standby-bucket $p restricted" else "cmd appops set $p RUN_ANY_IN_BACKGROUND default && am set-standby-bucket $p active"
    private fun pkgOff(p: String) = "am force-stop $p && pm disable-user --user 0 $p"
    private fun netAllow(p: String, u: Int) = "cmd connectivity set-package-networking-enabled true $p 2>/dev/null; cmd netpolicy remove restrict-background-blacklist $u && cmd appops set $p RUN_ANY_IN_BACKGROUND default"
    private fun netApply(p: String, u: Int, blk: Boolean) = if (blk) "cmd connectivity set-chain3-enabled true && cmd connectivity set-package-networking-enabled false $p" else "cmd connectivity set-package-networking-enabled true $p 2>/dev/null; cmd netpolicy add restrict-background-blacklist $u && cmd appops set $p RUN_ANY_IN_BACKGROUND ignore"
    private fun shakeCmds(p: String, cs: List<String>, off: Boolean) = buildList {
        val op = if (off) "ignore" else "default"
        add("cmd appops set $p HIGH_SAMPLING_RATE_SENSORS $op 2>/dev/null; cmd appops set $p BODY_SENSORS $op 2>/dev/null; cmd appops set $p ACTIVITY_RECOGNITION $op 2>/dev/null; true")
        cs.chunked(24).forEach { ch -> val a = ch.joinToString(" ") { q("$p/$it") }; add(if (off) "for c in $a; do pm disable --user 0 \"\$c\" >/dev/null 2>&1 || pm disable \"\$c\" >/dev/null 2>&1; done; true" else "for c in $a; do pm default-state \"\$c\" >/dev/null 2>&1 || pm enable \"\$c\" >/dev/null 2>&1; done; true") }
        if (off) add("am force-stop $p")
    }

    private fun refreshValuesFor(opt: String): Triple<String, String, String> = when (opt) {
        "lock_120" -> Triple("120.0", "120.0", "2")
        "lock_96" -> Triple("96.0", "96.0", "2")
        "lock_60" -> Triple("60.0", "60.0", "0")
        else -> Triple("24.0", "120.0", "2")
    }
    private fun refreshShellCmd(opt: String): String {
        val (minR, peakR, modeR) = refreshValuesFor(opt)
        return "settings put system peak_refresh_rate $peakR && settings put system min_refresh_rate $minR && (settings put secure refresh_rate_mode $modeR 2>/dev/null || true)"
    }
    private fun refreshDirectWrite(opt: String): (() -> Boolean)? = if (!canWriteSys()) null else ({
        val (minR, peakR, _) = refreshValuesFor(opt)
        runCatching {
            val ok1 = Settings.System.putString(context.contentResolver, "peak_refresh_rate", peakR)
            val ok2 = Settings.System.putString(context.contentResolver, "min_refresh_rate", minR)
            ok1 && ok2
        }.getOrDefault(false)
    })

    private fun networkModeShellCmd(mode: String) =
        "settings put global preferred_network_mode1 $mode && (settings put global preferred_network_mode $mode 2>/dev/null || true)"
    private fun networkModeDirectWrite(mode: String): (() -> Boolean)? = if (!canWriteSecure()) null else ({
        runCatching {
            val ok1 = Settings.Global.putString(context.contentResolver, "preferred_network_mode1", mode)
            Settings.Global.putString(context.contentResolver, "preferred_network_mode", mode)
            ok1
        }.getOrDefault(false)
    })

    private fun settingApplyCmd(d: SystemSettingDefinition, v: String): String = when (d.id) {
        "refresh_rate_lock" -> refreshShellCmd(v)
        "preferred_network_mode" -> networkModeShellCmd(v)
        else -> if (d.id == "status_bar_blacklist" && v.isEmpty()) "settings delete secure icon_blacklist" else putCmd(d.namespace, d.key, v)
    }
    private fun settingRestoreCmd(d: SystemSettingDefinition): String = settingApplyCmd(d, d.defaultFallbackValue)
    private fun settingDirectWrite(d: SystemSettingDefinition, v: String): (() -> Boolean)? = when {
        d.id == "refresh_rate_lock" -> refreshDirectWrite(v)
        d.id == "preferred_network_mode" -> networkModeDirectWrite(v)
        d.namespace == SettingNamespace.SYSTEM && d.supportsDirectSystemWrite -> sysPut(d.key, v)
        else -> null
    }

    private fun snap(k: String, c: OperationCategory, t: String, tgt: String, p: String, cur: String, a: String, u: String) = OperationSnapshotEntity(operationKey = k, category = c, title = t, targetIdentifier = tgt, previousValue = p, appliedValue = cur, applyCommand = a, undoCommand = u, executionMode = ExecutionMode.SHIZUKU, status = OperationStatus.APPLIED)
    private fun sysPut(k: String?, v: String): (() -> Boolean)? = if (!canWriteSys() || k.isNullOrBlank()) null else ({ runCatching { Settings.System.putString(context.contentResolver, k, v) }.getOrDefault(false) })
    private fun directForSnapshot(e: OperationSnapshotEntity, value: String): (() -> Boolean)? = when {
        e.operationKey == "setting:system:min_refresh_rate" -> refreshDirectWrite(value)
        e.operationKey == "setting:global:preferred_network_mode1" -> networkModeDirectWrite(value)
        e.category == OperationCategory.SYSTEM_SETTING && e.targetIdentifier.startsWith("system.") -> sysPut(e.targetIdentifier.removePrefix("system."), value)
        e.category == OperationCategory.SMART_MANAGER && e.applyCommand.startsWith("settings put system ") -> sysPut(e.targetIdentifier, value)
        else -> null
    }

    private suspend fun exec(cmd: String, ok: String, fail: String, direct: (() -> Boolean)? = null, directMsg: String? = null, unprivFailMsg: String? = null): OperationActionOutcome {
        if (shizukuReady()) { val r = shizukuBridge.executeShell(cmd); return if (r.isSuccess) OperationActionOutcome(true, ok, ExecutionMode.SHIZUKU, cmd) else OperationActionOutcome(false, "$fail：${r.stderr.ifBlank { r.stdout }}", ExecutionMode.SHIZUKU, cmd) }
        if (direct != null && direct()) return OperationActionOutcome(true, directMsg ?: ok, ExecutionMode.SYSTEM_WRITE, cmd)
        return OperationActionOutcome(false, unprivFailMsg ?: "未连接或未授权 Shizuku，无法真机执行，请先完成配对授权", ExecutionMode.GUIDED_STAGE, cmd)
    }
    private suspend fun upsert(k: String, c: OperationCategory, t: String, tgt: String, p: String, cur: String, a: String, u: String, m: ExecutionMode) {
        val now = System.currentTimeMillis(); val old = dao.getActiveByKey(k)
        if (old != null) dao.update(old.copy(title = t, previousValue = p, appliedValue = cur, applyCommand = a, undoCommand = u, executionMode = m, updatedAtMillis = now))
        else dao.insert(snap(k, c, t, tgt, p, cur, a, u).copy(executionMode = m, createdAtMillis = now, updatedAtMillis = now))
    }

    suspend fun verifyAndLockDriftedSettings(snapshots: List<OperationSnapshotEntity>, settings: List<LiveSystemSettingState>, smartManager: List<SmartManagerFeatureState>): Int = withContext(Dispatchers.IO) {
        val ready = shizukuReady(); val writeSys = canWriteSys(); if (!ready && !writeSys) return@withContext 0
        val sMap = settings.associateBy { "setting:${it.definition.namespace.cliName}:${it.definition.key}" }; val smMap = smartManager.associateBy { "sm:${it.definition.id}" }
        val drifted = snapshots.filter { s ->
            s.status == OperationStatus.APPLIED && when (s.category) {
                OperationCategory.SYSTEM_SETTING -> sMap[s.operationKey]?.let { DeviceInspector.normalizeSettingValue(it.definition.key, it.currentValue) != (DeviceInspector.normalizeSettingValue(it.definition.key, s.appliedValue) ?: s.appliedValue) } == true
                OperationCategory.SMART_MANAGER -> smMap[s.operationKey]?.let { it.definition.controlType == SmartManagerControlType.SETTING_SWITCH && (if (it.isCurrentlyEnabled) it.definition.enabledValue else it.definition.disabledValue) != s.appliedValue } == true
                else -> false
            }
        }
        if (drifted.isEmpty()) 0
        else if (ready) shizukuBridge.executeShellBatch(drifted.map { it.applyCommand }).count { it.isSuccess }
        else drifted.count { directForSnapshot(it, it.appliedValue)?.invoke() == true }
    }

    suspend fun applySystemSetting(d: SystemSettingDefinition, newValue: String) = withContext(Dispatchers.IO) {
        val k = "setting:${d.namespace.cliName}:${d.key}"
        val stockDefault = d.defaultFallbackValue
        val a = settingApplyCmd(d, newValue)
        val u = settingRestoreCmd(d)
        val direct = settingDirectWrite(d, newValue)
        val unprivHint = when {
            d.id == "refresh_rate_lock" && !canWriteSys() -> "请授予本应用「修改系统设置」权限或授权 Shizuku，即可锁定刷新率"
            d.id == "preferred_network_mode" -> "修改首选网络模式需要 Shizuku 或 WRITE_SECURE_SETTINGS 权限"
            else -> null
        }
        exec(a, "已写入并开启锁固守护「${d.titleZh}」", "写入系统设置失败", direct, "已免无线调试直写「${d.titleZh}」", unprivHint)
            .also { if (it.success) upsert(k, OperationCategory.SYSTEM_SETTING, d.titleZh, "${d.namespace.cliName}.${d.key}", stockDefault, newValue, a, u, it.executionMode) }
    }

    suspend fun restoreSystemSettingDefault(d: SystemSettingDefinition) = withContext(Dispatchers.IO) {
        val dv = d.defaultFallbackValue
        val existing = dao.getActiveByKey("setting:${d.namespace.cliName}:${d.key}")
        val cmd = settingRestoreCmd(d)
        val direct = settingDirectWrite(d, dv)
        exec(cmd, "已还原「${d.titleZh}」系统初始状态 ($dv)", "恢复系统初始状态失败", direct, "已还原「${d.titleZh}」系统初始状态 ($dv)")
            .also { if (it.success && existing != null) dao.update(existing.copy(status = OperationStatus.UNDONE, updatedAtMillis = System.currentTimeMillis())) }
    }

    suspend fun toggleSmartManagerFeature(feature: SmartManagerFeatureState, targetEnabled: Boolean) = withContext(Dispatchers.IO) {
        val d = feature.definition; val k = "sm:${d.id}"; val ex = dao.getActiveByKey(k)
        val targetPkg = feature.resolvedTarget.ifBlank { d.targetKeyOrPackage }
        val stockValue = if (d.defaultEnabled) d.enabledValue else d.disabledValue
        if (ex != null && ((d.controlType == SmartManagerControlType.PACKAGE_COMPONENT && targetEnabled) || (d.controlType == SmartManagerControlType.SETTING_SWITCH && stockValue == (if (targetEnabled) d.enabledValue else d.disabledValue)))) {
            return@withContext undoSnapshot(ex.id)
        }
        val (a, u, p, n) = when (d.controlType) {
            SmartManagerControlType.PACKAGE_COMPONENT -> if (targetEnabled) arrayOf("pm enable $targetPkg", "pm enable $targetPkg", "enabled", "enabled") else arrayOf(pkgOff(targetPkg), "pm enable $targetPkg", "enabled", "disabled-user")
            SmartManagerControlType.SETTING_SWITCH -> {
                val ns = d.settingNamespace ?: SettingNamespace.GLOBAL
                val next = if (targetEnabled) d.enabledValue else d.disabledValue
                arrayOf(putCmd(ns, d.targetKeyOrPackage, next), putCmd(ns, d.targetKeyOrPackage, stockValue), stockValue, next)
            }
        }
        val sk = if (d.controlType == SmartManagerControlType.SETTING_SWITCH && d.settingNamespace == SettingNamespace.SYSTEM) d.targetKeyOrPackage else null
        exec(a, "已${if (targetEnabled) "启用" else "停用"}「${d.titleZh}」", "智能管理器调校失败", sysPut(sk, n), "已更新「${d.titleZh}」").also { out ->
            if (out.success) {
                if (d.controlType == SmartManagerControlType.PACKAGE_COMPONENT) inspector.patchProbePackageDisabled(targetPkg, !targetEnabled)
                if (!(ex == null && feature.isModifiedOutsideDb && targetEnabled == d.defaultEnabled)) upsert(k, OperationCategory.SMART_MANAGER, "智能管理器 · ${d.titleZh}", targetPkg, p, n, a, u, out.executionMode)
            }
        }
    }

    private suspend fun reversibleToggle(k: String, cat: OperationCategory, t: String, tgt: String, on: Boolean, p: String, cur: String, a: String, u: String, ok: String, fail: String, rOk: String, rFail: String, onPatch: (Boolean) -> Unit = {}) = withContext(Dispatchers.IO) {
        val ex = dao.getActiveByKey(k)
        if (!on) return@withContext ex?.let { undoSnapshot(it.id) } ?: exec(u, rOk, rFail).also { if (it.success) onPatch(false) }
        if (ex != null && !shizukuReady()) return@withContext OperationActionOutcome(false, "未连接或未授权 Shizuku，无法操作", ExecutionMode.GUIDED_STAGE, a)
        if (ex != null) return@withContext OperationActionOutcome(true, ok, ex.executionMode, ex.applyCommand)
        exec(a, ok, fail).also { if (it.success) { onPatch(true); upsert(k, cat, t, tgt, p, cur, a, u, it.executionMode) } }
    }
    suspend fun toggleBackgroundRestriction(pkg: String, appName: String, restrict: Boolean) = reversibleToggle("bg:$pkg", OperationCategory.BACKGROUND_ACTIVITY, "限制后台 · $appName", pkg, restrict, "default (active)", "ignore (restricted)", bgCmd(pkg, true), bgCmd(pkg, false), "已限制「$appName」后台活动", "后台限制失败", "已恢复「$appName」系统初始后台策略", "恢复后台策略失败") { inspector.patchProbeAppOps(pkg, "bg", it) }
    suspend fun toggleClipboardPermission(pkg: String, appName: String, restrict: Boolean) = reversibleToggle("clip:$pkg", OperationCategory.CLIPBOARD_PERM, "禁读剪贴板 · $appName", pkg, restrict, "default", "ignore", "cmd appops set $pkg READ_CLIPBOARD ignore", "cmd appops set $pkg READ_CLIPBOARD default", "已禁止「$appName」读取剪贴板", "剪贴板限制失败", "已恢复「$appName」剪贴板默认权限", "恢复剪贴板权限失败") { inspector.patchProbeAppOps(pkg, "clip", it) }
    suspend fun toggleGlobalDataSaver(enable: Boolean) = reversibleToggle("net:global_data_saver", OperationCategory.NETWORK_PERM, "全局省流量 (Data Saver)", "netpolicy.restrict-background", enable, "false", "true", "cmd netpolicy set restrict-background true", "cmd netpolicy set restrict-background false", "已开启全局后台联网限制", "全局联网策略修改失败", "已关闭全局后台联网限制", "恢复全局联网失败")
    suspend fun setAppNetworkMode(pkg: String, appName: String, uid: Int, mode: AppNetworkMode) = withContext(Dispatchers.IO) {
        val k = "net:$pkg"; val ex = dao.getActiveByKey(k); val allowCmd = netAllow(pkg, uid)
        if (mode == AppNetworkMode.ALLOW) return@withContext ex?.let { undoSnapshot(it.id) } ?: exec(allowCmd, "已恢复「$appName」系统初始联网", "恢复联网失败").also { if (it.success) inspector.patchProbeNetworkMode(uid, AppNetworkMode.ALLOW) }
        val blk = mode == AppNetworkMode.BLOCK_ALL; val apply = netApply(pkg, uid, blk)
        exec(apply, if (blk) "已完全禁止「$appName」联网" else "已限制「$appName」后台联网", "联网权限修改失败")
            .also { if (it.success) { inspector.patchProbeNetworkMode(uid, mode); upsert(k, OperationCategory.NETWORK_PERM, if (blk) "完全断网 · $appName" else "限制后台联网 · $appName", "$pkg (UID $uid)", "allow", if (blk) "block-all" else "restrict-background", apply, allowCmd, it.executionMode) } }
    }

    suspend fun disableShakeAdBehavior(app: DetectedShakeAdAppState) = withContext(Dispatchers.IO) {
        val cmds = shakeCmds(app.packageName, app.matchedAdComponents, true); val apply = cmds.joinToString("; "); val undo = shakeCmds(app.packageName, app.matchedAdComponents, false).joinToString("; ")
        if (!shizukuReady()) return@withContext OperationActionOutcome(false, "未连接或未授权 Shizuku，无法冻结「${app.appName}」摇一摇广告组件", ExecutionMode.GUIDED_STAGE, apply)
        val res = shizukuBridge.executeShellBatch(cmds)
        if (res.none { it.isSuccess } || res.lastOrNull()?.isSuccess != true) return@withContext OperationActionOutcome(false, "摇一摇阻断失败：${res.firstOrNull { !it.isSuccess }?.stderr.orEmpty()}", ExecutionMode.SHIZUKU, apply)
        inspector.patchProbeAppOps(app.packageName, "shake", true); inspector.patchAppStopped(app.packageName)
        upsert("shake:${app.packageName}", OperationCategory.SHAKE_AD, "禁用摇一摇 · ${app.appName}", app.packageName, "sensors=default, adComponents=${app.matchedAdComponents.size}", "sensors=ignore, adComponents=disabled", apply, undo, ExecutionMode.SHIZUKU)
        OperationActionOutcome(true, "已禁用「${app.appName}」共 ${app.matchedAdComponents.size} 个广告组件并强停", ExecutionMode.SHIZUKU, apply)
    }
    suspend fun restoreShakeAdBehavior(app: DetectedShakeAdAppState) = withContext(Dispatchers.IO) {
        dao.getActiveByKey("shake:${app.packageName}")?.let { return@withContext undoSnapshot(it.id) }
        val cmds = shakeCmds(app.packageName, app.matchedAdComponents, false); val preview = cmds.joinToString("; ")
        if (!shizukuReady()) return@withContext OperationActionOutcome(false, "未连接或未授权 Shizuku，无法还原「${app.appName}」摇一摇限制", ExecutionMode.GUIDED_STAGE, preview)
        if (!shizukuBridge.executeShellBatch(cmds).any { it.isSuccess }) return@withContext OperationActionOutcome(false, "还原摇一摇限制失败", ExecutionMode.SHIZUKU, preview)
        inspector.patchProbeAppOps(app.packageName, "shake", false)
        OperationActionOutcome(true, "已还原「${app.appName}」传感器与广告组件至系统初始状态", ExecutionMode.SHIZUKU, preview)
    }
    suspend fun forceStopApp(packageName: String, appName: String) = withContext(Dispatchers.IO) { exec("am force-stop $packageName", "已强行停止「$appName」", "终止进程失败").also { if (it.success) inspector.patchAppStopped(packageName) } }
    suspend fun stopAndDisableComponent(packageName: String, titleZh: String, category: OperationCategory) = reversibleToggle("pkg:$packageName", category, "停用组件 · $titleZh", packageName, true, "enabled", "disabled-user", pkgOff(packageName), "pm enable $packageName", "已终止并冻结「$titleZh」", "组件冻结失败", "", "") { inspector.patchProbePackageDisabled(packageName, it) }
    suspend fun restorePackageComponent(pkg: String, titleZh: String) = withContext(Dispatchers.IO) { dao.getActiveByKey("pkg:$pkg")?.let { return@withContext undoSnapshot(it.id) }; exec("pm enable $pkg", "已恢复「$titleZh」初始启用状态", "恢复组件失败").also { if (it.success) inspector.patchProbePackageDisabled(pkg, false) } }

    private suspend fun executeUndoSegments(
        cmd: String,
        isCancelled: (() -> Boolean)? = null
    ): ShellExecutionResult {
        val segments = splitUndoSegments(cmd)
        if (segments.size <= 1) return shizukuBridge.executeShell(cmd)
        var anyOk = false
        var lastFatal: ShellExecutionResult? = null
        var firstErr: String? = null
        for (seg in segments) {
            if (isCancelled?.invoke() == true) break
            val r = shizukuBridge.executeShell(seg)
            if (r.isSuccess) {
                anyOk = true
            } else {
                val msg = r.stderr.ifBlank { r.stdout }
                if (firstErr == null && msg.isNotBlank()) firstErr = msg
                if (msg.contains("超时") || msg.contains("断开") || msg.contains("连接") || msg.contains("过长")) {
                    lastFatal = r
                    break
                }
            }
        }
        return when {
            lastFatal != null && !anyOk -> lastFatal
            anyOk -> ShellExecutionResult(0, "", "")
            else -> ShellExecutionResult(-1, "", firstErr ?: "分段还原失败")
        }
    }

    suspend fun undoSnapshot(id: Long): OperationActionOutcome = withContext(Dispatchers.IO) {
        val e = dao.getById(id) ?: return@withContext OperationActionOutcome(false, "未找到对应的可逆操作记录", ExecutionMode.GUIDED_STAGE)
        val directUndo = directForSnapshot(e, e.previousValue)
        val ready = shizukuReady()
        if (!ready && directUndo == null) return@withContext OperationActionOutcome(false, "未连接或未授权 Shizuku，无法执行撤销操作", ExecutionMode.GUIDED_STAGE, e.undoCommand)
        if (e.status == OperationStatus.UNDONE) return@withContext OperationActionOutcome(true, "该操作此前已还原", e.executionMode)
        val out = if (ready && splitUndoSegments(e.undoCommand).size > 1) {
            val r = executeUndoSegments(e.undoCommand)
            if (r.isSuccess) OperationActionOutcome(true, "已还原「${e.title}」至系统初始 (${e.previousValue})", ExecutionMode.SHIZUKU, e.undoCommand)
            else OperationActionOutcome(false, "还原失败：${r.stderr.ifBlank { r.stdout }}", ExecutionMode.SHIZUKU, e.undoCommand)
        } else {
            exec(e.undoCommand, "已还原「${e.title}」至系统初始 (${e.previousValue})", "还原失败", directUndo, "已还原「${e.title}」至系统初始")
        }
        if (out.success) {
            inspector.patchAfterSnapshotChange(e, true)
            dao.update(e.copy(status = OperationStatus.UNDONE, updatedAtMillis = System.currentTimeMillis()))
        }
        out
    }

    suspend fun redoSnapshot(id: Long) = withContext(Dispatchers.IO) {
        val e = dao.getById(id) ?: return@withContext OperationActionOutcome(false, "未找到操作记录", ExecutionMode.GUIDED_STAGE)
        exec(e.applyCommand, "已重新应用「${e.title}」", "重新应用失败", directForSnapshot(e, e.appliedValue)).also { if (it.success) { inspector.patchAfterSnapshotChange(e, false); dao.update(e.copy(status = OperationStatus.APPLIED, executionMode = it.executionMode, updatedAtMillis = System.currentTimeMillis())) } }
    }

    suspend fun undoAllApplied(
        onProgress: ((RestoreProgressState) -> Unit)? = null,
        isCancelled: (() -> Boolean)? = null
    ): OperationActionOutcome = withContext(Dispatchers.IO) {
        val ready = shizukuReady()
        val list = dao.getAllAppliedOnce()
        val hasDirectUndoable = list.any { directForSnapshot(it, it.previousValue) != null }
        if (!ready && !hasDirectUndoable) {
            return@withContext OperationActionOutcome(false, "未连接或未授权 Shizuku，无法执行撤销还原，请先完成配对授权", ExecutionMode.GUIDED_STAGE)
        }
        if (list.isEmpty()) {
            return@withContext OperationActionOutcome(true, "当前没有待还原的操作", ExecutionMode.SHIZUKU)
        }

        val total = list.size
        var completed = 0
        var succeeded = 0
        var failed = 0
        var cancelled = false
        var firstError: String? = null
        val failedTitles = mutableListOf<String>()

        onProgress?.invoke(
            RestoreProgressState(
                isRunning = true,
                total = total,
                completed = 0,
                succeeded = 0,
                failed = 0,
                currentTitle = list.first().title,
                currentCategory = list.first().category.labelZh
            )
        )

        for (e in list) {
            if (isCancelled?.invoke() == true) {
                cancelled = true
                break
            }
            onProgress?.invoke(
                RestoreProgressState(
                    isRunning = true,
                    total = total,
                    completed = completed,
                    succeeded = succeeded,
                    failed = failed,
                    currentTitle = e.title,
                    currentCategory = e.category.labelZh,
                    failedTitles = failedTitles.toList()
                )
            )

            val ok = if (ready) {
                val r = executeUndoSegments(e.undoCommand, isCancelled)
                if (!r.isSuccess && isCancelled?.invoke() == true) {
                    cancelled = true
                    break
                }
                if (!r.isSuccess && firstError == null) {
                    firstError = r.stderr.ifBlank { r.stdout }.ifBlank { "执行失败" }
                }
                r.isSuccess
            } else {
                directForSnapshot(e, e.previousValue)?.invoke() == true
            }

            if (ok) {
                inspector.patchAfterSnapshotChange(e, true)
                dao.update(e.copy(status = OperationStatus.UNDONE, updatedAtMillis = System.currentTimeMillis()))
                succeeded++
            } else {
                failed++
                failedTitles.add(e.title)
            }
            completed++

            onProgress?.invoke(
                RestoreProgressState(
                    isRunning = true,
                    total = total,
                    completed = completed,
                    succeeded = succeeded,
                    failed = failed,
                    currentTitle = e.title,
                    currentCategory = e.category.labelZh,
                    failedTitles = failedTitles.toList()
                )
            )
        }

        val summary = when {
            cancelled -> "已停止剩余操作：成功还原 $succeeded 项" + if (failed > 0) "，失败 $failed 项" else ""
            succeeded == 0 -> firstError?.let { "还原失败：$it" } ?: "未连接或未授权 Shizuku，无法撤销还原需要系统权限的操作"
            failed > 0 -> "已还原 $succeeded/$total 项，$failed 项未完成（可能已卸载或受限）"
            else -> "已将 $succeeded 项更改还原至系统初始状态"
        }

        onProgress?.invoke(
            RestoreProgressState(
                isRunning = false,
                total = total,
                completed = completed,
                succeeded = succeeded,
                failed = failed,
                currentTitle = if (cancelled) "已手动停止" else if (failed == 0) "全部还原完成" else "还原完成（含部分跳过）",
                currentCategory = "",
                finished = true,
                cancelled = cancelled,
                summaryMessage = summary,
                failedTitles = failedTitles.toList()
            )
        )

        val mode = if (ready) ExecutionMode.SHIZUKU else if (succeeded > 0) ExecutionMode.SYSTEM_WRITE else ExecutionMode.GUIDED_STAGE
        OperationActionOutcome(success = succeeded > 0, messageZh = summary, executionMode = mode)
    }

    companion object {
        internal fun splitUndoSegments(cmd: String, maxSegmentTriggerChars: Int = 900): List<String> {
            val trimmed = cmd.trim()
            if (trimmed.isEmpty() || trimmed.length <= maxSegmentTriggerChars || !trimmed.contains("; ")) {
                return listOf(cmd)
            }
            val segments = mutableListOf<String>()
            val buf = StringBuilder()
            var inSingle = false
            var inDouble = false
            var blockDepth = 0
            var i = 0
            fun isWordBoundaryChar(ch: Char) = ch.isWhitespace() || ch == ';' || ch == '&' || ch == '|' || ch == '(' || ch == ')'
            fun matchesKeyword(pos: Int, kw: String): Boolean {
                val end = pos + kw.length
                if (end > trimmed.length) return false
                if (!trimmed.regionMatches(pos, kw, 0, kw.length)) return false
                val beforeOk = pos == 0 || isWordBoundaryChar(trimmed[pos - 1])
                val afterOk = end == trimmed.length || isWordBoundaryChar(trimmed[end])
                return beforeOk && afterOk
            }
            while (i < trimmed.length) {
                val c = trimmed[i]
                when {
                    c == '\\' && i + 1 < trimmed.length && !inSingle -> {
                        buf.append(c).append(trimmed[i + 1])
                        i += 2
                        continue
                    }
                    c == '\'' && !inDouble -> { inSingle = !inSingle; buf.append(c) }
                    c == '"' && !inSingle -> { inDouble = !inDouble; buf.append(c) }
                    !inSingle && !inDouble -> {
                        when {
                            matchesKeyword(i, "for") -> { blockDepth++; buf.append("for"); i += 3; continue }
                            matchesKeyword(i, "while") -> { blockDepth++; buf.append("while"); i += 5; continue }
                            matchesKeyword(i, "until") -> { blockDepth++; buf.append("until"); i += 5; continue }
                            matchesKeyword(i, "if") -> { blockDepth++; buf.append("if"); i += 2; continue }
                            matchesKeyword(i, "done") -> { if (blockDepth > 0) blockDepth--; buf.append("done"); i += 4; continue }
                            matchesKeyword(i, "fi") -> { if (blockDepth > 0) blockDepth--; buf.append("fi"); i += 2; continue }
                            c == ';' && blockDepth == 0 && i + 1 < trimmed.length && trimmed[i + 1] == ' ' -> {
                                val part = buf.toString().trim()
                                if (part.isNotEmpty() && part != "true") segments.add(part)
                                buf.setLength(0)
                                i += 2
                                continue
                            }
                            else -> buf.append(c)
                        }
                    }
                    else -> buf.append(c)
                }
                i++
            }
            val tail = buf.toString().trim()
            if (tail.isNotEmpty() && tail != "true") segments.add(tail)
            return if (segments.isEmpty()) listOf(cmd) else segments
        }
    }

    private suspend fun batchApply(items: List<OperationSnapshotEntity>, onOk: (OperationSnapshotEntity) -> Unit): Int {
        if (!shizukuReady()) return 0
        val now = System.currentTimeMillis()
        val existing = dao.getAllAppliedOnce().mapTo(HashSet()) { it.operationKey }; val todo = items.filter { it.operationKey !in existing }; if (todo.isEmpty()) return 0
        val res = shizukuBridge.executeShellBatch(todo.map { it.applyCommand })
        val ins = todo.mapIndexedNotNull { idx, item -> if (res[idx].isSuccess) { onOk(item); item.copy(executionMode = ExecutionMode.SHIZUKU, createdAtMillis = now, updatedAtMillis = now) } else null }
        if (ins.isNotEmpty()) dao.insertAll(ins); return ins.size
    }
    private suspend fun batchOutcome(items: List<OperationSnapshotEntity>, emptyMsg: String, okFmt: String, failMsg: String, onOk: (OperationSnapshotEntity) -> Unit): OperationActionOutcome {
        if (!shizukuReady()) return OperationActionOutcome(false, "未连接或未授权 Shizuku，无法批量执行", ExecutionMode.GUIDED_STAGE)
        if (items.isEmpty()) return OperationActionOutcome(true, emptyMsg, ExecutionMode.SHIZUKU)
        val n = batchApply(items, onOk); return OperationActionOutcome(n > 0, if (n == 0) failMsg else okFmt.format(n), ExecutionMode.SHIZUKU)
    }
    suspend fun batchRestrictThirdPartyClipboard(apps: List<ManagedAppState>) = withContext(Dispatchers.IO) { batchOutcome(apps.filter { !it.isSystemApp && !it.isClipboardRestrictedByTuner }.map { snap("clip:${it.packageName}", OperationCategory.CLIPBOARD_PERM, "禁读剪贴板 · ${it.appName}", it.packageName, "default", "ignore", "cmd appops set ${it.packageName} READ_CLIPBOARD ignore", "cmd appops set ${it.packageName} READ_CLIPBOARD default") }, "所有第三方应用剪贴板均已受限", "已批量禁止 %d 款应用读取剪贴板", "批量限制剪贴板失败") { inspector.patchProbeAppOps(it.targetIdentifier, "clip", true) } }
    suspend fun batchDisableComponents(targets: List<Triple<String, String, OperationCategory>>, emptyMsg: String, okFmt: String) = withContext(Dispatchers.IO) { batchOutcome(targets.map { (p, t, c) -> snap("pkg:$p", c, "停用组件 · $t", p, "enabled", "disabled-user", pkgOff(p), "pm enable $p") }, emptyMsg, okFmt, "批量停用组件失败") { inspector.patchProbePackageDisabled(it.targetIdentifier, true) } }
    suspend fun batchDisableHighRiskShakeAds(apps: List<DetectedShakeAdAppState>) = withContext(Dispatchers.IO) { batchOutcome(apps.filter { !it.isDisabledByTuner && it.riskTier != ShakeAdRiskTier.LOW }.map { snap("shake:${it.packageName}", OperationCategory.SHAKE_AD, "禁用摇一摇 · ${it.appName}", it.packageName, "sensors=default, adComponents=${it.matchedAdComponents.size}", "sensors=ignore, adComponents=disabled", shakeCmds(it.packageName, it.matchedAdComponents, true).joinToString("; "), shakeCmds(it.packageName, it.matchedAdComponents, false).joinToString("; ")) }, "未发现待处理的摇一摇广告风险应用", "已批量阻断 %d 款应用的摇一摇广告", "批量阻断摇一摇失败") { inspector.patchProbeAppOps(it.targetIdentifier, "shake", true); inspector.patchAppStopped(it.targetIdentifier) } }
    private fun buildSettingSnaps(pairs: List<Pair<String, String>>, skipSame: Boolean = false) = pairs.mapNotNull { (id, v) -> OneUiCatalog.systemSettings.firstOrNull { it.id == id }?.let { d -> val raw = inspector.readSettingRawValue(d.namespace, d.key) ?: d.defaultFallbackValue; if (skipSame && raw == v) null else snap("setting:${d.namespace.cliName}:${d.key}", OperationCategory.SYSTEM_SETTING, d.titleZh, "${d.namespace.cliName}.${d.key}", d.defaultFallbackValue, v, settingApplyCmd(d, v), settingRestoreCmd(d)) } }

    suspend fun enableDeepPowerSaving(apps: List<ManagedAppState>) = withContext(Dispatchers.IO) {
        if (!shizukuReady()) return@withContext OperationActionOutcome(false, "未连接或未授权 Shizuku，无法执行一键省电冻结", ExecutionMode.GUIDED_STAGE)
        val sCount = batchApply(buildSettingSnaps(listOf("cached_apps_freezer" to "enabled", "app_auto_restriction" to "true", "wifi_scan_always" to "0", "ble_scan_always" to "0"), true)) {}
        val aCount = batchApply(apps.filter { !it.isSystemApp && !it.isBackgroundRestrictedByTuner && (it.isRunningProcess || it.isIgnoringBatteryOptimization) }.map { snap("bg:${it.packageName}", OperationCategory.BACKGROUND_ACTIVITY, "省电墓碑 · ${it.appName}", it.packageName, "default (active)", "ignore (restricted)", bgCmd(it.packageName, true), bgCmd(it.packageName, false)) }) { inspector.patchProbeAppOps(it.targetIdentifier, "bg", true) }
        OperationActionOutcome(true, if (sCount + aCount == 0) "当前省电参数及后台均已处于优化状态" else "深度省电已生效：优化 $sCount 项系统策略并限制 $aCount 款后台", ExecutionMode.SHIZUKU)
    }
    suspend fun clearUndoneHistory() = withContext(Dispatchers.IO) { dao.clearUndone() }
    suspend fun applyPreset(presetId: String) = withContext(Dispatchers.IO) {
        if (!shizukuReady()) return@withContext OperationActionOutcome(false, "未连接或未授权 Shizuku，无法应用可逆预设方案", ExecutionMode.GUIDED_STAGE)
        val p = OneUiCatalog.presets.firstOrNull { it.id == presetId } ?: return@withContext OperationActionOutcome(false, "预设方案不存在", ExecutionMode.GUIDED_STAGE)
        val n1 = batchApply(buildSettingSnaps(p.settingIdsAndValues)) {}
        val pkgSnaps = p.targetPackagesToDisable.mapNotNull { pkg -> if (!runCatching { context.packageManager.getPackageInfo(pkg, 0); true }.getOrDefault(false)) null else OneUiCatalog.bloatwareRegistry.firstOrNull { it.packageName == pkg }?.let { snap("pkg:$pkg", OperationCategory.BLOATWARE_AD, "停用组件 · ${it.titleZh}", pkg, "enabled", "disabled-user", pkgOff(pkg), "pm enable $pkg") } ?: OneUiCatalog.carrierTelemetryRegistry.firstOrNull { it.packageName == pkg }?.let { snap("pkg:$pkg", OperationCategory.CARRIER_TELEMETRY, "停用组件 · ${it.titleZh}", pkg, "enabled", "disabled-user", pkgOff(pkg), "pm enable $pkg") } }
        OperationActionOutcome(true, "已应用「${p.titleZh}」：共处理 ${n1 + batchApply(pkgSnaps) { inspector.patchProbePackageDisabled(it.targetIdentifier, true) }} 项", ExecutionMode.SHIZUKU)
    }

    suspend fun syncPreExistingChangesToLedger(systemSettings: List<LiveSystemSettingState>, smartManagerFeatures: List<SmartManagerFeatureState>, bloatwareItems: List<DetectedBloatwareState>, telemetryItems: List<DetectedTelemetryState>, shakeAdApps: List<DetectedShakeAdAppState>, managedApps: List<ManagedAppState>) = withContext(Dispatchers.IO) {
        val mode = modeNow(); val existing = dao.getAllAppliedOnce().mapTo(HashSet()) { it.operationKey }; val now = System.currentTimeMillis(); val list = mutableListOf<OperationSnapshotEntity>()
        fun add(k: String, c: OperationCategory, t: String, tgt: String, p: String, cur: String, a: String, u: String) { if (k !in existing) list.add(snap(k, c, "$t (同步接管)", tgt, p, cur, a, u).copy(executionMode = mode, createdAtMillis = now, updatedAtMillis = now)) }
        systemSettings.filter { it.isDifferentFromDefault && !it.isModifiedByUser }.forEach { val d = it.definition; add("setting:${d.namespace.cliName}:${d.key}", OperationCategory.SYSTEM_SETTING, d.titleZh, "${d.namespace.cliName}.${d.key}", d.defaultFallbackValue, it.currentValue, settingApplyCmd(d, it.currentValue), settingRestoreCmd(d)) }
        smartManagerFeatures.filter { it.isModifiedOutsideDb }.forEach { f -> val d = f.definition; if (d.controlType == SmartManagerControlType.PACKAGE_COMPONENT) add("sm:${d.id}", OperationCategory.SMART_MANAGER, "智能管理器 · ${d.titleZh}", f.resolvedTarget, "enabled", "disabled-user", pkgOff(f.resolvedTarget), "pm enable ${f.resolvedTarget}") else { val ns = d.settingNamespace ?: SettingNamespace.GLOBAL; val dv = if (d.defaultEnabled) d.enabledValue else d.disabledValue; val cv = if (f.isCurrentlyEnabled) d.enabledValue else d.disabledValue; add("sm:${d.id}", OperationCategory.SMART_MANAGER, "智能管理器 · ${d.titleZh}", d.targetKeyOrPackage, dv, cv, putCmd(ns, d.targetKeyOrPackage, cv), putCmd(ns, d.targetKeyOrPackage, dv)) } }
        bloatwareItems.filter { it.isInstalled && !it.isEnabled && it.appliedSnapshotId == null }.forEach { add("pkg:${it.packageName}", OperationCategory.BLOATWARE_AD, "停用组件 · ${it.installedAppLabel ?: it.titleZh}", it.packageName, "enabled", "disabled-user", pkgOff(it.packageName), "pm enable ${it.packageName}") }
        telemetryItems.filter { it.isInstalled && !it.isEnabled && it.appliedSnapshotId == null }.forEach { add("pkg:${it.packageName}", OperationCategory.CARRIER_TELEMETRY, "停用组件 · ${it.titleZh}", it.packageName, "enabled", "disabled-user", pkgOff(it.packageName), "pm enable ${it.packageName}") }
        shakeAdApps.filter { it.isDisabledByTuner && it.appliedSnapshotId == null }.forEach { add("shake:${it.packageName}", OperationCategory.SHAKE_AD, "禁用摇一摇 · ${it.appName}", it.packageName, "sensors=default", "sensors=ignore", shakeCmds(it.packageName, it.matchedAdComponents, true).joinToString("; "), shakeCmds(it.packageName, it.matchedAdComponents, false).joinToString("; ")) }
        managedApps.forEach { a ->
            if (a.isBackgroundRestrictedByTuner && a.appliedSnapshotId == null) add("bg:${a.packageName}", OperationCategory.BACKGROUND_ACTIVITY, "限制后台 · ${a.appName}", a.packageName, "default (active)", "ignore (restricted)", bgCmd(a.packageName, true), bgCmd(a.packageName, false))
            if (a.isClipboardRestrictedByTuner && a.clipboardSnapshotId == null) add("clip:${a.packageName}", OperationCategory.CLIPBOARD_PERM, "禁读剪贴板 · ${a.appName}", a.packageName, "default", "ignore", "cmd appops set ${a.packageName} READ_CLIPBOARD ignore", "cmd appops set ${a.packageName} READ_CLIPBOARD default")
            if (a.networkMode != AppNetworkMode.ALLOW && a.networkSnapshotId == null) { val blk = a.networkMode == AppNetworkMode.BLOCK_ALL; add("net:${a.packageName}", OperationCategory.NETWORK_PERM, if (blk) "完全断网 · ${a.appName}" else "限制后台联网 · ${a.appName}", "${a.packageName} (UID ${a.uid})", "allow", if (blk) "block-all" else "restrict-background", netApply(a.packageName, a.uid, blk), netAllow(a.packageName, a.uid)) }
        }
        if (list.isNotEmpty()) dao.insertAll(list); OperationActionOutcome(true, if (list.isNotEmpty()) "已同步接管 ${list.size} 项外部调校至还原账本" else "当前已识别改动均已在账本中", mode)
    }
    suspend fun buildUndoScriptText() = withContext(Dispatchers.IO) {
        val list = dao.getAllAppliedOnce(); if (list.isEmpty()) return@withContext "# 当前没有需要还原的生效更改\n"
        buildString { appendLine("#!/system/bin/sh\n# 三星净化 - One UI 一键可逆还原脚本 (${list.size} 项)\n"); list.forEach { appendLine("# [${it.category.labelZh}] ${it.title} (${it.targetIdentifier})\n${it.undoCommand}\n") } }
    }
}
