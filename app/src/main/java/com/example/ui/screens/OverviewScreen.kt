package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.engine.*
import com.example.data.registry.OneUiCatalog
import com.example.ui.TunerUiState
import com.example.ui.components.*
import kotlinx.coroutines.delay
import java.util.Locale

private val HeroShape = RoundedCornerShape(22.dp); private val TileShape = RoundedCornerShape(14.dp)

@Composable fun OverviewScreen(
    uiState: TunerUiState, thermal: ThermalDiagnosticSnapshot, onRefreshThermal: () -> Unit,
    onRefreshScan: () -> Unit, onEnablePowerSaver: () -> Unit, onUndoAll: () -> Unit,
    onSyncPreExisting: () -> Unit, onApplyPreset: (String) -> Unit, onNavigateToSettings: () -> Unit,
    onNavigateToBackground: () -> Unit, onNavigateToTelemetry: () -> Unit, onNavigateToHistory: () -> Unit, modifier: Modifier = Modifier
) {
    val profile = uiState.deviceProfile; val activeCount = uiState.activeSnapshots.size
    val bloatActive = uiState.installedBloatCount; val telActive = uiState.activeTelemetryCount
    val purityScore = (100 - ((bloatActive + telActive).coerceAtLeast(0) * 4).coerceAtMost(65)).coerceIn(25, 100)
    val activeSettingsCount = remember(uiState.systemSettings) { uiState.systemSettings.count { it.isActiveOrModified } }
    val listState = rememberLazyListState()
    LaunchedEffect(listState) { onRefreshThermal(); while (true) { delay(4000L); if (!listState.isScrollInProgress) onRefreshThermal() } }

    LazyColumn(state = listState, modifier = modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item(key = "hero", contentType = "hero") {
            Surface(shape = HeroShape, color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Rounded.PhoneAndroid, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(profile?.let { "${it.manufacturer.uppercase()} ${it.model}" } ?: "正在探测设备...", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface) }
                            Text(profile?.let { "${it.oneUiVersionLabel} · Android ${it.androidVersion} (API ${it.sdkInt})" } ?: "读取系统框架中", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { TunerBadge("CSC: ${profile?.cscCode ?: "--"}", if (profile?.isChinaRom == true) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary); TunerBadge(profile?.carrierOperatorName ?: "离线", MaterialTheme.colorScheme.tertiary) }
                        }
                        Spacer(Modifier.width(10.dp)); PurityRingGauge(purityScore)
                    }
                    AnimatedVisibility(uiState.isScanning) { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { LinearProgressIndicator(Modifier.fillMaxWidth().height(4.dp), color = MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.surfaceVariant); Text("正在深度扫描 One UI 8.5+ 设置项、权限与后台组件...", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary) } }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FilledTonalButton(onRefreshScan, enabled = !uiState.isScanning, modifier = Modifier.weight(1f).testTag("overview_rescan_button")) {
                            val spin = if (uiState.isScanning) rememberInfiniteTransition(label = "scan").animateFloat(0f, 360f, infiniteRepeatable(tween(800, easing = LinearEasing)), label = "spin") else null
                            Icon(Icons.Rounded.Refresh, null, Modifier.size(18.dp).graphicsLayer { rotationZ = spin?.value ?: 0f }); Spacer(Modifier.width(6.dp)); Text(if (uiState.isScanning) "正在扫描..." else "重新扫描")
                        }
                        Button(onEnablePowerSaver, enabled = !uiState.isScanning && !uiState.isBusy, colors = ButtonDefaults.buttonColors(MaterialTheme.colorScheme.secondary, MaterialTheme.colorScheme.onSecondary), modifier = Modifier.weight(1f).testTag("overview_power_saver_button")) { TunerIconLabel(Icons.Rounded.BatterySaver, "一键省电", 18.dp) }
                    }
                }
            }
        }
        item(key = "thermal", contentType = "thermal") { ThermalMonitorCard(thermal, onRefreshThermal) { when (it) { ThermalActionTarget.POWER_SAVER -> onEnablePowerSaver(); ThermalActionTarget.BACKGROUND_APPS -> onNavigateToBackground(); ThermalActionTarget.SYSTEM_SETTINGS -> onNavigateToSettings(); ThermalActionTarget.COMPONENTS -> onNavigateToTelemetry() } } }
        if (activeCount > 0) item(key = "undo_banner", contentType = "banner") {
            Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f), border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f))) {
                Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) { Text("当前有 $activeCount 项可逆调校生效中", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface); Text("原值已存档且支持自动锁固，可随时无损还原。", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    Spacer(Modifier.width(10.dp)); Button(onUndoAll, colors = ButtonDefaults.buttonColors(MaterialTheme.colorScheme.secondary, MaterialTheme.colorScheme.onSecondary), modifier = Modifier.testTag("overview_undo_all_button")) { TunerIconLabel(Icons.Rounded.RestartAlt, "全部还原", 18.dp) }
                }
            }
        }
        item(key = "sync_banner", contentType = "sync") { PreExistingSyncBanner(uiState.preExistingModifiedCount, "检测到 ${uiState.preExistingModifiedCount} 项重装前/系统内已生效修改", "已在各模块同步高亮标记，也可一键导入可逆还原账本统一管理。", "接管账本", "overview_sync_preexisting_button", onSyncPreExisting) }
        item(key = "metrics", contentType = "metrics") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricCard(Icons.Rounded.Tune, "系统微调 & 智管", "$activeSettingsCount/${uiState.systemSettings.size}", "智管分控 ${uiState.smartManagerFeatures.size} 项", MaterialTheme.colorScheme.primary, onNavigateToSettings, Modifier.weight(1f))
                    MetricCard(Icons.Rounded.Memory, "后台 / 剪贴板 / 联网", "${uiState.managedApps.size}", "已限剪贴板 ${uiState.restrictedClipboardCount} · 联网 ${uiState.restrictedNetworkCount}", MaterialTheme.colorScheme.secondary, onNavigateToBackground, Modifier.weight(1f))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricCard(Icons.Rounded.CleaningServices, "预装与摇一摇广告", "${bloatActive + uiState.activeShakeAdRiskCount}", "预装 $bloatActive · 摇一摇 ${uiState.activeShakeAdRiskCount}", MaterialTheme.colorScheme.tertiary, onNavigateToTelemetry, Modifier.weight(1f))
                    MetricCard(Icons.Rounded.CellTower, "运营商遥测组件", "$telActive", "已识别活跃遥测", MaterialTheme.colorScheme.error, onNavigateToTelemetry, Modifier.weight(1f))
                }
            }
        }
        item(key = "presets_hdr", contentType = "header") { Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) { Text("国行 One UI 8.5+ 可逆组合预设", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground); FilledTonalButton(onNavigateToHistory, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) { TunerIconLabel(Icons.Rounded.History, "还原账本 ($activeCount)") } } }
        items(OneUiCatalog.presets, key = { it.id }, contentType = { "preset" }) { p -> TunerCard { Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) { Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) { Icon(Icons.Rounded.AutoFixHigh, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text(p.titleZh, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface) }; TunerBadge("含 ${p.settingIdsAndValues.size + p.targetPackagesToDisable.size} 项", MaterialTheme.colorScheme.primary) }; Spacer(Modifier.height(6.dp)); Text(p.subtitleZh, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant); Spacer(Modifier.height(10.dp)); Button({ onApplyPreset(p.id) }, Modifier.fillMaxWidth().testTag("apply_${p.id}")) { Text("应用可逆预设") } } }
    }
}

@Composable private fun ThermalMonitorCard(thermal: ThermalDiagnosticSnapshot, onRefresh: () -> Unit, onAction: (ThermalActionTarget) -> Unit) {
    val accent = when (thermal.severity) { ThermalSeverity.COOL, ThermalSeverity.NORMAL -> MaterialTheme.colorScheme.secondary; ThermalSeverity.WARM -> MaterialTheme.colorScheme.tertiary; ThermalSeverity.HOT, ThermalSeverity.CRITICAL -> MaterialTheme.colorScheme.error }
    val sec = MaterialTheme.colorScheme.secondary; val ter = MaterialTheme.colorScheme.tertiary; val barBrush = remember(sec, ter, accent) { Brush.horizontalGradient(listOf(sec, ter, accent)) }
    fun fmt(t: Float?) = if (t != null) String.format(Locale.US, "%.1f°C", t) else "--"
    val (exLabel, exVal, exSub) = when { thermal.gpuTempC != null -> Triple("图形 GPU", fmt(thermal.gpuTempC), if (thermal.skinTempC != null) "机身 ${fmt(thermal.skinTempC)}" else "GPU 热区"); thermal.skinTempC != null -> Triple("机身表面", fmt(thermal.skinTempC), thermal.thermalStatusLabelZh); thermal.thermalHeadroom != null -> Triple("温控余量", "${((1f - thermal.thermalHeadroom).coerceIn(0f, 1f) * 100).toInt()}%", thermal.thermalStatusLabelZh); else -> Triple("系统温控", thermal.thermalStatusLabelZh.substringBefore(" "), "API 温控档位") }
    val peakNorm = ((listOfNotNull(thermal.cpuTempC, thermal.motherboardTempC, thermal.batteryTempC).maxOrNull() ?: 30f) - 24f).div(46f).coerceIn(0.08f, 1f)

    Surface(Modifier.fillMaxWidth().testTag("thermal_monitor_card"), shape = HeroShape, color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, accent.copy(alpha = 0.45f))) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) { Box(Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(accent.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Thermostat, "设备实时温度", tint = accent, modifier = Modifier.size(19.dp)) }; Spacer(Modifier.width(10.dp)); Column { Text("实时设备温度与发热诊断", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface); Text("${thermal.chargeTypeLabel} · 实时监测", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
                Row(verticalAlignment = Alignment.CenterVertically) { TunerBadge(thermal.severity.labelZh, accent); IconButton(onRefresh, Modifier.size(48.dp).testTag("thermal_refresh_button")) { Icon(Icons.Rounded.Sync, "刷新温度读数", tint = accent, modifier = Modifier.size(18.dp)) } }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) { ThermalTile("主板 / PCB", fmt(thermal.motherboardTempC), thermal.motherboardSensorSource ?: "需 Shizuku 读热区", accent, Modifier.weight(1f)); ThermalTile("处理器 CPU", fmt(thermal.cpuTempC), thermal.cpuSensorSource ?: "需 Shizuku 读热区", MaterialTheme.colorScheme.primary, Modifier.weight(1f)) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) { ThermalTile("电池温度", fmt(thermal.batteryTempC), if (thermal.batteryLevelPct >= 0) "${thermal.chargeTypeLabel} · ${thermal.batteryLevelPct}%" else thermal.chargeTypeLabel, ter, Modifier.weight(1f)); ThermalTile(exLabel, exVal, exSub, accent, Modifier.weight(1f)) }
            Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) { Box(Modifier.fillMaxWidth(peakNorm).fillMaxHeight().background(barBrush)) }
            Text("发热原因识别", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            thermal.heatingCauses.forEach { Row(verticalAlignment = Alignment.Top) { Icon(Icons.Rounded.Info, null, tint = accent, modifier = Modifier.padding(top = 2.dp).size(14.dp)); Spacer(Modifier.width(6.dp)); Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface) } }
            if (thermal.suggestions.isNotEmpty()) {
                Text("降温与优化建议", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                thermal.suggestions.forEach { tip -> Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), TileShape).padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) { Column(Modifier.weight(1f)) { Text(tip.titleZh, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface); Text(tip.detailZh, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }; if (tip.actionLabelZh != null && tip.actionTarget != null) { Spacer(Modifier.width(8.dp)); FilledTonalButton({ onAction(tip.actionTarget) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp), modifier = Modifier.testTag("thermal_action_${tip.actionTarget.name.lowercase()}")) { Text(tip.actionLabelZh, maxLines = 1) } } } }
            }
        }
    }
}

@Composable private fun ThermalTile(label: String, temp: String, src: String, accent: Color, modifier: Modifier = Modifier) = Column(modifier.background(accent.copy(alpha = 0.09f), TileShape).padding(horizontal = 12.dp, vertical = 9.dp)) { Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(temp, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold); Text(src, style = MaterialTheme.typography.labelSmall, color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis) }
@Composable private fun PurityRingGauge(score: Int) { val p = MaterialTheme.colorScheme.primary; val s = MaterialTheme.colorScheme.secondary; val tr = MaterialTheme.colorScheme.surfaceVariant; val sweep = remember(p, s) { Brush.sweepGradient(listOf(p, s)) }; Box(Modifier.size(84.dp), contentAlignment = Alignment.Center) { Canvas(Modifier.fillMaxSize()) { val w = 9.dp.toPx(); val arc = Size(size.width - w, size.height - w); val tl = Offset(w / 2f, w / 2f); drawArc(tr, 135f, 270f, false, tl, arc, style = Stroke(w, cap = StrokeCap.Round)); drawArc(sweep, 135f, 270f * (score / 100f), false, tl, arc, style = Stroke(w, cap = StrokeCap.Round)) }; Column(horizontalAlignment = Alignment.CenterHorizontally) { Text("$score", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold); Text("纯净度", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } } }
@Composable private fun MetricCard(icon: ImageVector, title: String, value: String, subtitle: String, accent: Color, onClick: () -> Unit, modifier: Modifier = Modifier) = Surface(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))) { Column(Modifier.padding(14.dp)) { Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) { Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant); Icon(icon, title, tint = accent, modifier = Modifier.size(18.dp)) }; Spacer(Modifier.height(6.dp)); Text(value, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold); Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
