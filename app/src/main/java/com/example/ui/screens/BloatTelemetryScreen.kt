package com.example.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.engine.*
import com.example.data.registry.ComponentRiskLevel
import com.example.ui.TunerUiState
import com.example.ui.components.*

@Composable
fun BloatTelemetryScreen(
    uiState: TunerUiState, onSearchChange: (String) -> Unit, onToggleOnlyInstalled: (Boolean) -> Unit,
    onDisableBloatware: (DetectedBloatwareState) -> Unit, onDisableTelemetry: (DetectedTelemetryState) -> Unit,
    onRestorePackageComponent: (String, String) -> Unit, onDisableShakeAd: (DetectedShakeAdAppState) -> Unit,
    onRestoreShakeAd: (DetectedShakeAdAppState) -> Unit, onUndoSnapshot: (Long) -> Unit,
    onBatchDisableSafeBloat: () -> Unit, onBatchDisableSafeTelemetry: () -> Unit, onBatchDisableShakeAds: () -> Unit, modifier: Modifier = Modifier
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val q = uiState.componentSearchQuery.trim().lowercase(); val onlyInst = uiState.preferences.onlyShowInstalled
    val bloat = remember(uiState.bloatwareItems, onlyInst, q) { uiState.bloatwareItems.filter { (!onlyInst || it.isInstalled || it.appliedSnapshotId != null) && (q.isEmpty() || it.titleZh.lowercase().contains(q) || it.packageName.lowercase().contains(q)) } }
    val tel = remember(uiState.telemetryItems, onlyInst, q) { uiState.telemetryItems.filter { (!onlyInst || it.isInstalled || it.appliedSnapshotId != null) && (q.isEmpty() || it.titleZh.lowercase().contains(q) || it.packageName.lowercase().contains(q) || it.carrierOrSourceZh.lowercase().contains(q)) } }
    val shake = remember(uiState.shakeAdApps, q) { uiState.shakeAdApps.filter { q.isEmpty() || it.appName.lowercase().contains(q) || it.packageName.lowercase().contains(q) || it.detectedSdks.any { s -> s.lowercase().contains(q) } } }

    Column(modifier.fillMaxSize()) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            listOf(Triple(Icons.Rounded.CleaningServices, "预装 (${uiState.installedBloatCount})", "tab_bloatware_ads"), Triple(Icons.Rounded.CellTower, "遥测 (${uiState.activeTelemetryCount})", "tab_carrier_telemetry"), Triple(Icons.Rounded.ScreenRotation, "摇一摇 (${uiState.activeShakeAdRiskCount})", "tab_shake_ads"))
                .forEachIndexed { idx, (ic, lb, tag) -> SegmentedButton(tab == idx, { tab = idx }, SegmentedButtonDefaults.itemShape(idx, 3), icon = { Icon(ic, null, Modifier.size(16.dp)) }, modifier = Modifier.testTag(tag)) { Text(lb, maxLines = 1) } }
        }
        OutlinedTextField(uiState.componentSearchQuery, onSearchChange, placeholder = { Text("按应用名、广告SDK、运营商或包名过滤") }, leadingIcon = { Icon(Icons.Rounded.Search, "搜索") }, singleLine = true, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("component_search_input"))
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            if (tab != 2) Row(Modifier.weight(1f).padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) { Switch(onlyInst, onToggleOnlyInstalled, Modifier.testTag("only_installed_switch")); Spacer(Modifier.width(8.dp)); Text("仅显示本机已安装", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            else Text("已检测 ${shake.size} 款传感器/广告SDK应用", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f).padding(end = 8.dp))
            FilledTonalButton(when (tab) { 0 -> onBatchDisableSafeBloat; 1 -> onBatchDisableSafeTelemetry; else -> onBatchDisableShakeAds }, Modifier.testTag("batch_disable_safe_button")) {
                Icon(Icons.Rounded.FlashOn, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text(if (tab == 2) "一键阻断高风险" else "一键停用安全项")
            }
        }
        when (tab) {
            0 -> if (bloat.isEmpty()) EmptyPlaceholderBox("未发现匹配的预装或广告组件", "可关闭“仅显示本机已安装”查看完整的国行 One UI 8.5 组件知识库")
            else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { items(bloat, key = { it.packageName }) { i -> BloatCard(i, { onDisableBloatware(i) }) { i.appliedSnapshotId?.let(onUndoSnapshot) ?: onRestorePackageComponent(i.packageName, i.installedAppLabel ?: i.titleZh) } } }
            1 -> if (tel.isEmpty()) EmptyPlaceholderBox("未检测到匹配的运营商或诊断遥测组件", "可关闭“仅显示本机已安装”查看全量中国移动/联通/电信与三星遥测清单")
            else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { items(tel, key = { it.packageName }) { i -> TelCard(i, { onDisableTelemetry(i) }) { i.appliedSnapshotId?.let(onUndoSnapshot) ?: onRestorePackageComponent(i.packageName, i.titleZh) } } }
            else -> if (shake.isEmpty()) EmptyPlaceholderBox("未检测到含摇一摇开屏广告特征的第三方应用", "系统将自动扫描第三方应用的穿山甲/优量汇/倍孜/快手联盟 SDK 组件与传感器权限")
            else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { items(shake, key = { it.packageName }) { a -> ShakeCard(a, { onDisableShakeAd(a) }) { a.appliedSnapshotId?.let(onUndoSnapshot) ?: onRestoreShakeAd(a) } } }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShakeCard(app: DetectedShakeAdAppState, onDisable: () -> Unit, onRestore: () -> Unit) {
    val ctx = LocalContext.current
    val tierColor = when { app.isDisabledByTuner -> MaterialTheme.colorScheme.secondary; app.riskTier == ShakeAdRiskTier.HIGH -> MaterialTheme.colorScheme.error; app.riskTier == ShakeAdRiskTier.MEDIUM -> MaterialTheme.colorScheme.tertiary; else -> MaterialTheme.colorScheme.primary }
    TunerCard(accentOverride = tierColor.copy(alpha = 0.55f)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f)) { Text(app.appName, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface); Text(app.packageName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
            IconButton({ openAppDetailsSettings(ctx, app.packageName) }) { Icon(Icons.AutoMirrored.Rounded.OpenInNew, "打开应用详情管理权限", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Spacer(Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            TunerBadge(if (app.isDisabledByTuner) "已阻断摇一摇 · 可还原" else app.riskTier.labelZh, tierColor)
            app.detectedSdks.forEach { TunerBadge(it, MaterialTheme.colorScheme.tertiary) }; app.detectedSensorPermissions.forEach { TunerBadge(it, MaterialTheme.colorScheme.primary) }
        }
        if (app.matchedAdComponents.isNotEmpty()) { Spacer(Modifier.height(8.dp)); Text("已定位 ${app.matchedAdComponents.size} 个开屏/摇一摇广告组件，可同时禁用传感器触发与广告组件。", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Spacer(Modifier.height(10.dp)); ActBtn(app.isDisabledByTuner, "undo_shake_${app.packageName}", "disable_shake_${app.packageName}", "还原摇一摇传感器与广告组件", "禁用摇一摇广告行为 (可逆)", MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.error, onRestore, onDisable)
    }
}

@Composable
private fun BloatCard(item: DetectedBloatwareState, onDisable: () -> Unit, onRestore: () -> Unit) {
    val ctx = LocalContext.current
    TunerCard(highlighted = item.isControlledOrDisabled) {
        CompHeader(item.installedAppLabel?.let { "$it · ${item.titleZh}" } ?: item.titleZh, item.packageName, "复制 ADB 停用指令") { copyTextToClipboard(ctx, "停用指令", "am force-stop ${item.packageName} && pm disable-user --user 0 ${item.packageName}") }
        Spacer(Modifier.height(6.dp)); Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { TunerBadge(item.category.labelZh, MaterialTheme.colorScheme.primary); TunerBadge(item.riskLevel.labelZh, if (item.riskLevel == ComponentRiskLevel.SAFE) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.tertiary); TunerBadge(item.componentCountLabel, MaterialTheme.colorScheme.onSurfaceVariant) }
        Spacer(Modifier.height(8.dp)); Text(item.descriptionZh, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(10.dp)); ActBtn(item.isControlledOrDisabled, "undo_bloat_${item.packageName}", "disable_bloat_${item.packageName}", "恢复启用组件 (pm enable)", if (item.isInstalled) "终止并冻结组件 (可逆)" else "预置可逆停用规则", MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.error, onRestore, onDisable)
    }
}

@Composable
private fun TelCard(item: DetectedTelemetryState, onDisable: () -> Unit, onRestore: () -> Unit) {
    val ctx = LocalContext.current; val ctrl = item.isControlledOrDisabled
    TunerCard(accentOverride = when { ctrl -> MaterialTheme.colorScheme.secondary.copy(alpha = 0.6f); item.isRunning -> MaterialTheme.colorScheme.error.copy(alpha = 0.55f); else -> null }) {
        CompHeader(item.titleZh, item.packageName, "复制遥测停用指令") { copyTextToClipboard(ctx, "遥测停止指令", "am force-stop ${item.packageName} && pm disable-user --user 0 ${item.packageName}") }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TunerBadge(item.carrierOrSourceZh, MaterialTheme.colorScheme.tertiary)
            TunerBadge(when { item.appliedSnapshotId != null -> "已停用 · 可还原"; !item.isInstalled -> "未安装"; !item.isEnabled -> "本机已冻结 · 可还原"; item.isRunning -> "活跃运行中"; else -> "已安装启用" }, when { ctrl -> MaterialTheme.colorScheme.secondary; item.isRunning -> MaterialTheme.colorScheme.error; else -> MaterialTheme.colorScheme.primary })
            if (item.isInstalled) TunerBadge("服务 ${item.serviceCount} / 接收器 ${item.receiverCount}", MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(8.dp)); Text(item.behaviorZh, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(10.dp)); ActBtn(ctrl, "undo_telemetry_${item.packageName}", "disable_telemetry_${item.packageName}", "还原启用该遥测组件", "立即停止并阻断遥测 (可逆)", MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.tertiary, onRestore, onDisable)
    }
}

@Composable
private fun CompHeader(title: String, pkg: String, desc: String, onCopy: () -> Unit) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
    Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis); Text(pkg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
    IconButton(onCopy) { Icon(Icons.Rounded.ContentCopy, desc, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp)) }
}

@Composable
private fun ActBtn(ctrl: Boolean, undoTag: String, actTag: String, undoLbl: String, actLbl: String, c: Color, tc: Color, onR: () -> Unit, onD: () -> Unit) {
    if (ctrl) OutlinedButton(onR, Modifier.fillMaxWidth().testTag(undoTag)) { Icon(Icons.AutoMirrored.Rounded.Undo, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text(undoLbl) }
    else Button(onD, colors = ButtonDefaults.buttonColors(c, tc), modifier = Modifier.fillMaxWidth().testTag(actTag)) { Icon(Icons.Rounded.Block, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text(actLbl) }
}
