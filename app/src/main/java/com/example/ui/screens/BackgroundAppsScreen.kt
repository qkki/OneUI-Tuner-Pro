package com.example.ui.screens

import androidx.compose.foundation.*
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
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.engine.*
import com.example.ui.*
import com.example.ui.components.*

@Composable
fun BackgroundAppsScreen(
    uiState: TunerUiState, onSearchQueryChange: (String) -> Unit, onSelectFilter: (BackgroundAppFilter) -> Unit,
    onToggleRestrict: (ManagedAppState, Boolean) -> Unit, onToggleClipboard: (ManagedAppState, Boolean) -> Unit,
    onBatchRestrictClipboard: () -> Unit, onSelectNetworkMode: (ManagedAppState, AppNetworkMode) -> Unit,
    onToggleGlobalDataSaver: (Boolean) -> Unit, onForceStop: (String, String) -> Unit, modifier: Modifier = Modifier
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val q = uiState.appSearchQuery.trim().lowercase()
    val apps = remember(uiState.managedApps, q, uiState.appFilter, tab) {
        uiState.managedApps.filter { a ->
            (q.isEmpty() || a.appName.lowercase().contains(q) || a.packageName.lowercase().contains(q)) &&
                when (uiState.appFilter) {
                    BackgroundAppFilter.ALL -> true; BackgroundAppFilter.RUNNING -> a.isRunningProcess; BackgroundAppFilter.UNOPTIMIZED -> a.isIgnoringBatteryOptimization; BackgroundAppFilter.THIRD_PARTY -> !a.isSystemApp
                    BackgroundAppFilter.RESTRICTED -> when (tab) { 0 -> a.isBackgroundRestrictedByTuner; 1 -> a.isClipboardRestrictedByTuner; else -> a.isNetworkRestrictedByTuner }
                } && (tab != 2 || a.hasInternetPermission)
        }
    }
    Column(modifier.fillMaxSize()) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            listOf(Triple(Icons.Rounded.Memory, "后台管控", "tab_app_background"), Triple(Icons.Rounded.ContentPasteOff, "剪贴板 (${uiState.restrictedClipboardCount})", "tab_app_clipboard"), Triple(Icons.Rounded.WifiOff, "联网 (${uiState.restrictedNetworkCount})", "tab_app_network"))
                .forEachIndexed { idx, (ic, lb, tag) -> SegmentedButton(tab == idx, { tab = idx }, SegmentedButtonDefaults.itemShape(idx, 3), icon = { Icon(ic, null, Modifier.size(16.dp)) }, modifier = Modifier.testTag(tag)) { Text(lb, maxLines = 1) } }
        }
        OutlinedTextField(uiState.appSearchQuery, onSearchQueryChange, placeholder = { Text("搜索应用名称或包名 (如 com.tencent...)") }, leadingIcon = { Icon(Icons.Rounded.Search, "搜索") }, singleLine = true, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).testTag("background_search_input"))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BackgroundAppFilter.entries.forEach { f -> FilterChip(uiState.appFilter == f, { onSelectFilter(f) }, { Text(f.labelZh) }, modifier = Modifier.testTag("bg_filter_${f.name.lowercase()}")) }
        }
        if (tab == 1) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("禁止应用静默读取剪贴板隐私", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FilledTonalButton(onBatchRestrictClipboard, Modifier.testTag("batch_restrict_clipboard_button")) { Text("一键拦截第三方") }
        } else if (tab == 2) {
            val saver = uiState.deviceProfile?.isDataSaverEnabled == true
            Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) { Text("全局后台流量节省程序 (Data Saver)", style = MaterialTheme.typography.titleSmall); Text("当前状态：${if (saver) "已开启全局限制" else "未开启"}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    Switch(saver, onToggleGlobalDataSaver, Modifier.testTag("global_data_saver_switch"))
                }
            }
        }
        if (apps.isEmpty()) EmptyPlaceholderBox("没有匹配的应用", "尝试清空搜索条件或切换筛选标签")
        else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(apps, key = { it.packageName }, contentType = { tab }) { app ->
                when (tab) {
                    0 -> BgCard(app, { onToggleRestrict(app, it) }, { onForceStop(app.packageName, app.appName) })
                    1 -> ClipCard(app) { onToggleClipboard(app, it) }
                    else -> NetCard(app) { onSelectNetworkMode(app, it) }
                }
            }
        }
    }
}

@Composable
private fun AppHeaderRow(title: String, sub: String, tag: String? = null, desc: String = "打开系统应用详情", onOpen: () -> Unit) =
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        IconButton(onOpen, if (tag != null) Modifier.testTag(tag) else Modifier) { Icon(Icons.AutoMirrored.Rounded.OpenInNew, desc, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
    }

@Composable
private fun BgCard(app: ManagedAppState, onToggle: (Boolean) -> Unit, onStop: () -> Unit) {
    val ctx = LocalContext.current
    TunerCard(highlighted = app.isBackgroundRestrictedByTuner) {
        AppHeaderRow(app.appName, app.packageName, "app_info_${app.packageName}") { openAppDetailsSettings(ctx, app.packageName) }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
            if (app.isRunningProcess) TunerBadge("后台运行中", MaterialTheme.colorScheme.tertiary) else if (app.isStopped) TunerBadge("已彻底停止", MaterialTheme.colorScheme.secondary)
            if (app.isIgnoringBatteryOptimization) TunerBadge("未受电池优化限制", MaterialTheme.colorScheme.error)
            if (app.isSystemApp) TunerBadge("系统应用", MaterialTheme.colorScheme.primary)
            if (app.isBackgroundRestrictedByTuner) TunerBadge("已限制后台 · 可还原", MaterialTheme.colorScheme.secondary)
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (app.isBackgroundRestrictedByTuner) OutlinedButton({ onToggle(false) }, Modifier.weight(1f).testTag("unrestrict_${app.packageName}")) { Icon(Icons.AutoMirrored.Rounded.Undo, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("恢复后台允许") }
            else Button({ onToggle(true) }, Modifier.weight(1f).testTag("restrict_${app.packageName}")) { Icon(Icons.Rounded.BatteryAlert, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("限制后台活动") }
            FilledTonalButton(onStop, colors = ButtonDefaults.filledTonalButtonColors(MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.error), modifier = Modifier.testTag("forcestop_${app.packageName}")) { Icon(Icons.Rounded.PowerSettingsNew, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("强行停止") }
        }
    }
}

@Composable
private fun ClipCard(app: ManagedAppState, onToggle: (Boolean) -> Unit) = TunerCard(highlighted = app.isClipboardRestrictedByTuner) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Column(Modifier.weight(1f)) {
            Text(app.appName, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(app.packageName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(6.dp)); TunerBadge(if (app.isClipboardRestrictedByTuner) "已禁止读取剪贴板 (READ_CLIPBOARD=ignore)" else "默认允许读取剪贴板", if (app.isClipboardRestrictedByTuner) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.tertiary)
        }
        Spacer(Modifier.width(10.dp))
        if (app.isClipboardRestrictedByTuner) OutlinedButton({ onToggle(false) }, Modifier.testTag("allow_clip_${app.packageName}")) { Text("恢复允许") }
        else Button({ onToggle(true) }, Modifier.testTag("block_clip_${app.packageName}")) { Text("禁止读取") }
    }
}

@Composable
private fun NetCard(app: ManagedAppState, onSelectMode: (AppNetworkMode) -> Unit) {
    val ctx = LocalContext.current
    val accent = when (app.networkMode) { AppNetworkMode.ALLOW -> MaterialTheme.colorScheme.onSurfaceVariant; AppNetworkMode.RESTRICT_BACKGROUND -> MaterialTheme.colorScheme.secondary; AppNetworkMode.BLOCK_ALL -> MaterialTheme.colorScheme.error }
    TunerCard(highlighted = app.networkMode != AppNetworkMode.ALLOW, accentOverride = if (app.networkMode == AppNetworkMode.BLOCK_ALL) MaterialTheme.colorScheme.error.copy(alpha = 0.6f) else null) {
        AppHeaderRow(app.appName, "${app.packageName} · UID ${app.uid}", desc = "打开系统移动数据与联网设置") { openAppDetailsSettings(ctx, app.packageName) }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { TunerBadge("INTERNET", MaterialTheme.colorScheme.primary); TunerBadge(app.networkMode.badgeZh, accent) }
            TextButton({ openAppDetailsSettings(ctx, app.packageName) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) { Text("流量设置") }
        }
        Spacer(Modifier.height(8.dp))
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            listOf(Triple(AppNetworkMode.ALLOW, "允许联网", "net_allow_${app.packageName}"), Triple(AppNetworkMode.RESTRICT_BACKGROUND, "限制后台", "net_bg_${app.packageName}"), Triple(AppNetworkMode.BLOCK_ALL, "完全断网", "net_block_${app.packageName}"))
                .forEachIndexed { idx, (m, lb, tag) ->
                    SegmentedButton(app.networkMode == m, { if (app.networkMode != m) onSelectMode(m) }, SegmentedButtonDefaults.itemShape(idx, 3),
                        colors = if (m == AppNetworkMode.BLOCK_ALL) SegmentedButtonDefaults.colors(activeContainerColor = MaterialTheme.colorScheme.errorContainer, activeContentColor = MaterialTheme.colorScheme.error) else SegmentedButtonDefaults.colors(),
                        modifier = Modifier.testTag(tag)) { Text(lb, maxLines = 1) }
                }
        }
    }
}
