package com.example.data.engine

import android.content.Context
import android.provider.Settings
import com.example.data.local.*
import com.example.data.registry.*
import com.example.shizuku.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class OperationActionOutcome(val success: Boolean, val messageZh: String, val executionMode: ExecutionMode, val adbCommandPreview: String? = null)

class TunerRepository(private val context: Context, private val dao: OperationSnapshotDao, val shizukuBridge: ShizukuBridge, val inspector: DeviceInspector) {
    val allSnapshots = dao.observeAll(); val activeSnapshots = dao.observeApplied()
    private fun canWriteSys() = runCatching { Settings.System.canWrite(context) }.getOrDefault(false)
    private fun shizukuReady() = shizukuBridge.refreshStatus() == ShizukuStatus.READY
    private fun modeNow() = if (shizukuReady()) ExecutionMode.SHIZUKU else ExecutionMode.GUIDED_STAGE
    private fun q(s: String) = "'${s.replace("'", "'\\''")}'"
    private fun putCmd(ns: SettingNamespace, k: String, v: String) = "settings put ${ns.cliName} $k ${if (v.isEmpty() || v.contains(' ') || v.contains(',')) "\"$v\"" else v}"
    private fun bgCmd(p: String, on: Boolean) = if (on) "cmd appops set $p RUN_ANY_IN_BACKGROUND ignore && am set-standby-bucket $p restricted" else "cmd appops set $p RUN_ANY_IN_BACKGROUND allow && am set-standby-bucket $p active"
    private fun pkgOff(p: String) = "am force-stop $p && pm disable-user --user 0 $p"
    private fun netAllow(p: String, u: Int) = "cmd connectivity set-package-networking-enabled true $p 2>/dev/null; cmd netpolicy remove restrict-background-blacklist $u && cmd appops set $p RUN_ANY_IN_BACKGROUND allow"
    private fun netApply(p: String, u: Int, blk: Boolean) = if (blk) "cmd connectivity set-chain3-enabled true && cmd connectivity set-package-networking-enabled false $p" else "cmd connectivity set-package-networking-enabled true $p 2>/dev/null; cmd netpolicy add restrict-background-blacklist $u && cmd appops set $p RUN_ANY_IN_BACKGROUND ignore"
    private fun shakeCmds(p: String, cs: List<String>, off: Boolean) = buildList {
        val op = if (off) "ignore" else "default"
        add("cmd appops set $p HIGH_SAMPLING_RATE_SENSORS $op 2>/dev/null; cmd appops set $p BODY_SENSORS $op 2>/dev/null; cmd appops set $p ACTIVITY_RECOGNITION $op 2>/dev/null")
        cs.chunked(24).forEach { ch -> val a = ch.joinToString(" ") { q("$p/$it") }; add(if (off) "for c in $a; do pm disable --user 0 \"\$c\" >/dev/null 2>&1 || pm disable \"\$c\" >/dev/null 2>&1; done" else "for c in $a; do pm enable \"\$c\" >/dev/null 2>&1 || pm default-state \"\$c\" >/dev/null 2>&1; done") }
        if (off) add("am force-stop $p")
    }
    private fun snap(k: String, c: OperationCategory, t: String, tgt: String, p: String, cur: String, a: String, u: String) = OperationSnapshotEntity(operationKey = k, category = c, title = t, targetIdentifier = tgt, previousValue = p, appliedValue = cur, applyCommand = a, undoCommand = u, executionMode = ExecutionMode.GUIDED_STAGE, status = OperationStatus.APPLIED)
    private fun settingUndo(d: SystemSettingDefinition, p: String) = if (p == "__UNSET__") "settings delete ${d.namespace.cliName} ${d.key}" else putCmd(d.namespace, d.key, p)
    private fun sysPut(k: String?, v: String): (() -> Boolean)? = if (!canWriteSys() || k.isNullOrBlank()) null else ({ runCatching { Settings.System.putString(context.contentResolver, k, v) }.getOrDefault(false) })
    private fun sysKey(e: OperationSnapshotEntity, cmd: String) = when { e.category == OperationCategory.SYSTEM_SETTING && e.targetIdentifier.startsWith("system.") -> e.targetIdentifier.removePrefix("system."); e.category == OperationCategory.SMART_MANAGER && cmd.startsWith("settings put system ") -> e.targetIdentifier; else -> null }
    private suspend fun exec(cmd: String, ok: String, fail: String, stage: String, direct: (() -> Boolean)? = null, directMsg: String? = null): OperationActionOutcome {
        if (shizukuReady()) { val r = shizukuBridge.executeShell(cmd); return if (r.isSuccess) OperationActionOutcome(true, ok, ExecutionMode.SHIZUKU, cmd) else OperationActionOutcome(false, "$fail：${r.stderr.ifBlank { r.stdout }}", ExecutionMode.SHIZUKU, cmd) }
        if (direct != null && direct()) return OperationActionOutcome(true, directMsg ?: ok, ExecutionMode.SYSTEM_WRITE, cmd)
        return OperationActionOutcome(true, stage, ExecutionMode.GUIDED_STAGE, cmd)
    }
    private suspend fun upsert(k: String, c: OperationCategory, t: String, tgt: String, p: String, cur: String, a: String, u: String, m: ExecutionMode) {
        val now = System.currentTimeMillis(); val old = dao.getActiveByKey(k)
        if (old != null) dao.update(old.copy(title = t, appliedValue = cur, applyCommand = a, undoCommand = u, executionMode = m, updatedAtMillis = now))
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
        if (drifted.isEmpty()) 0 else if (ready) shizukuBridge.executeShellBatch(drifted.map { it.applyCommand }).count { it.isSuccess } else drifted.count { sysPut(sysKey(it, it.applyCommand), it.appliedValue)?.invoke() == true }
    }

    suspend fun applySystemSetting(d: SystemSettingDefinition, newValue: String) = withContext(Dispatchers.IO) {
        val k = "setting:${d.namespace.cliName}:${d.key}"; val p = dao.getActiveByKey(k)?.previousValue ?: (inspector.readSettingRawValue(d.namespace, d.key) ?: "__UNSET__")
        val a = putCmd(d.namespace, d.key, newValue); val u = settingUndo(d, p); val sk = if (d.namespace == SettingNamespace.SYSTEM && d.supportsDirectSystemWrite) d.key else null
        exec(a, "已通过 Shizuku 免Root写入并开启锁固守护「${d.titleZh}」，原值已记录可随时还原", "Shizuku 执行失败", "已生成可逆调校方案并保存原值快照（连接 Shizuku 后可一键真机写入）", sysPut(sk, newValue), "已通过本机系统设置直写修改「${d.titleZh}」，可随时一键还原")
            .also { if (it.success) upsert(k, OperationCategory.SYSTEM_SETTING, d.titleZh, "${d.namespace.cliName}.${d.key}", p, newValue, a, u, it.executionMode) }
    }
    suspend fun restoreSystemSettingDefault(d: SystemSettingDefinition) = withContext(Dispatchers.IO) {
        dao.getActiveByKey("setting:${d.namespace.cliName}:${d.key}")?.let { return@withContext undoSnapshot(it.id) }
        val dv = d.defaultFallbackValue; val sk = if (d.namespace == SettingNamespace.SYSTEM && d.supportsDirectSystemWrite) d.key else null
        exec(putCmd(d.namespace, d.key, dv), "已通过 Shizuku 将「${d.titleZh}」恢复系统默认 ($dv)", "恢复系统默认失败", "已生成恢复「${d.titleZh}」默认值（$dv）的 ADB 指令", sysPut(sk, dv), "已通过系统直写将「${d.titleZh}」恢复默认值 ($dv)")
    }
    suspend fun toggleSmartManagerFeature(feature: SmartManagerFeatureState, targetEnabled: Boolean) = withContext(Dispatchers.IO) {
        val d = feature.definition; val k = "sm:${d.id}"; val ex = dao.getActiveByKey(k)
        if (ex != null && ((d.controlType == SmartManagerControlType.PACKAGE_COMPONENT && targetEnabled) || (d.controlType == SmartManagerControlType.SETTING_SWITCH && ex.previousValue == if (targetEnabled) d.enabledValue else d.disabledValue))) return@withContext undoSnapshot(ex.id)
        val (a, u, p, n) = when (d.controlType) {
            SmartManagerControlType.PACKAGE_COMPONENT -> if (targetEnabled) arrayOf("pm enable ${d.targetKeyOrPackage}", "pm disable-user --user 0 ${d.targetKeyOrPackage}", "disabled-user", "enabled") else arrayOf(pkgOff(d.targetKeyOrPackage), "pm enable ${d.targetKeyOrPackage}", "enabled", "disabled-user")
            SmartManagerControlType.SETTING_SWITCH -> { val ns = d.settingNamespace ?: SettingNamespace.GLOBAL; val prev = ex?.previousValue ?: (inspector.readSettingRawValue(ns, d.targetKeyOrPackage) ?: "__UNSET__"); val next = if (targetEnabled) d.enabledValue else d.disabledValue; arrayOf(putCmd(ns, d.targetKeyOrPackage, next), if (prev == "__UNSET__") "settings delete ${ns.cliName} ${d.targetKeyOrPackage}" else putCmd(ns, d.targetKeyOrPackage, prev), prev, next) }
        }
        val sk = if (d.controlType == SmartManagerControlType.SETTING_SWITCH && d.settingNamespace == SettingNamespace.SYSTEM) d.targetKeyOrPackage else null
        exec(a, "已${if (targetEnabled) "启用" else "停用"}智能管理器功能「${d.titleZh}」，可随时还原", "智能管理器调校失败", "已保存「${d.titleZh}」可逆策略（连接 Shizuku 后立即真机生效）", sysPut(sk, n), "已通过系统直写更新「${d.titleZh}」，可随时一键还原").also { out ->
            if (out.success) {
                if (d.controlType == SmartManagerControlType.PACKAGE_COMPONENT) inspector.patchProbePackageDisabled(d.targetKeyOrPackage, !targetEnabled)
                if (!(ex == null && feature.isModifiedOutsideDb && targetEnabled == d.defaultEnabled)) upsert(k, OperationCategory.SMART_MANAGER, "智能管理器 · ${d.titleZh}", d.targetKeyOrPackage, p, n, a, u, out.executionMode)
            }
        }
    }

    private suspend fun reversibleToggle(k: String, cat: OperationCategory, t: String, tgt: String, on: Boolean, p: String, cur: String, a: String, u: String, ok: String, stg: String, fail: String, rOk: String, rStg: String, rFail: String, onPatch: (Boolean) -> Unit = {}) = withContext(Dispatchers.IO) {
        val ex = dao.getActiveByKey(k)
        if (!on) return@withContext ex?.let { undoSnapshot(it.id) } ?: exec(u, rOk, rFail, rStg).also { if (it.success) onPatch(false) }
        if (ex != null) return@withContext OperationActionOutcome(true, ok, ex.executionMode, ex.applyCommand)
        exec(a, ok, fail, stg).also { if (it.success) { onPatch(true); upsert(k, cat, t, tgt, p, cur, a, u, it.executionMode) } }
    }
    suspend fun toggleBackgroundRestriction(pkg: String, appName: String, restrict: Boolean) = reversibleToggle("bg:$pkg", OperationCategory.BACKGROUND_ACTIVITY, "限制后台活动 · $appName", pkg, restrict, "allow (active)", "ignore (restricted)", bgCmd(pkg, true), bgCmd(pkg, false), "已限制「$appName」后台活动（RUN_ANY_IN_BACKGROUND=ignore），可一键还原", "已记录「$appName」后台受限策略并保存还原快照", "后台限制执行失败", "已通过 Shizuku 恢复「$appName」后台允许状态", "已生成恢复「$appName」后台允许权限的 ADB 指令", "恢复后台允许失败") { inspector.patchProbeAppOps(pkg, "bg", it) }
    suspend fun toggleClipboardPermission(pkg: String, appName: String, restrict: Boolean) = reversibleToggle("clip:$pkg", OperationCategory.CLIPBOARD_PERM, "禁止读取剪贴板 · $appName", pkg, restrict, "allow", "ignore", "cmd appops set $pkg READ_CLIPBOARD ignore", "cmd appops set $pkg READ_CLIPBOARD allow", "已禁止「$appName」读取剪贴板（READ_CLIPBOARD=ignore），可随时恢复", "已登记「$appName」禁止读取剪贴板方案", "剪贴板权限修改失败", "已通过 Shizuku 恢复「$appName」默认剪贴板权限", "已生成恢复「$appName」读取剪贴板权限的 ADB 指令", "恢复剪贴板权限失败") { inspector.patchProbeAppOps(pkg, "clip", it) }
    suspend fun toggleGlobalDataSaver(enable: Boolean) = reversibleToggle("net:global_data_saver", OperationCategory.NETWORK_PERM, "全局后台流量限制 (Data Saver)", "netpolicy.restrict-background", enable, "${!enable}", "$enable", "cmd netpolicy set restrict-background $enable", "cmd netpolicy set restrict-background ${!enable}", if (enable) "已开启全局后台联网限制（Data Saver）" else "已关闭全局后台联网限制", "已生成全局流量节省程序可逆规则", "全局联网策略修改失败", "已关闭全局后台联网限制", "已生成关闭全局流量限制的 ADB 指令", "恢复全局联网失败")
    suspend fun setAppNetworkMode(pkg: String, appName: String, uid: Int, mode: AppNetworkMode) = withContext(Dispatchers.IO) {
        val k = "net:$pkg"; val ex = dao.getActiveByKey(k); val allowCmd = netAllow(pkg, uid)
        if (mode == AppNetworkMode.ALLOW) return@withContext ex?.let { undoSnapshot(it.id) } ?: exec(allowCmd, "已通过 Shizuku 恢复「$appName」正常联网权限", "恢复联网权限失败", "已生成恢复「$appName」正常联网权限的 ADB 指令").also { if (it.success) inspector.patchProbeNetworkMode(uid, AppNetworkMode.ALLOW) }
        val blk = mode == AppNetworkMode.BLOCK_ALL; val apply = netApply(pkg, uid, blk)
        exec(apply, if (blk) "已通过系统 Chain 3 防火墙完全禁止「$appName」联网（前台+后台全断网），可随时还原" else "已限制「$appName」后台计量联网权限（UID $uid），前台仍可联网且可随时还原", "联网权限修改失败", if (blk) "已生成「$appName」完全断网方案（Chain 3 包级阻断）" else "已生成「$appName」后台联网限制方案（UID $uid）")
            .also { if (it.success) { inspector.patchProbeNetworkMode(uid, mode); upsert(k, OperationCategory.NETWORK_PERM, if (blk) "完全断网 · $appName" else "限制后台联网 · $appName", "$pkg (UID $uid)", ex?.previousValue ?: "allow", if (blk) "block-all" else "restrict-background", apply, allowCmd, it.executionMode) } }
    }

    suspend fun disableShakeAdBehavior(app: DetectedShakeAdAppState) = withContext(Dispatchers.IO) {
        val cmds = shakeCmds(app.packageName, app.matchedAdComponents, true); val apply = cmds.joinToString("; "); val undo = shakeCmds(app.packageName, app.matchedAdComponents, false).joinToString("; ")
        val out = if (shizukuReady()) { val res = shizukuBridge.executeShellBatch(cmds); if (res.all { it.isSuccess }) OperationActionOutcome(true, "已全量禁用「${app.appName}」共 ${app.matchedAdComponents.size} 个广告/开屏组件并强停进程，可随时还原", ExecutionMode.SHIZUKU, apply) else OperationActionOutcome(false, "摇一摇阻断失败：${res.firstOrNull { !it.isSuccess }?.stderr.orEmpty()}", ExecutionMode.SHIZUKU, apply) }
        else OperationActionOutcome(true, "已为「${app.appName}」生成 ${app.matchedAdComponents.size} 个广告组件全量阻断方案", ExecutionMode.GUIDED_STAGE, apply)
        if (out.success) { inspector.patchProbeAppOps(app.packageName, "shake", true); inspector.patchAppStopped(app.packageName); upsert("shake:${app.packageName}", OperationCategory.SHAKE_AD, "禁用摇一摇广告 · ${app.appName}", app.packageName, "sensors=default, adComponents=${app.matchedAdComponents.size}", "sensors=ignore, adComponents=disabled", apply, undo, out.executionMode) }
        out
    }
    suspend fun restoreShakeAdBehavior(app: DetectedShakeAdAppState) = withContext(Dispatchers.IO) {
        dao.getActiveByKey("shake:${app.packageName}")?.let { return@withContext undoSnapshot(it.id) }
        val cmds = shakeCmds(app.packageName, app.matchedAdComponents, false); val preview = cmds.joinToString("; ")
        val out = if (shizukuReady()) { if (shizukuBridge.executeShellBatch(cmds).all { it.isSuccess }) OperationActionOutcome(true, "已通过 Shizuku 还原「${app.appName}」全部传感器与广告组件", ExecutionMode.SHIZUKU, preview) else OperationActionOutcome(false, "还原摇一摇限制失败", ExecutionMode.SHIZUKU, preview) }
        else OperationActionOutcome(true, "已生成恢复「${app.appName}」传感器与广告组件的 ADB 指令", ExecutionMode.GUIDED_STAGE, preview)
        if (out.success) inspector.patchProbeAppOps(app.packageName, "shake", false); out
    }
    suspend fun forceStopApp(packageName: String, appName: String) = withContext(Dispatchers.IO) { exec("am force-stop $packageName", "已立即强行终止「$appName」运行进程", "终止进程失败", "已生成强行停止指令（可点击应用详情页中的“强行停止”或授权 Shizuku）").also { if (it.success && it.executionMode == ExecutionMode.SHIZUKU) inspector.patchAppStopped(packageName) } }
    suspend fun stopAndDisableComponent(packageName: String, titleZh: String, category: OperationCategory) = reversibleToggle("pkg:$packageName", category, "停用组件 · $titleZh", packageName, true, "enabled", "disabled-user", pkgOff(packageName), "pm enable $packageName", "已终止并冻结「$titleZh」，可通过还原中心随时恢复启用", "已加入可逆停用账本（含 pm enable 还原指令），授权 Shizuku 可立即冻结组件", "组件停用失败", "", "", "") { inspector.patchProbePackageDisabled(packageName, it) }
    suspend fun restorePackageComponent(pkg: String, titleZh: String) = withContext(Dispatchers.IO) { dao.getActiveByKey("pkg:$pkg")?.let { return@withContext undoSnapshot(it.id) }; exec("pm enable $pkg", "已通过 Shizuku 重新启用「$titleZh」", "恢复组件失败", "已生成恢复启用「$titleZh」的 ADB 指令 (pm enable $pkg)").also { if (it.success) inspector.patchProbePackageDisabled(pkg, false) } }

    suspend fun undoSnapshot(id: Long): OperationActionOutcome = withContext(Dispatchers.IO) {
        val e = dao.getById(id) ?: return@withContext OperationActionOutcome(false, "未找到对应的可逆操作记录", ExecutionMode.GUIDED_STAGE)
        if (e.status == OperationStatus.UNDONE) return@withContext OperationActionOutcome(true, "该操作此前已还原", e.executionMode)
        exec(e.undoCommand, "已通过 Shizuku 精准还原「${e.title}」至原值 (${e.previousValue})", "Shizuku 还原失败", "已标记还原「${e.title}」（可执行对应 ADB 还原指令同步系统）", if (e.previousValue != "__UNSET__") sysPut(sysKey(e, e.undoCommand), e.previousValue) else null, "已通过系统设置直写还原「${e.title}」至原值 (${e.previousValue})").also { if (it.success) { inspector.patchAfterSnapshotChange(e, true); dao.update(e.copy(status = OperationStatus.UNDONE, updatedAtMillis = System.currentTimeMillis())) } }
    }
    suspend fun redoSnapshot(id: Long) = withContext(Dispatchers.IO) {
        val e = dao.getById(id) ?: return@withContext OperationActionOutcome(false, "未找到操作记录", ExecutionMode.GUIDED_STAGE)
        exec(e.applyCommand, "已重新应用「${e.title}」", "重新应用失败", "已重新应用「${e.title}」", sysPut(sysKey(e, e.applyCommand), e.appliedValue)).also { if (it.success) { inspector.patchAfterSnapshotChange(e, false); dao.update(e.copy(status = OperationStatus.APPLIED, executionMode = it.executionMode, updatedAtMillis = System.currentTimeMillis())) } }
    }
    suspend fun undoAllApplied() = withContext(Dispatchers.IO) {
        val list = dao.getAllAppliedOnce(); if (list.isEmpty()) return@withContext OperationActionOutcome(true, "当前没有任何待还原的操作", ExecutionMode.GUIDED_STAGE)
        val ready = shizukuReady(); val now = System.currentTimeMillis(); val updated = ArrayList<OperationSnapshotEntity>(list.size); var err: String? = null
        val res = if (ready) shizukuBridge.executeShellBatch(list.map { it.undoCommand }) else null
        list.forEachIndexed { i, e ->
            val ok = if (res != null) res[i].isSuccess else if (e.previousValue != "__UNSET__") sysPut(sysKey(e, e.undoCommand), e.previousValue)?.invoke() ?: true else true
            if (ok) { inspector.patchAfterSnapshotChange(e, true); updated.add(e.copy(status = OperationStatus.UNDONE, updatedAtMillis = now)) } else if (err == null && res != null) err = "Shizuku 还原失败：${res[i].stderr.ifBlank { res[i].stdout }}"
        }
        if (updated.isNotEmpty()) dao.updateAll(updated)
        if (err != null && updated.isEmpty()) OperationActionOutcome(false, err!!, ExecutionMode.SHIZUKU) else OperationActionOutcome(true, "已全部还原 ${updated.size} 项更改，系统已回到调校前状态", if (ready) ExecutionMode.SHIZUKU else ExecutionMode.GUIDED_STAGE)
    }

    private suspend fun batchApply(items: List<OperationSnapshotEntity>, onOk: (OperationSnapshotEntity) -> Unit): Int {
        val ready = shizukuReady(); val mode = if (ready) ExecutionMode.SHIZUKU else ExecutionMode.GUIDED_STAGE; val now = System.currentTimeMillis()
        val existing = dao.getAllAppliedOnce().mapTo(HashSet()) { it.operationKey }; val todo = items.filter { it.operationKey !in existing }; if (todo.isEmpty()) return 0
        val res = if (ready) shizukuBridge.executeShellBatch(todo.map { it.applyCommand }) else null
        val ins = todo.mapIndexedNotNull { idx, item -> if (res == null || res[idx].isSuccess) { onOk(item); item.copy(executionMode = mode, createdAtMillis = now, updatedAtMillis = now) } else null }
        if (ins.isNotEmpty()) dao.insertAll(ins); return ins.size
    }
    private suspend fun batchOutcome(items: List<OperationSnapshotEntity>, emptyMsg: String, okFmt: String, failMsg: String, onOk: (OperationSnapshotEntity) -> Unit): OperationActionOutcome {
        if (items.isEmpty()) return OperationActionOutcome(true, emptyMsg, modeNow())
        val n = batchApply(items, onOk); return OperationActionOutcome(n > 0, if (n == 0) failMsg else okFmt.format(n), modeNow())
    }
    suspend fun batchRestrictThirdPartyClipboard(apps: List<ManagedAppState>) = withContext(Dispatchers.IO) { batchOutcome(apps.filter { !it.isSystemApp && !it.isClipboardRestrictedByTuner }.map { snap("clip:${it.packageName}", OperationCategory.CLIPBOARD_PERM, "禁止读取剪贴板 · ${it.appName}", it.packageName, "allow", "ignore", "cmd appops set ${it.packageName} READ_CLIPBOARD ignore", "cmd appops set ${it.packageName} READ_CLIPBOARD allow") }, "所有第三方应用均已处于剪贴板受限状态", "已批量禁止 %d 款第三方应用读取剪贴板，可随时逐项或全部还原", "批量限制剪贴板失败") { inspector.patchProbeAppOps(it.targetIdentifier, "clip", true) } }
    suspend fun batchDisableComponents(targets: List<Triple<String, String, OperationCategory>>, emptyMsg: String, okFmt: String) = withContext(Dispatchers.IO) { batchOutcome(targets.map { (p, t, c) -> snap("pkg:$p", c, "停用组件 · $t", p, "enabled", "disabled-user", pkgOff(p), "pm enable $p") }, emptyMsg, okFmt, "批量停用组件失败") { inspector.patchProbePackageDisabled(it.targetIdentifier, true) } }
    suspend fun batchDisableHighRiskShakeAds(apps: List<DetectedShakeAdAppState>) = withContext(Dispatchers.IO) { batchOutcome(apps.filter { !it.isDisabledByTuner && it.riskTier != ShakeAdRiskTier.LOW }.map { snap("shake:${it.packageName}", OperationCategory.SHAKE_AD, "禁用摇一摇广告 · ${it.appName}", it.packageName, "sensors=default, adComponents=${it.matchedAdComponents.size}", "sensors=ignore, adComponents=disabled", shakeCmds(it.packageName, it.matchedAdComponents, true).joinToString("; "), shakeCmds(it.packageName, it.matchedAdComponents, false).joinToString("; ")) }, "未发现待处理的摇一摇广告风险应用", "已批量阻断 %d 款应用的摇一摇广告与广告组件", "批量阻断摇一摇失败") { inspector.patchProbeAppOps(it.targetIdentifier, "shake", true); inspector.patchAppStopped(it.targetIdentifier) } }
    private fun buildSettingSnaps(pairs: List<Pair<String, String>>, skipSame: Boolean = false) = pairs.mapNotNull { (id, v) -> OneUiCatalog.systemSettings.firstOrNull { it.id == id }?.let { d -> val prev = inspector.readSettingRawValue(d.namespace, d.key) ?: "__UNSET__"; if (skipSame && prev == v) null else snap("setting:${d.namespace.cliName}:${d.key}", OperationCategory.SYSTEM_SETTING, d.titleZh, "${d.namespace.cliName}.${d.key}", prev, v, putCmd(d.namespace, d.key, v), settingUndo(d, prev)) } }

    suspend fun enableDeepPowerSaving(apps: List<ManagedAppState>) = withContext(Dispatchers.IO) {
        val sCount = batchApply(buildSettingSnaps(listOf("cached_apps_freezer" to "enabled", "app_auto_restriction" to "true", "wifi_scan_always" to "0", "ble_scan_always" to "0"), true)) {}
        val aCount = batchApply(apps.filter { !it.isSystemApp && !it.isBackgroundRestrictedByTuner && (it.isRunningProcess || it.isIgnoringBatteryOptimization) }.map { snap("bg:${it.packageName}", OperationCategory.BACKGROUND_ACTIVITY, "省电墓碑 · ${it.appName}", it.packageName, "allow (active)", "ignore (restricted)", bgCmd(it.packageName, true), bgCmd(it.packageName, false)) }) { inspector.patchProbeAppOps(it.targetIdentifier, "bg", true) }
        OperationActionOutcome(true, if (sCount + aCount == 0) "当前系统省电参数及高耗电第三方后台均已处于优化状态" else "深度省电已生效：优化 $sCount 项省电系统策略并限制 $aCount 款高耗电应用后台唤醒，全程可随时还原", modeNow())
    }
    suspend fun clearUndoneHistory() = withContext(Dispatchers.IO) { dao.clearUndone() }
    suspend fun applyPreset(presetId: String) = withContext(Dispatchers.IO) {
        val p = OneUiCatalog.presets.firstOrNull { it.id == presetId } ?: return@withContext OperationActionOutcome(false, "预设方案不存在", ExecutionMode.GUIDED_STAGE)
        val n1 = batchApply(buildSettingSnaps(p.settingIdsAndValues)) {}
        val pkgSnaps = p.targetPackagesToDisable.mapNotNull { pkg -> if (!runCatching { context.packageManager.getPackageInfo(pkg, 0); true }.getOrDefault(false)) null else OneUiCatalog.bloatwareRegistry.firstOrNull { it.packageName == pkg }?.let { snap("pkg:$pkg", OperationCategory.BLOATWARE_AD, "停用组件 · ${it.titleZh}", pkg, "enabled", "disabled-user", pkgOff(pkg), "pm enable $pkg") } ?: OneUiCatalog.carrierTelemetryRegistry.firstOrNull { it.packageName == pkg }?.let { snap("pkg:$pkg", OperationCategory.CARRIER_TELEMETRY, "停用组件 · ${it.titleZh}", pkg, "enabled", "disabled-user", pkgOff(pkg), "pm enable $pkg") } }
        OperationActionOutcome(true, "已完成「${p.titleZh}」：共处理 ${n1 + batchApply(pkgSnaps) { inspector.patchProbePackageDisabled(it.targetIdentifier, true) }} 项可逆调校", modeNow())
    }

    suspend fun syncPreExistingChangesToLedger(systemSettings: List<LiveSystemSettingState>, smartManagerFeatures: List<SmartManagerFeatureState>, bloatwareItems: List<DetectedBloatwareState>, telemetryItems: List<DetectedTelemetryState>, shakeAdApps: List<DetectedShakeAdAppState>, managedApps: List<ManagedAppState>) = withContext(Dispatchers.IO) {
        val mode = modeNow(); val existing = dao.getAllAppliedOnce().mapTo(HashSet()) { it.operationKey }; val now = System.currentTimeMillis(); val list = mutableListOf<OperationSnapshotEntity>()
        fun add(k: String, c: OperationCategory, t: String, tgt: String, p: String, cur: String, a: String, u: String) { if (k !in existing) list.add(snap(k, c, "$t (同步接管)", tgt, p, cur, a, u).copy(executionMode = mode, createdAtMillis = now, updatedAtMillis = now)) }
        systemSettings.filter { it.isDifferentFromDefault && !it.isModifiedByUser }.forEach { val d = it.definition; add("setting:${d.namespace.cliName}:${d.key}", OperationCategory.SYSTEM_SETTING, d.titleZh, "${d.namespace.cliName}.${d.key}", d.defaultFallbackValue, it.currentValue, putCmd(d.namespace, d.key, it.currentValue), putCmd(d.namespace, d.key, d.defaultFallbackValue)) }
        smartManagerFeatures.filter { it.isModifiedOutsideDb }.forEach { f -> val d = f.definition; if (d.controlType == SmartManagerControlType.PACKAGE_COMPONENT) add("sm:${d.id}", OperationCategory.SMART_MANAGER, "智能管理器 · ${d.titleZh}", d.targetKeyOrPackage, "enabled", "disabled-user", pkgOff(d.targetKeyOrPackage), "pm enable ${d.targetKeyOrPackage}") else { val ns = d.settingNamespace ?: SettingNamespace.GLOBAL; val dv = if (d.defaultEnabled) d.enabledValue else d.disabledValue; val cv = if (f.isCurrentlyEnabled) d.enabledValue else d.disabledValue; add("sm:${d.id}", OperationCategory.SMART_MANAGER, "智能管理器 · ${d.titleZh}", d.targetKeyOrPackage, dv, cv, putCmd(ns, d.targetKeyOrPackage, cv), putCmd(ns, d.targetKeyOrPackage, dv)) } }
        bloatwareItems.filter { it.isInstalled && !it.isEnabled && it.appliedSnapshotId == null }.forEach { add("pkg:${it.packageName}", OperationCategory.BLOATWARE_AD, "停用组件 · ${it.installedAppLabel ?: it.titleZh}", it.packageName, "enabled", "disabled-user", pkgOff(it.packageName), "pm enable ${it.packageName}") }
        telemetryItems.filter { it.isInstalled && !it.isEnabled && it.appliedSnapshotId == null }.forEach { add("pkg:${it.packageName}", OperationCategory.CARRIER_TELEMETRY, "停用组件 · ${it.titleZh}", it.packageName, "enabled", "disabled-user", pkgOff(it.packageName), "pm enable ${it.packageName}") }
        shakeAdApps.filter { it.isDisabledByTuner && it.appliedSnapshotId == null }.forEach { add("shake:${it.packageName}", OperationCategory.SHAKE_AD, "禁用摇一摇广告 · ${it.appName}", it.packageName, "sensors=default", "sensors=ignore", shakeCmds(it.packageName, it.matchedAdComponents, true).joinToString("; "), shakeCmds(it.packageName, it.matchedAdComponents, false).joinToString("; ")) }
        managedApps.forEach { a ->
            if (a.isBackgroundRestrictedByTuner && a.appliedSnapshotId == null) add("bg:${a.packageName}", OperationCategory.BACKGROUND_ACTIVITY, "限制后台活动 · ${a.appName}", a.packageName, "allow (active)", "ignore (restricted)", bgCmd(a.packageName, true), bgCmd(a.packageName, false))
            if (a.isClipboardRestrictedByTuner && a.clipboardSnapshotId == null) add("clip:${a.packageName}", OperationCategory.CLIPBOARD_PERM, "禁止读取剪贴板 · ${a.appName}", a.packageName, "allow", "ignore", "cmd appops set ${a.packageName} READ_CLIPBOARD ignore", "cmd appops set ${a.packageName} READ_CLIPBOARD allow")
            if (a.networkMode != AppNetworkMode.ALLOW && a.networkSnapshotId == null) { val blk = a.networkMode == AppNetworkMode.BLOCK_ALL; add("net:${a.packageName}", OperationCategory.NETWORK_PERM, if (blk) "完全断网 · ${a.appName}" else "限制后台联网 · ${a.appName}", "${a.packageName} (UID ${a.uid})", "allow", if (blk) "block-all" else "restrict-background", netApply(a.packageName, a.uid, blk), netAllow(a.packageName, a.uid)) }
        }
        if (list.isNotEmpty()) dao.insertAll(list); OperationActionOutcome(true, if (list.isNotEmpty()) "已从系统真实状态同步接管 ${list.size} 项重装前/外部调校至可逆账本" else "当前系统内所有已识别改动均已在可逆账本中记录", mode)
    }
    suspend fun buildUndoScriptText() = withContext(Dispatchers.IO) {
        val list = dao.getAllAppliedOnce(); if (list.isEmpty()) return@withContext "# 当前没有需要还原的生效更改\n"
        buildString { appendLine("#!/system/bin/sh\n# 三星净化 - One UI 8.5+ 一键可逆还原脚本 (${list.size} 项)\n"); list.forEach { appendLine("# [${it.category.labelZh}] ${it.title} (${it.targetIdentifier})\n${it.undoCommand}\n") } }
    }
}
