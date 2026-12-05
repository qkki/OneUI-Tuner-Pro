package com.example.data.engine

import android.content.Context
import android.provider.Settings
import com.example.data.local.*
import com.example.data.registry.*
import com.example.shizuku.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

data class OperationActionOutcome(val success: Boolean, val messageZh: String, val executionMode: ExecutionMode, val adbCommandPreview: String? = null)

class TunerRepository(private val context: Context, private val dao: OperationSnapshotDao, val shizukuBridge: ShizukuBridge, val inspector: DeviceInspector) {
    val allSnapshots: Flow<List<OperationSnapshotEntity>> = dao.observeAll()
    val activeSnapshots: Flow<List<OperationSnapshotEntity>> = dao.observeApplied()
    private fun canWriteSys() = runCatching { Settings.System.canWrite(context) }.getOrDefault(false)
    private fun shizukuReady() = shizukuBridge.refreshStatus() == ShizukuStatus.READY

    private suspend fun exec(cmd: String, split: Boolean = false, okMsg: String, failPrefix: String, stageMsg: String, directWrite: (() -> Boolean)? = null, directMsg: String? = null): OperationActionOutcome {
        if (shizukuReady()) {
            if (!split) { val r = shizukuBridge.executeShell(cmd); return if (r.isSuccess) OperationActionOutcome(true, okMsg, ExecutionMode.SHIZUKU, cmd) else OperationActionOutcome(false, "$failPrefix：${r.stderr.ifBlank { r.stdout }}", ExecutionMode.SHIZUKU, cmd) }
            var anyOk = false; var err = ""
            cmd.split(" && ").forEach { val r = shizukuBridge.executeShell(it.trim()); if (r.isSuccess) anyOk = true else err = r.stderr.ifBlank { r.stdout } }
            return if (anyOk) OperationActionOutcome(true, okMsg, ExecutionMode.SHIZUKU, cmd) else OperationActionOutcome(false, "$failPrefix：$err", ExecutionMode.SHIZUKU, cmd)
        }
        if (directWrite != null && directWrite()) return OperationActionOutcome(true, directMsg ?: okMsg, ExecutionMode.SYSTEM_WRITE, cmd)
        return OperationActionOutcome(true, stageMsg, ExecutionMode.GUIDED_STAGE, cmd)
    }

    private suspend fun upsert(key: String, cat: OperationCategory, title: String, target: String, prev: String, cur: String, apply: String, undo: String, mode: ExecutionMode) {
        val now = System.currentTimeMillis(); val old = dao.getActiveByKey(key)
        if (old != null) dao.update(old.copy(title = title, appliedValue = cur, applyCommand = apply, undoCommand = undo, executionMode = mode, updatedAtMillis = now))
        else dao.insert(OperationSnapshotEntity(operationKey = key, category = cat, title = title, targetIdentifier = target, previousValue = prev, appliedValue = cur, applyCommand = apply, undoCommand = undo, executionMode = mode, status = OperationStatus.APPLIED, createdAtMillis = now, updatedAtMillis = now))
    }

    suspend fun applySystemSetting(def: SystemSettingDefinition, newValue: String) = withContext(Dispatchers.IO) {
        val key = "setting:${def.namespace.cliName}:${def.key}"
        val prev = dao.getActiveByKey(key)?.previousValue ?: (inspector.readSettingRawValue(def.namespace, def.key) ?: "__UNSET__")
        val apply = putCmd(def.namespace, def.key, newValue); val undo = if (prev == "__UNSET__") "settings delete ${def.namespace.cliName} ${def.key}" else putCmd(def.namespace, def.key, prev)
        val out = exec(apply, okMsg = "已通过 Shizuku 免Root写入「${def.titleZh}」，原值已记录可随时还原", failPrefix = "Shizuku 执行失败", stageMsg = "已生成可逆调校方案并保存原值快照（连接 Shizuku 后可一键真机写入）",
            directWrite = if (def.namespace == SettingNamespace.SYSTEM && def.supportsDirectSystemWrite && canWriteSys()) { { runCatching { Settings.System.putString(context.contentResolver, def.key, newValue) }.getOrDefault(false) } } else null,
            directMsg = "已通过本机系统设置直写修改「${def.titleZh}」，可随时一键还原")
        if (out.success) upsert(key, OperationCategory.SYSTEM_SETTING, def.titleZh, "${def.namespace.cliName}.${def.key}", prev, newValue, apply, undo, out.executionMode)
        out
    }

    suspend fun restoreSystemSettingDefault(def: SystemSettingDefinition) = withContext(Dispatchers.IO) {
        dao.getActiveByKey("setting:${def.namespace.cliName}:${def.key}")?.let { return@withContext undoSnapshot(it.id) }
        val dv = def.defaultFallbackValue
        exec(putCmd(def.namespace, def.key, dv), okMsg = "已通过 Shizuku 将「${def.titleZh}」恢复系统默认 ($dv)", failPrefix = "恢复系统默认失败", stageMsg = "已生成恢复「${def.titleZh}」默认值（$dv）的 ADB 指令",
            directWrite = if (def.namespace == SettingNamespace.SYSTEM && def.supportsDirectSystemWrite && canWriteSys()) { { runCatching { Settings.System.putString(context.contentResolver, def.key, dv) }.getOrDefault(false) } } else null,
            directMsg = "已通过系统直写将「${def.titleZh}」恢复默认值 ($dv)")
    }

    suspend fun toggleSmartManagerFeature(feature: SmartManagerFeatureState, targetEnabled: Boolean) = withContext(Dispatchers.IO) {
        val d = feature.definition; val key = "sm:${d.id}"; val ex = dao.getActiveByKey(key)
        if (ex != null && ((d.controlType == SmartManagerControlType.PACKAGE_COMPONENT && targetEnabled) || (d.controlType == SmartManagerControlType.SETTING_SWITCH && ex.previousValue == if (targetEnabled) d.enabledValue else d.disabledValue))) {
            return@withContext undoSnapshot(ex.id)
        }
        val (apply, undo, prev, next) = when (d.controlType) {
            SmartManagerControlType.PACKAGE_COMPONENT -> if (targetEnabled) arrayOf("pm enable ${d.targetKeyOrPackage}", "pm disable-user --user 0 ${d.targetKeyOrPackage}", "disabled-user", "enabled")
            else arrayOf("am force-stop ${d.targetKeyOrPackage} && pm disable-user --user 0 ${d.targetKeyOrPackage}", "pm enable ${d.targetKeyOrPackage}", "enabled", "disabled-user")
            SmartManagerControlType.SETTING_SWITCH -> {
                val ns = d.settingNamespace ?: SettingNamespace.GLOBAL; val p = ex?.previousValue ?: (inspector.readSettingRawValue(ns, d.targetKeyOrPackage) ?: "__UNSET__")
                val n = if (targetEnabled) d.enabledValue else d.disabledValue
                arrayOf(putCmd(ns, d.targetKeyOrPackage, n), if (p == "__UNSET__") "settings delete ${ns.cliName} ${d.targetKeyOrPackage}" else putCmd(ns, d.targetKeyOrPackage, p), p, n)
            }
        }
        val out = exec(apply, okMsg = "已${if (targetEnabled) "启用" else "停用"}智能管理器功能「${d.titleZh}」，可随时还原", failPrefix = "智能管理器调校失败", stageMsg = "已保存「${d.titleZh}」可逆策略（连接 Shizuku 后立即真机生效）",
            directWrite = if (d.controlType == SmartManagerControlType.SETTING_SWITCH && d.settingNamespace == SettingNamespace.SYSTEM && canWriteSys()) { { runCatching { Settings.System.putString(context.contentResolver, d.targetKeyOrPackage, next) }.getOrDefault(false) } } else null,
            directMsg = "已通过系统直写更新「${d.titleZh}」，可随时一键还原")
        if (out.success) {
            if (d.controlType == SmartManagerControlType.PACKAGE_COMPONENT) inspector.patchProbePackageDisabled(d.targetKeyOrPackage, !targetEnabled)
            if (!(ex == null && feature.isModifiedOutsideDb && targetEnabled == d.defaultEnabled)) upsert(key, OperationCategory.SMART_MANAGER, "智能管理器 · ${d.titleZh}", d.targetKeyOrPackage, prev, next, apply, undo, out.executionMode)
        }
        out
    }

    private suspend fun reversibleToggle(key: String, cat: OperationCategory, title: String, target: String, restrict: Boolean, prev: String, cur: String, apply: String, undo: String, ok: String, stage: String, fail: String, rOk: String, rStage: String, rFail: String, onPatch: (Boolean) -> Unit = {}) = withContext(Dispatchers.IO) {
        val ex = dao.getActiveByKey(key)
        if (!restrict) { if (ex != null) return@withContext undoSnapshot(ex.id); return@withContext exec(undo, okMsg = rOk, failPrefix = rFail, stageMsg = rStage).also { if (it.success) onPatch(false) } }
        if (ex != null) return@withContext OperationActionOutcome(true, ok, ex.executionMode, ex.applyCommand)
        exec(apply, okMsg = ok, failPrefix = fail, stageMsg = stage).also { if (it.success) { onPatch(true); upsert(key, cat, title, target, prev, cur, apply, undo, it.executionMode) } }
    }

    suspend fun toggleBackgroundRestriction(pkg: String, appName: String, restrict: Boolean) = reversibleToggle(
        "bg:$pkg", OperationCategory.BACKGROUND_ACTIVITY, "限制后台活动 · $appName", pkg, restrict, "allow (active)", "ignore (restricted)",
        "cmd appops set $pkg RUN_ANY_IN_BACKGROUND ignore && am set-standby-bucket $pkg restricted", "cmd appops set $pkg RUN_ANY_IN_BACKGROUND allow && am set-standby-bucket $pkg active",
        "已限制「$appName」后台活动（RUN_ANY_IN_BACKGROUND=ignore），可一键还原", "已记录「$appName」后台受限策略并保存还原快照", "后台限制执行失败",
        "已通过 Shizuku 恢复「$appName」后台允许状态", "已生成恢复「$appName」后台允许权限的 ADB 指令", "恢复后台允许失败"
    ) { inspector.patchProbeAppOps(pkg, "bg", it) }

    suspend fun toggleClipboardPermission(pkg: String, appName: String, restrict: Boolean) = reversibleToggle(
        "clip:$pkg", OperationCategory.CLIPBOARD_PERM, "禁止读取剪贴板 · $appName", pkg, restrict, "allow", "ignore",
        "cmd appops set $pkg READ_CLIPBOARD ignore", "cmd appops set $pkg READ_CLIPBOARD allow",
        "已禁止「$appName」读取剪贴板（READ_CLIPBOARD=ignore），可随时恢复", "已登记「$appName」禁止读取剪贴板方案", "剪贴板权限修改失败",
        "已通过 Shizuku 恢复「$appName」默认剪贴板权限", "已生成恢复「$appName」读取剪贴板权限的 ADB 指令", "恢复剪贴板权限失败"
    ) { inspector.patchProbeAppOps(pkg, "clip", it) }

    suspend fun setAppNetworkMode(pkg: String, appName: String, uid: Int, mode: AppNetworkMode) = withContext(Dispatchers.IO) {
        val key = "net:$pkg"; val ex = dao.getActiveByKey(key)
        val allowCmd = "cmd connectivity set-package-networking-enabled true $pkg 2>/dev/null; cmd netpolicy remove restrict-background-blacklist $uid && cmd appops set $pkg RUN_ANY_IN_BACKGROUND allow"
        if (mode == AppNetworkMode.ALLOW) {
            if (ex != null) return@withContext undoSnapshot(ex.id)
            return@withContext exec(allowCmd, okMsg = "已通过 Shizuku 恢复「$appName」正常联网权限", failPrefix = "恢复联网权限失败", stageMsg = "已生成恢复「$appName」正常联网权限的 ADB 指令").also { if (it.success) inspector.patchProbeNetworkMode(uid, AppNetworkMode.ALLOW) }
        }
        val (title, cur, apply, ok, stage) = if (mode == AppNetworkMode.RESTRICT_BACKGROUND) arrayOf(
            "限制后台联网 · $appName", "restrict-background",
            "cmd connectivity set-package-networking-enabled true $pkg 2>/dev/null; cmd netpolicy add restrict-background-blacklist $uid && cmd appops set $pkg RUN_ANY_IN_BACKGROUND ignore",
            "已限制「$appName」后台计量联网权限（UID $uid），前台仍可联网且可随时还原", "已生成「$appName」后台联网限制方案（UID $uid）"
        ) else arrayOf(
            "完全断网 · $appName", "block-all",
            "cmd connectivity set-chain3-enabled true && cmd connectivity set-package-networking-enabled false $pkg",
            "已通过系统 Chain 3 防火墙完全禁止「$appName」联网（前台+后台全断网），可随时还原", "已生成「$appName」完全断网方案（Chain 3 包级阻断）"
        )
        exec(apply, okMsg = ok, failPrefix = "联网权限修改失败", stageMsg = stage).also {
            if (it.success) { inspector.patchProbeNetworkMode(uid, mode); upsert(key, OperationCategory.NETWORK_PERM, title, "$pkg (UID $uid)", ex?.previousValue ?: "allow", cur, apply, allowCmd, it.executionMode) }
        }
    }

    suspend fun toggleNetworkRestriction(packageName: String, appName: String, uid: Int, restrict: Boolean) = setAppNetworkMode(packageName, appName, uid, if (restrict) AppNetworkMode.RESTRICT_BACKGROUND else AppNetworkMode.ALLOW)

    suspend fun toggleGlobalDataSaver(enable: Boolean) = reversibleToggle(
        "net:global_data_saver", OperationCategory.NETWORK_PERM, "全局后台流量限制 (Data Saver)", "netpolicy.restrict-background", enable,
        if (enable) "false" else "true", if (enable) "true" else "false", "cmd netpolicy set restrict-background ${if (enable) "true" else "false"}", "cmd netpolicy set restrict-background ${if (enable) "false" else "true"}",
        if (enable) "已开启全局后台联网限制（Data Saver）" else "已关闭全局后台联网限制", "已生成全局流量节省程序（后台网络限制）可逆规则", "全局联网策略修改失败",
        "已关闭全局后台联网限制", "已生成关闭全局流量限制的 ADB 指令", "恢复全局联网失败"
    )

    suspend fun disableShakeAdBehavior(app: DetectedShakeAdAppState) = withContext(Dispatchers.IO) {
        val key = "shake:${app.packageName}"
        dao.getActiveByKey(key)?.let { return@withContext OperationActionOutcome(true, "「${app.appName}」摇一摇广告阻断已生效，可在可逆账本中还原", it.executionMode, it.applyCommand) }
        val apply = (listOf("cmd appops set ${app.packageName} BODY_SENSORS ignore", "cmd appops set ${app.packageName} ACTIVITY_RECOGNITION ignore") + app.matchedAdComponents.map { "pm disable ${app.packageName}/$it" }).joinToString(" && ")
        val undo = (listOf("cmd appops set ${app.packageName} BODY_SENSORS default", "cmd appops set ${app.packageName} ACTIVITY_RECOGNITION default") + app.matchedAdComponents.map { "pm enable ${app.packageName}/$it" }).joinToString(" && ")
        exec(apply, split = true, okMsg = "已禁用「${app.appName}」摇一摇广告与传感器触发（阻断 ${app.matchedAdComponents.size} 个广告组件），可随时还原", failPrefix = "摇一摇阻断执行失败", stageMsg = "已为「${app.appName}」生成摇一摇传感器与广告组件阻断方案").also {
            if (it.success) { inspector.patchProbeAppOps(app.packageName, "shake", true); upsert(key, OperationCategory.SHAKE_AD, "禁用摇一摇广告 · ${app.appName}", app.packageName, "sensors=default, adComponents=${app.matchedAdComponents.size}", "sensors=ignore, adComponents=disabled", apply, undo, it.executionMode) }
        }
    }

    suspend fun restoreShakeAdBehavior(app: DetectedShakeAdAppState) = withContext(Dispatchers.IO) {
        dao.getActiveByKey("shake:${app.packageName}")?.let { return@withContext undoSnapshot(it.id) }
        val undo = (listOf("cmd appops set ${app.packageName} BODY_SENSORS default", "cmd appops set ${app.packageName} ACTIVITY_RECOGNITION default") + app.matchedAdComponents.map { "pm enable ${app.packageName}/$it" }).joinToString(" && ")
        exec(undo, split = true, okMsg = "已通过 Shizuku 还原「${app.appName}」传感器与摇一摇组件状态", failPrefix = "还原摇一摇限制失败", stageMsg = "已生成恢复「${app.appName}」传感器与广告组件的 ADB 指令").also { if (it.success) inspector.patchProbeAppOps(app.packageName, "shake", false) }
    }

    suspend fun forceStopApp(packageName: String, appName: String) = withContext(Dispatchers.IO) {
        exec("am force-stop $packageName", okMsg = "已立即强行终止「$appName」运行进程", failPrefix = "终止进程失败", stageMsg = "已生成强行停止指令（可点击应用详情页中的“强行停止”或授权 Shizuku）").also { if (it.success && it.executionMode == ExecutionMode.SHIZUKU) inspector.patchAppStopped(packageName) }
    }

    suspend fun stopAndDisableComponent(packageName: String, titleZh: String, category: OperationCategory) = reversibleToggle(
        "pkg:$packageName", category, "停用组件 · $titleZh", packageName, true, "enabled", "disabled-user",
        "am force-stop $packageName && pm disable-user --user 0 $packageName", "pm enable $packageName",
        "已终止并冻结「$titleZh」，可通过还原中心随时恢复启用", "已加入可逆停用账本（含 pm enable 还原指令），授权 Shizuku 可立即冻结组件", "组件停用失败", "", "", ""
    ) { inspector.patchProbePackageDisabled(packageName, it) }

    suspend fun restorePackageComponent(packageName: String, titleZh: String) = withContext(Dispatchers.IO) {
        dao.getActiveByKey("pkg:$packageName")?.let { return@withContext undoSnapshot(it.id) }
        exec("pm enable $packageName", okMsg = "已通过 Shizuku 重新启用「$titleZh」", failPrefix = "恢复组件失败", stageMsg = "已生成恢复启用「$titleZh」的 ADB 指令 (pm enable $packageName)").also { if (it.success) inspector.patchProbePackageDisabled(packageName, false) }
    }

    private fun directSysKey(e: OperationSnapshotEntity, cmd: String) = when {
        e.category == OperationCategory.SYSTEM_SETTING && e.targetIdentifier.startsWith("system.") -> e.targetIdentifier.removePrefix("system.")
        e.category == OperationCategory.SMART_MANAGER && cmd.startsWith("settings put system ") -> e.targetIdentifier
        else -> null
    }

    suspend fun undoSnapshot(snapshotId: Long): OperationActionOutcome = withContext(Dispatchers.IO) {
        val e = dao.getById(snapshotId) ?: return@withContext OperationActionOutcome(false, "未找到对应的可逆操作记录", ExecutionMode.GUIDED_STAGE)
        if (e.status == OperationStatus.UNDONE) return@withContext OperationActionOutcome(true, "该操作此前已还原", e.executionMode)
        val sk = directSysKey(e, e.undoCommand)
        exec(e.undoCommand, split = e.category == OperationCategory.SHAKE_AD, okMsg = "已通过 Shizuku 精准还原「${e.title}」至原值 (${e.previousValue})", failPrefix = "Shizuku 还原失败", stageMsg = "已标记还原「${e.title}」（可执行对应 ADB 还原指令同步系统）",
            directWrite = if (sk != null && canWriteSys() && e.previousValue != "__UNSET__") { { runCatching { Settings.System.putString(context.contentResolver, sk, e.previousValue) }.getOrDefault(false) } } else null,
            directMsg = "已通过系统设置直写还原「${e.title}」至原值 (${e.previousValue})"
        ).also { if (it.success) { inspector.patchAfterSnapshotChange(e, true); dao.update(e.copy(status = OperationStatus.UNDONE, updatedAtMillis = System.currentTimeMillis())) } }
    }

    suspend fun redoSnapshot(snapshotId: Long) = withContext(Dispatchers.IO) {
        val e = dao.getById(snapshotId) ?: return@withContext OperationActionOutcome(false, "未找到操作记录", ExecutionMode.GUIDED_STAGE)
        val sk = directSysKey(e, e.applyCommand)
        exec(e.applyCommand, split = e.category == OperationCategory.SHAKE_AD, okMsg = "已重新应用「${e.title}」", failPrefix = "重新应用失败", stageMsg = "已重新应用「${e.title}」",
            directWrite = if (sk != null && canWriteSys()) { { runCatching { Settings.System.putString(context.contentResolver, sk, e.appliedValue) }.getOrDefault(false) } } else null
        ).also { if (it.success) { inspector.patchAfterSnapshotChange(e, false); dao.update(e.copy(status = OperationStatus.APPLIED, executionMode = it.executionMode, updatedAtMillis = System.currentTimeMillis())) } }
    }

    suspend fun undoAllApplied() = withContext(Dispatchers.IO) {
        val list = dao.getAllAppliedOnce(); if (list.isEmpty()) return@withContext OperationActionOutcome(true, "当前没有任何待还原的操作", ExecutionMode.GUIDED_STAGE)
        val ready = shizukuReady()
        if (!ready) {
            var n = 0; var err: String? = null
            list.forEach { if (undoSnapshot(it.id).also { r -> if (!r.success) err = r.messageZh }.success) n++ }
            val firstErr = err
            return@withContext if (firstErr != null && n == 0) OperationActionOutcome(false, firstErr, ExecutionMode.GUIDED_STAGE)
            else OperationActionOutcome(true, "已全部还原 $n 项更改，系统已回到调校前状态", ExecutionMode.GUIDED_STAGE)
        }
        val (shakeItems, batchItems) = list.partition { it.category == OperationCategory.SHAKE_AD }
        val results = shizukuBridge.executeShellBatch(batchItems.map { it.undoCommand })
        val now = System.currentTimeMillis()
        val updated = ArrayList<OperationSnapshotEntity>(batchItems.size)
        var firstErr: String? = null
        batchItems.forEachIndexed { idx, e ->
            val r = results[idx]
            if (r.isSuccess) { inspector.patchAfterSnapshotChange(e, true); updated.add(e.copy(status = OperationStatus.UNDONE, updatedAtMillis = now)) }
            else if (firstErr == null) firstErr = "Shizuku 还原失败：${r.stderr.ifBlank { r.stdout }}"
        }
        if (updated.isNotEmpty()) dao.updateAll(updated)
        var n = updated.size
        shakeItems.forEach { if (undoSnapshot(it.id).also { r -> if (!r.success && firstErr == null) firstErr = r.messageZh }.success) n++ }
        val errMsg = firstErr
        if (errMsg != null && n == 0) OperationActionOutcome(false, errMsg, ExecutionMode.SHIZUKU)
        else OperationActionOutcome(true, "已全部还原 $n 项更改，系统已回到调校前状态", ExecutionMode.SHIZUKU)
    }

    suspend fun batchRestrictThirdPartyClipboard(apps: List<ManagedAppState>) = withContext(Dispatchers.IO) {
        val targets = apps.filter { !it.isSystemApp && !it.isClipboardRestrictedByTuner }
        if (targets.isEmpty()) return@withContext OperationActionOutcome(true, "所有第三方应用均已处于剪贴板受限状态", if (shizukuReady()) ExecutionMode.SHIZUKU else ExecutionMode.GUIDED_STAGE)
        val items = targets.map { a ->
            OperationSnapshotEntity(
                operationKey = "clip:${a.packageName}", category = OperationCategory.CLIPBOARD_PERM, title = "禁止读取剪贴板 · ${a.appName}",
                targetIdentifier = a.packageName, previousValue = "allow", appliedValue = "ignore",
                applyCommand = "cmd appops set ${a.packageName} READ_CLIPBOARD ignore", undoCommand = "cmd appops set ${a.packageName} READ_CLIPBOARD allow",
                executionMode = ExecutionMode.GUIDED_STAGE, status = OperationStatus.APPLIED
            )
        }
        val n = batchApplySnapshots(items) { inspector.patchProbeAppOps(it.targetIdentifier, "clip", true) }
        OperationActionOutcome(n > 0, if (n == 0) "批量限制剪贴板失败" else "已批量禁止 $n 款第三方应用读取剪贴板，可随时逐项或全部还原", if (shizukuReady()) ExecutionMode.SHIZUKU else ExecutionMode.GUIDED_STAGE)
    }

    suspend fun batchDisableComponents(targets: List<Triple<String, String, OperationCategory>>, emptyMsg: String, okLabel: String) = withContext(Dispatchers.IO) {
        if (targets.isEmpty()) return@withContext OperationActionOutcome(true, emptyMsg, if (shizukuReady()) ExecutionMode.SHIZUKU else ExecutionMode.GUIDED_STAGE)
        val items = targets.map { (pkg, title, cat) ->
            OperationSnapshotEntity(
                operationKey = "pkg:$pkg", category = cat, title = "停用组件 · $title", targetIdentifier = pkg,
                previousValue = "enabled", appliedValue = "disabled-user",
                applyCommand = "am force-stop $pkg && pm disable-user --user 0 $pkg", undoCommand = "pm enable $pkg",
                executionMode = ExecutionMode.GUIDED_STAGE, status = OperationStatus.APPLIED
            )
        }
        val n = batchApplySnapshots(items) { inspector.patchProbePackageDisabled(it.targetIdentifier, true) }
        OperationActionOutcome(n > 0, if (n == 0) "批量停用组件失败" else okLabel.format(n), if (shizukuReady()) ExecutionMode.SHIZUKU else ExecutionMode.GUIDED_STAGE)
    }

    suspend fun batchDisableHighRiskShakeAds(apps: List<DetectedShakeAdAppState>) = withContext(Dispatchers.IO) {
        val targets = apps.filter { !it.isDisabledByTuner && it.riskTier != ShakeAdRiskTier.LOW }
        if (targets.isEmpty()) return@withContext OperationActionOutcome(true, "未发现待处理的摇一摇广告风险应用", if (shizukuReady()) ExecutionMode.SHIZUKU else ExecutionMode.GUIDED_STAGE)
        var n = 0
        targets.forEach { if (disableShakeAdBehavior(it).success) n++ }
        OperationActionOutcome(true, if (n == 0) "未发现待处理的摇一摇广告风险应用" else "已批量阻断 $n 款应用的摇一摇广告与高频传感器调用", if (shizukuReady()) ExecutionMode.SHIZUKU else ExecutionMode.GUIDED_STAGE)
    }

    private suspend fun batchApplySnapshots(items: List<OperationSnapshotEntity>, onSuccess: (OperationSnapshotEntity) -> Unit): Int {
        val ready = shizukuReady()
        val mode = if (ready) ExecutionMode.SHIZUKU else ExecutionMode.GUIDED_STAGE
        val now = System.currentTimeMillis()
        val toInsert = ArrayList<OperationSnapshotEntity>(items.size)
        if (ready) {
            val res = shizukuBridge.executeShellBatch(items.map { it.applyCommand })
            items.forEachIndexed { idx, item ->
                if (res[idx].isSuccess && dao.getActiveByKey(item.operationKey) == null) {
                    onSuccess(item)
                    toInsert.add(item.copy(executionMode = mode, createdAtMillis = now, updatedAtMillis = now))
                }
            }
        } else {
            items.forEach { item ->
                if (dao.getActiveByKey(item.operationKey) == null) {
                    onSuccess(item)
                    toInsert.add(item.copy(executionMode = mode, createdAtMillis = now, updatedAtMillis = now))
                }
            }
        }
        if (toInsert.isNotEmpty()) dao.insertAll(toInsert)
        return toInsert.size
    }

    suspend fun clearUndoneHistory() = withContext(Dispatchers.IO) { dao.clearUndone() }

    suspend fun applyPreset(presetId: String) = withContext(Dispatchers.IO) {
        val p = OneUiCatalog.presets.firstOrNull { it.id == presetId } ?: return@withContext OperationActionOutcome(false, "预设方案不存在", ExecutionMode.GUIDED_STAGE)
        var n = 0
        p.settingIdsAndValues.forEach { (id, v) -> OneUiCatalog.systemSettings.firstOrNull { it.id == id }?.let { if (applySystemSetting(it, v).success) n++ } }
        p.targetPackagesToDisable.forEach { pkg ->
            if (runCatching { context.packageManager.getPackageInfo(pkg, 0); true }.getOrDefault(false)) {
                val cat = if (OneUiCatalog.bloatwareRegistry.any { it.packageName == pkg }) OperationCategory.BLOATWARE_AD else OperationCategory.CARRIER_TELEMETRY
                val title = OneUiCatalog.bloatwareRegistry.firstOrNull { it.packageName == pkg }?.titleZh ?: OneUiCatalog.carrierTelemetryRegistry.firstOrNull { it.packageName == pkg }?.titleZh
                if (title != null && stopAndDisableComponent(pkg, title, cat).success) n++
            }
        }
        OperationActionOutcome(true, "已完成「${p.titleZh}」：共处理 $n 项可逆调校", if (shizukuReady()) ExecutionMode.SHIZUKU else ExecutionMode.GUIDED_STAGE)
    }

    suspend fun syncPreExistingChangesToLedger(
        systemSettings: List<LiveSystemSettingState>, smartManagerFeatures: List<SmartManagerFeatureState>,
        bloatwareItems: List<DetectedBloatwareState>, telemetryItems: List<DetectedTelemetryState>,
        shakeAdApps: List<DetectedShakeAdAppState>, managedApps: List<ManagedAppState>
    ) = withContext(Dispatchers.IO) {
        val mode = if (shizukuReady()) ExecutionMode.SHIZUKU else ExecutionMode.GUIDED_STAGE; var imported = 0
        suspend fun addIfNew(k: String, c: OperationCategory, t: String, tgt: String, p: String, cur: String, a: String, u: String) {
            if (dao.getActiveByKey(k) == null) { upsert(k, c, "$t (同步接管)", tgt, p, cur, a, u, mode); imported++ }
        }
        systemSettings.filter { it.isDifferentFromDefault && !it.isModifiedByUser }.forEach { val d = it.definition; addIfNew("setting:${d.namespace.cliName}:${d.key}", OperationCategory.SYSTEM_SETTING, d.titleZh, "${d.namespace.cliName}.${d.key}", d.defaultFallbackValue, it.currentValue, putCmd(d.namespace, d.key, it.currentValue), putCmd(d.namespace, d.key, d.defaultFallbackValue)) }
        smartManagerFeatures.filter { it.isModifiedOutsideDb }.forEach { f -> val d = f.definition; if (d.controlType == SmartManagerControlType.PACKAGE_COMPONENT) addIfNew("sm:${d.id}", OperationCategory.SMART_MANAGER, "智能管理器 · ${d.titleZh}", d.targetKeyOrPackage, "enabled", "disabled-user", "am force-stop ${d.targetKeyOrPackage} && pm disable-user --user 0 ${d.targetKeyOrPackage}", "pm enable ${d.targetKeyOrPackage}") else { val ns = d.settingNamespace ?: SettingNamespace.GLOBAL; val dv = if (d.defaultEnabled) d.enabledValue else d.disabledValue; val cv = if (f.isCurrentlyEnabled) d.enabledValue else d.disabledValue; addIfNew("sm:${d.id}", OperationCategory.SMART_MANAGER, "智能管理器 · ${d.titleZh}", d.targetKeyOrPackage, dv, cv, putCmd(ns, d.targetKeyOrPackage, cv), putCmd(ns, d.targetKeyOrPackage, dv)) } }
        bloatwareItems.filter { it.isInstalled && !it.isEnabled && it.appliedSnapshotId == null }.forEach { addIfNew("pkg:${it.packageName}", OperationCategory.BLOATWARE_AD, "停用组件 · ${it.installedAppLabel ?: it.titleZh}", it.packageName, "enabled", "disabled-user", "am force-stop ${it.packageName} && pm disable-user --user 0 ${it.packageName}", "pm enable ${it.packageName}") }
        telemetryItems.filter { it.isInstalled && !it.isEnabled && it.appliedSnapshotId == null }.forEach { addIfNew("pkg:${it.packageName}", OperationCategory.CARRIER_TELEMETRY, "停用组件 · ${it.titleZh}", it.packageName, "enabled", "disabled-user", "am force-stop ${it.packageName} && pm disable-user --user 0 ${it.packageName}", "pm enable ${it.packageName}") }
        shakeAdApps.filter { it.isDisabledByTuner && it.appliedSnapshotId == null }.forEach { a -> addIfNew("shake:${a.packageName}", OperationCategory.SHAKE_AD, "禁用摇一摇广告 · ${a.appName}", a.packageName, "sensors=default", "sensors=ignore", (listOf("cmd appops set ${a.packageName} BODY_SENSORS ignore", "cmd appops set ${a.packageName} ACTIVITY_RECOGNITION ignore") + a.matchedAdComponents.map { "pm disable ${a.packageName}/$it" }).joinToString(" && "), (listOf("cmd appops set ${a.packageName} BODY_SENSORS default", "cmd appops set ${a.packageName} ACTIVITY_RECOGNITION default") + a.matchedAdComponents.map { "pm enable ${a.packageName}/$it" }).joinToString(" && ")) }
        managedApps.forEach { a ->
            if (a.isBackgroundRestrictedByTuner && a.appliedSnapshotId == null) addIfNew("bg:${a.packageName}", OperationCategory.BACKGROUND_ACTIVITY, "限制后台活动 · ${a.appName}", a.packageName, "allow (active)", "ignore (restricted)", "cmd appops set ${a.packageName} RUN_ANY_IN_BACKGROUND ignore && am set-standby-bucket ${a.packageName} restricted", "cmd appops set ${a.packageName} RUN_ANY_IN_BACKGROUND allow && am set-standby-bucket ${a.packageName} active")
            if (a.isClipboardRestrictedByTuner && a.clipboardSnapshotId == null) addIfNew("clip:${a.packageName}", OperationCategory.CLIPBOARD_PERM, "禁止读取剪贴板 · ${a.appName}", a.packageName, "allow", "ignore", "cmd appops set ${a.packageName} READ_CLIPBOARD ignore", "cmd appops set ${a.packageName} READ_CLIPBOARD allow")
            if (a.networkMode != AppNetworkMode.ALLOW && a.networkSnapshotId == null) { val blk = a.networkMode == AppNetworkMode.BLOCK_ALL; addIfNew("net:${a.packageName}", OperationCategory.NETWORK_PERM, if (blk) "完全断网 · ${a.appName}" else "限制后台联网 · ${a.appName}", "${a.packageName} (UID ${a.uid})", "allow", if (blk) "block-all" else "restrict-background", if (blk) "cmd connectivity set-chain3-enabled true && cmd connectivity set-package-networking-enabled false ${a.packageName}" else "cmd netpolicy add restrict-background-blacklist ${a.uid} && cmd appops set ${a.packageName} RUN_ANY_IN_BACKGROUND ignore", "cmd connectivity set-package-networking-enabled true ${a.packageName} && cmd netpolicy remove restrict-background-blacklist ${a.uid} && cmd appops set ${a.packageName} RUN_ANY_IN_BACKGROUND allow") }
        }
        OperationActionOutcome(true, if (imported > 0) "已从系统真实状态同步接管 $imported 项重装前/外部调校至可逆账本" else "当前系统内所有已识别改动均已在可逆账本中记录", mode)
    }

    suspend fun buildUndoScriptText() = withContext(Dispatchers.IO) {
        val list = dao.getAllAppliedOnce(); if (list.isEmpty()) return@withContext "# 当前没有需要还原的生效更改\n"
        buildString { appendLine("#!/system/bin/sh\n# 三星净化 - One UI 8.5+ 一键可逆还原脚本 (${list.size} 项)\n"); list.forEach { appendLine("# [${it.category.labelZh}] ${it.title} (${it.targetIdentifier})\n${it.undoCommand}\n") } }
    }

    private fun putCmd(ns: SettingNamespace, key: String, value: String) = "settings put ${ns.cliName} $key ${if (value.isEmpty() || value.contains(' ') || value.contains(',')) "\"$value\"" else value}"
}
