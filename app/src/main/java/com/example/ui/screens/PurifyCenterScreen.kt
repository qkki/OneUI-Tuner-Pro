package com.example.ui.screens

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.engine.*
import com.example.data.registry.ComponentRiskLevel
import com.example.ui.*
import com.example.ui.components.*

private val NET_OPTIONS = listOf(
    Triple(AppNetworkMode.ALLOW, "允许", "net_allow_"),
    Triple(AppNetworkMode.RESTRICT_BACKGROUND, "限后台", "net_bg_"),
    Triple(AppNetworkMode.BLOCK_ALL, "断网", "net_block_")
)

@Composable
fun PurifyCenterScreen(
    uiState: TunerUiState,
    onSelectTab: (Int) -> Unit,
    onAppSearchChange: (String) -> Unit,
    onSelectAppFilter: (BackgroundAppFilter) -> Unit,
    onToggleBackgroundRestrict: (ManagedAppState, Boolean) -> Unit,
    onToggleClipboard: (ManagedAppState, Boolean) -> Unit,
    onBatchRestrictClipboard: () -> Unit,
    onSelectNetworkMode: (ManagedAppState, AppNetworkMode) -> Unit,
    onToggleGlobalDataSaver: (Boolean) -> Unit,
    onForceStop: (String, String) -> Unit,
    onComponentSearchChange: (String) -> Unit,
    onToggleOnlyInstalled: (Boolean) -> Unit,
    onDisableShakeAd: (DetectedShakeAdAppState) -> Unit,
    onRestoreShakeAd: (DetectedShakeAdAppState) -> Unit,
    onDisableBloatware: (DetectedBloatwareState) -> Unit,
    onDisableTelemetry: (DetectedTelemetryState) -> Unit,
    onRestorePackageComponent: (String, String) -> Unit,
    onUndoSnapshot: (Long) -> Unit,
    onBatchDisableShakeAds: () -> Unit,
    onBatchDisableSafeBloat: () -> Unit,
    onBatchDisableSafeTelemetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tab = uiState.purifyTab
    val showDetails = uiState.preferences.showDetails
    val appQ = uiState.appSearchQuery.trim()
    val compQ = uiState.componentSearchQuery.trim()
    val onlyInst = uiState.preferences.onlyShowInstalled
    val haptic = LocalHapticFeedback.current

    val apps = remember(uiState.managedApps, appQ, uiState.appFilter) {
        uiState.managedApps.filter { a ->
            (appQ.isEmpty() || a.appName.contains(appQ, true) || a.packageName.contains(appQ, true)) && when (uiState.appFilter) {
                BackgroundAppFilter.ALL -> true
                BackgroundAppFilter.RUNNING -> a.isRunningProcess
                BackgroundAppFilter.UNOPTIMIZED -> a.isIgnoringBatteryOptimization
                BackgroundAppFilter.THIRD_PARTY -> !a.isSystemApp
                BackgroundAppFilter.RESTRICTED -> a.isBackgroundRestrictedByTuner || a.isClipboardRestrictedByTuner || a.isNetworkRestrictedByTuner
            }
        }
    }
    val shake = remember(uiState.shakeAdApps, compQ) {
        uiState.shakeAdApps.filter { compQ.isEmpty() || it.appName.contains(compQ, true) || it.packageName.contains(compQ, true) || it.detectedSdks.any { s -> s.contains(compQ, true) } }
    }
    val bloat = remember(uiState.bloatwareItems, onlyInst, compQ) {
        uiState.bloatwareItems.filter { (!onlyInst || it.isInstalled || it.appliedSnapshotId != null) && (compQ.isEmpty() || it.titleZh.contains(compQ, true) || it.packageName.contains(compQ, true)) }
    }
    val tel = remember(uiState.telemetryItems, onlyInst, compQ) {
        uiState.telemetryItems.filter { (!onlyInst || it.isInstalled || it.appliedSnapshotId != null) && (compQ.isEmpty() || it.titleZh.contains(compQ, true) || it.packageName.contains(compQ, true) || it.carrierOrSourceZh.contains(compQ, true)) }
    }

    Column(modifier.fillMaxSize()) {
        TunerSegmentedTabs(
            listOf(
                Triple(Icons.Rounded.Memory, "权限 (${uiState.managedApps.size})", "tab_purify_apps"),
                Triple(Icons.Rounded.ScreenRotation, "摇一摇 (${uiState.activeShakeAdRiskCount})", "tab_purify_shake"),
                Triple(Icons.Rounded.CleaningServices, "预装 (${uiState.installedBloatCount})", "tab_purify_bloat"),
                Triple(Icons.Rounded.CellTower, "遥测 (${uiState.activeTelemetryCount})", "tab_purify_telemetry")
            ),
            tab,
            onSelectTab
        )

        if (tab == 0) {
            TunerSearchField(uiState.appSearchQuery, onAppSearchChange, "搜索应用名称或包名", "background_search_input", Modifier.padding(vertical = 2.dp))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                BackgroundAppFilter.entries.forEach { f ->
                    FilterChip(uiState.appFilter == f, { onSelectAppFilter(f) }, { Text(f.labelZh) }, modifier = Modifier.testTag("bg_filter_${f.name.lowercase()}"))
                }
            }
            val saver = uiState.deviceProfile?.isDataSaverEnabled == true
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, (if (saver) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline).copy(alpha = 0.65f)),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("省流模式", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                        TunerSwitch(saver, { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onToggleGlobalDataSaver(it) }, Modifier.testTag("global_data_saver_switch"))
                    }
                    FilledTonalButton({ haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onBatchRestrictClipboard() }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp), modifier = Modifier.testTag("batch_restrict_clipboard_button")) {
                        Text("一键限剪贴板", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            if (apps.isEmpty()) {
                EmptyPlaceholderBox("没有匹配的应用", "尝试清空搜索或切换筛选条件")
            } else {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(apps, key = { it.packageName }, contentType = { "unified_app" }) { a ->
                        UnifiedAppControlCard(
                            app = a,
                            showDetails = showDetails,
                            onToggleBg = { onToggleBackgroundRestrict(a, it) },
                            onForceStop = { onForceStop(a.packageName, a.appName) },
                            onToggleClip = { onToggleClipboard(a, it) },
                            onSelectNet = { onSelectNetworkMode(a, it) }
                        )
                    }
                }
            }
        } else {
            TunerSearchField(uiState.componentSearchQuery, onComponentSearchChange, "搜索名称、广告 SDK 或包名", "component_search_input", Modifier.padding(vertical = 2.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                if (tab == 1) {
                    Text("已检出 ${shake.size} 款广告组件应用", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                } else {
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        TunerSwitch(onlyInst, { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onToggleOnlyInstalled(it) }, Modifier.testTag("only_installed_switch"))
                        Spacer(Modifier.width(8.dp))
                        Text("仅看已安装", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                    }
                }
                FilledTonalButton(
                    when (tab) { 1 -> onBatchDisableShakeAds; 2 -> onBatchDisableSafeBloat; else -> onBatchDisableSafeTelemetry },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.testTag("batch_disable_safe_button")
                ) {
                    TunerIconLabel(Icons.Rounded.FlashOn, if (tab == 1) "阻断高风险" else "停用安全项", 15.dp)
                }
            }
            when (tab) {
                1 -> if (shake.isEmpty()) EmptyPlaceholderBox("未检测到含摇一摇广告特征应用", if (showDetails) "自动扫描第三方广告 SDK 与高频传感器权限" else "当前列表干净")
                else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(shake, key = { it.packageName }, contentType = { "shake" }) { a ->
                        ShakeAdCard(a, showDetails, { onDisableShakeAd(a) }) { a.appliedSnapshotId?.let(onUndoSnapshot) ?: onRestoreShakeAd(a) }
                    }
                }
                2 -> if (bloat.isEmpty()) EmptyPlaceholderBox("未发现匹配的预装组件", "可关闭「仅看已安装」查看完整知识库")
                else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(bloat, key = { it.packageName }, contentType = { "bloat" }) { i ->
                        BloatCard(i, showDetails, { onDisableBloatware(i) }) { i.appliedSnapshotId?.let(onUndoSnapshot) ?: onRestorePackageComponent(i.packageName, i.installedAppLabel ?: i.titleZh) }
                    }
                }
                else -> if (tel.isEmpty()) EmptyPlaceholderBox("未发现匹配的遥测组件", "可关闭「仅看已安装」查看完整清单")
                else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(tel, key = { it.packageName }, contentType = { "tel" }) { i ->
                        TelemetryCard(i, showDetails, { onDisableTelemetry(i) }) { i.appliedSnapshotId?.let(onUndoSnapshot) ?: onRestorePackageComponent(i.packageName, i.titleZh) }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UnifiedAppControlCard(
    app: ManagedAppState,
    showDetails: Boolean,
    onToggleBg: (Boolean) -> Unit,
    onForceStop: () -> Unit,
    onToggleClip: (Boolean) -> Unit,
    onSelectNet: (AppNetworkMode) -> Unit
) {
    val ctx = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val anyControlled = app.isBackgroundRestrictedByTuner || app.isClipboardRestrictedByTuner || app.isNetworkRestrictedByTuner
    TunerCard(highlighted = anyControlled, accentOverride = if (app.networkMode == AppNetworkMode.BLOCK_ALL) MaterialTheme.colorScheme.error.copy(alpha = 0.55f) else null, modifier = Modifier.animateContentSize(spring(stiffness = Spring.StiffnessMedium))) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f)) {
                Text(app.appName, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (showDetails) Text("${app.packageName} · UID ${app.uid}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton({ openAppDetailsSettings(ctx, app.packageName) }, Modifier.size(36.dp).testTag("app_info_${app.packageName}")) {
                Icon(Icons.AutoMirrored.Rounded.OpenInNew, "打开系统应用详情", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(vertical = 4.dp)) {
            if (app.isRunningProcess) TunerBadge("运行中", MaterialTheme.colorScheme.tertiary)
            else if (app.isStopped) TunerBadge("已停止", MaterialTheme.colorScheme.secondary)
            if (app.isIgnoringBatteryOptimization) TunerBadge("未电池优化", MaterialTheme.colorScheme.error)
            if (app.isSystemApp) TunerBadge("系统", MaterialTheme.colorScheme.primary)
            if (app.isBackgroundRestrictedByTuner) TunerBadge("已限后台", MaterialTheme.colorScheme.secondary)
            if (app.isClipboardRestrictedByTuner) TunerBadge(if (showDetails) "禁剪贴板 (READ_CLIPBOARD=ignore)" else "已禁剪贴板", MaterialTheme.colorScheme.secondary)
            if (app.isNetworkRestrictedByTuner) TunerBadge(app.networkMode.badgeZh, if (app.networkMode == AppNetworkMode.BLOCK_ALL) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (app.isBackgroundRestrictedByTuner) {
                OutlinedButton({ haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onToggleBg(false) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp), modifier = Modifier.weight(1f).testTag("unrestrict_${app.packageName}")) {
                    Text("恢复后台", maxLines = 1)
                }
            } else {
                Button({ haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onToggleBg(true) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp), modifier = Modifier.weight(1f).testTag("restrict_${app.packageName}")) {
                    Text("限后台", maxLines = 1)
                }
            }
            if (app.isClipboardRestrictedByTuner) {
                OutlinedButton({ haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onToggleClip(false) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp), modifier = Modifier.weight(1f).testTag("allow_clip_${app.packageName}")) {
                    Text("开剪贴板", maxLines = 1)
                }
            } else {
                FilledTonalButton({ haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onToggleClip(true) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp), modifier = Modifier.weight(1f).testTag("block_clip_${app.packageName}")) {
                    Text("禁剪贴板", maxLines = 1)
                }
            }
            FilledTonalButton({ haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onForceStop() }, colors = ButtonDefaults.filledTonalButtonColors(MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.error), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp), modifier = Modifier.testTag("forcestop_${app.packageName}")) {
                Icon(Icons.Rounded.PowerSettingsNew, "强行停止", Modifier.size(16.dp))
            }
        }
        if (app.hasInternetPermission) {
            Spacer(Modifier.height(6.dp))
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                NET_OPTIONS.forEachIndexed { idx, (m, lb, pfx) ->
                    SegmentedButton(
                        selected = app.networkMode == m,
                        onClick = { if (app.networkMode != m) { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onSelectNet(m) } },
                        shape = SegmentedButtonDefaults.itemShape(idx, 3),
                        colors = if (m == AppNetworkMode.BLOCK_ALL) SegmentedButtonDefaults.colors(activeContainerColor = MaterialTheme.colorScheme.errorContainer, activeContentColor = MaterialTheme.colorScheme.error) else SegmentedButtonDefaults.colors(),
                        modifier = Modifier.testTag("$pfx${app.packageName}")
                    ) { Text(lb, maxLines = 1) }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShakeAdCard(app: DetectedShakeAdAppState, showDetails: Boolean, onDisable: () -> Unit, onRestore: () -> Unit) {
    val ctx = LocalContext.current
    val tierColor = when {
        app.isDisabledByTuner -> MaterialTheme.colorScheme.secondary
        app.riskTier == ShakeAdRiskTier.HIGH -> MaterialTheme.colorScheme.error
        app.riskTier == ShakeAdRiskTier.MEDIUM -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.primary
    }
    TunerCard(accentOverride = tierColor.copy(alpha = 0.55f), modifier = Modifier.animateContentSize(spring(stiffness = Spring.StiffnessMedium))) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f)) {
                Text(app.appName, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (showDetails) Text(app.packageName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
            IconButton({ openAppDetailsSettings(ctx, app.packageName) }, Modifier.size(36.dp)) {
                Icon(Icons.AutoMirrored.Rounded.OpenInNew, "打开应用详情", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            }
        }
        Spacer(Modifier.height(4.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            TunerBadge(if (app.isDisabledByTuner) "已阻断 · 可还原" else app.riskTier.labelZh.substringBefore(" "), tierColor)
            if (showDetails) {
                app.detectedSdks.forEach { TunerBadge(it, MaterialTheme.colorScheme.tertiary) }
                app.detectedSensorPermissions.forEach { TunerBadge(it, MaterialTheme.colorScheme.primary) }
            } else if (app.matchedAdComponents.isNotEmpty()) {
                TunerBadge("${app.matchedAdComponents.size} 个广告组件", MaterialTheme.colorScheme.tertiary)
            }
        }
        if (showDetails && app.matchedAdComponents.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text("已定位 ${app.matchedAdComponents.size} 个开屏/摇一摇广告组件，阻断时将强停并禁用全部广告组件。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(8.dp))
        PurifyActionButton(app.isDisabledByTuner, "undo_shake_${app.packageName}", "disable_shake_${app.packageName}", "还原广告与传感器", "禁用摇一摇广告", MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.error, onRestore, onDisable)
    }
}

@Composable
private fun BloatCard(item: DetectedBloatwareState, showDetails: Boolean, onDisable: () -> Unit, onRestore: () -> Unit) {
    val ctx = LocalContext.current
    TunerCard(highlighted = item.isControlledOrDisabled, modifier = Modifier.animateContentSize(spring(stiffness = Spring.StiffnessMedium))) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f)) {
                Text(item.installedAppLabel?.let { "$it · ${item.titleZh}" } ?: item.titleZh, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (showDetails) Text(item.packageName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
            if (showDetails) {
                IconButton({ copyTextToClipboard(ctx, "停用指令", "am force-stop ${item.packageName} && pm disable-user --user 0 ${item.packageName}") }, Modifier.size(36.dp)) {
                    Icon(Icons.Rounded.ContentCopy, "复制指令", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TunerBadge(item.category.labelZh, MaterialTheme.colorScheme.primary)
            TunerBadge(item.riskLevel.labelZh, if (item.riskLevel == ComponentRiskLevel.SAFE) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.tertiary)
            if (showDetails) TunerBadge(item.componentCountLabel, MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (showDetails) {
            Spacer(Modifier.height(4.dp))
            Text(item.descriptionZh, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(8.dp))
        PurifyActionButton(item.isControlledOrDisabled, "undo_bloat_${item.packageName}", "disable_bloat_${item.packageName}", "恢复启用组件", if (item.isInstalled) "终止并冻结组件" else "预置可逆停用", MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.error, onRestore, onDisable)
    }
}

@Composable
private fun TelemetryCard(item: DetectedTelemetryState, showDetails: Boolean, onDisable: () -> Unit, onRestore: () -> Unit) {
    val ctx = LocalContext.current
    val ctrl = item.isControlledOrDisabled
    TunerCard(accentOverride = when { ctrl -> MaterialTheme.colorScheme.secondary.copy(alpha = 0.6f); item.isRunning -> MaterialTheme.colorScheme.error.copy(alpha = 0.55f); else -> null }, modifier = Modifier.animateContentSize(spring(stiffness = Spring.StiffnessMedium))) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f)) {
                Text(item.titleZh, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (showDetails) Text(item.packageName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
            if (showDetails) {
                IconButton({ copyTextToClipboard(ctx, "遥测停止指令", "am force-stop ${item.packageName} && pm disable-user --user 0 ${item.packageName}") }, Modifier.size(36.dp)) {
                    Icon(Icons.Rounded.ContentCopy, "复制指令", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TunerBadge(item.carrierOrSourceZh, MaterialTheme.colorScheme.tertiary)
            TunerBadge(
                when {
                    item.appliedSnapshotId != null -> "已停用"
                    !item.isInstalled -> "未安装"
                    !item.isEnabled -> "已冻结"
                    item.isRunning -> "运行中"
                    else -> "启用中"
                },
                when { ctrl -> MaterialTheme.colorScheme.secondary; item.isRunning -> MaterialTheme.colorScheme.error; else -> MaterialTheme.colorScheme.primary }
            )
            if (showDetails && item.isInstalled) TunerBadge("服务 ${item.serviceCount} / 接收器 ${item.receiverCount}", MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (showDetails) {
            Spacer(Modifier.height(4.dp))
            Text(item.behaviorZh, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(8.dp))
        PurifyActionButton(ctrl, "undo_telemetry_${item.packageName}", "disable_telemetry_${item.packageName}", "还原启用遥测", "停止并阻断遥测", MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.tertiary, onRestore, onDisable)
    }
}

@Composable
private fun PurifyActionButton(ctrl: Boolean, undoTag: String, actTag: String, undoLbl: String, actLbl: String, c: Color, tc: Color, onR: () -> Unit, onD: () -> Unit) {
    if (ctrl) OutlinedButton(onR, Modifier.fillMaxWidth().testTag(undoTag)) { TunerIconLabel(Icons.AutoMirrored.Rounded.Undo, undoLbl) }
    else Button(onD, colors = ButtonDefaults.buttonColors(c, tc), modifier = Modifier.fillMaxWidth().testTag(actTag)) { TunerIconLabel(Icons.Rounded.Block, actLbl) }
}
