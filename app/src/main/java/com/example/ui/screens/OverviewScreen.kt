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
import androidx.compose.ui.draw.rotate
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

@Composable
fun OverviewScreen(
    uiState: TunerUiState, thermal: ThermalDiagnosticSnapshot, onRefreshThermal: () -> Unit,
    onRefreshScan: () -> Unit, onEnablePowerSaver: () -> Unit, onUndoAll: () -> Unit,
    onSyncPreExisting: () -> Unit, onApplyPreset: (String) -> Unit, onNavigateToSettings: () -> Unit,
    onNavigateToBackground: () -> Unit, onNavigateToTelemetry: () -> Unit, onNavigateToHistory: () -> Unit, modifier: Modifier = Modifier
) {
    val profile = uiState.deviceProfile; val activeCount = uiState.activeSnapshots.size
    val bloatActive = uiState.installedBloatCount; val telActive = uiState.activeTelemetryCount
    val purityScore = (100 - ((bloatActive + telActive).coerceAtLeast(0) * 4).coerceAtMost(65)).coerceIn(25, 100)
    val activeSettingsCount = remember(uiState.systemSettings) { uiState.systemSettings.count { it.isActiveOrModified } }

    LaunchedEffect(Unit) {
        onRefreshThermal()
        while (true) {
            delay(2500L)
            onRefreshThermal()
        }
    }

    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f))) {
                Column(Modifier.padding(18.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Rounded.PhoneAndroid, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(profile?.let { "${it.manufacturer.uppercase()} ${it.model}" } ?: "正在探测设备...", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface) }
                            Spacer(Modifier.height(4.dp)); Text(profile?.let { "${it.oneUiVersionLabel} · Android ${it.androidVersion} (API ${it.sdkInt})" } ?: "读取系统框架中", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.height(6.dp)); Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { TunerBadge("CSC: ${profile?.cscCode ?: "--"}", if (profile?.isChinaRom == true) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary); TunerBadge(profile?.carrierOperatorName ?: "离线", MaterialTheme.colorScheme.tertiary) }
                        }
                        Spacer(Modifier.width(12.dp)); PurityRingGauge(purityScore)
                    }
                    AnimatedVisibility(uiState.isScanning) { Column(Modifier.padding(top = 12.dp)) { LinearProgressIndicator(Modifier.fillMaxWidth().height(4.dp), color = MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.surfaceVariant); Spacer(Modifier.height(6.dp)); Text("正在深度扫描 One UI 8.5+ 设置项、权限与后台组件...", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary) } }
                    Spacer(Modifier.height(14.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FilledTonalButton(onRefreshScan, enabled = !uiState.isScanning, modifier = Modifier.weight(1f).testTag("overview_rescan_button")) {
                            val rot = if (uiState.isScanning) rememberInfiniteTransition(label = "scan").animateFloat(0f, 360f, infiniteRepeatable(tween(800, easing = LinearEasing)), label = "spin").value else 0f
                            Icon(Icons.Rounded.Refresh, null, Modifier.size(18.dp).rotate(rot)); Spacer(Modifier.width(6.dp)); Text(if (uiState.isScanning) "正在扫描..." else "重新扫描")
                        }
                        Button(onEnablePowerSaver, enabled = !uiState.isScanning && !uiState.isBusy, colors = ButtonDefaults.buttonColors(MaterialTheme.colorScheme.secondary, MaterialTheme.colorScheme.onSecondary), modifier = Modifier.weight(1f).testTag("overview_power_saver_button")) { TunerIconLabel(Icons.Rounded.BatterySaver, "一键省电", 18.dp) }
                    }
                }
            }
        }
        item {
            ThermalMonitorCard(
                thermal = thermal,
                onRefresh = onRefreshThermal,
                onAction = { target ->
                    when (target) {
                        ThermalActionTarget.POWER_SAVER -> onEnablePowerSaver()
                        ThermalActionTarget.BACKGROUND_APPS -> onNavigateToBackground()
                        ThermalActionTarget.SYSTEM_SETTINGS -> onNavigateToSettings()
                        ThermalActionTarget.COMPONENTS -> onNavigateToTelemetry()
                    }
                }
            )
        }
        if (activeCount > 0) item {
            Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f), border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f))) {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) { Text("当前有 $activeCount 项可逆调校生效中", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface); Text("所有原值已安全存档，可随时无损还原系统初始状态。", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    Spacer(Modifier.width(10.dp)); Button(onUndoAll, colors = ButtonDefaults.buttonColors(MaterialTheme.colorScheme.secondary, MaterialTheme.colorScheme.onSecondary), modifier = Modifier.testTag("overview_undo_all_button")) { TunerIconLabel(Icons.Rounded.RestartAlt, "全部还原", 18.dp) }
                }
            }
        }
        item { PreExistingSyncBanner(uiState.preExistingModifiedCount, "检测到 ${uiState.preExistingModifiedCount} 项重装前/系统内已生效修改", "已在各模块同步高亮标记，也可一键导入可逆还原账本统一管理。", "接管账本", "overview_sync_preexisting_button", onSyncPreExisting) }
        item {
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
        item {
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("国行 One UI 8.5+ 可逆组合预设", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
                FilledTonalButton(onNavigateToHistory, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) { TunerIconLabel(Icons.Rounded.History, "还原账本 ($activeCount)") }
            }
        }
        items(OneUiCatalog.presets, key = { it.id }) { p ->
            TunerCard {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) { Icon(Icons.Rounded.AutoFixHigh, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text(p.titleZh, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface) }
                    TunerBadge("含 ${p.settingIdsAndValues.size + p.targetPackagesToDisable.size} 项", MaterialTheme.colorScheme.primary)
                }
                Spacer(Modifier.height(6.dp)); Text(p.subtitleZh, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(12.dp)); Button({ onApplyPreset(p.id) }, Modifier.fillMaxWidth().testTag("apply_${p.id}")) { Text("应用可逆预设") }
            }
        }
    }
}

@Composable
private fun ThermalMonitorCard(thermal: ThermalDiagnosticSnapshot, onRefresh: () -> Unit, onAction: (ThermalActionTarget) -> Unit) {
    val accent = when (thermal.severity) {
        ThermalSeverity.COOL, ThermalSeverity.NORMAL -> MaterialTheme.colorScheme.secondary
        ThermalSeverity.WARM -> MaterialTheme.colorScheme.tertiary
        ThermalSeverity.HOT, ThermalSeverity.CRITICAL -> MaterialTheme.colorScheme.error
    }
    fun fmt(t: Float?) = if (t != null) String.format(Locale.US, "%.1f°C", t) else "--"
    val extraTileLabel: String; val extraTileValue: String; val extraTileSub: String
    when {
        thermal.gpuTempC != null -> { extraTileLabel = "图形 GPU"; extraTileValue = fmt(thermal.gpuTempC); extraTileSub = if (thermal.skinTempC != null) "机身 ${fmt(thermal.skinTempC)}" else "实时 GPU 热区" }
        thermal.skinTempC != null -> { extraTileLabel = "机身表面"; extraTileValue = fmt(thermal.skinTempC); extraTileSub = thermal.thermalStatusLabelZh }
        thermal.thermalHeadroom != null -> { extraTileLabel = "温控余量"; extraTileValue = "${((1f - thermal.thermalHeadroom).coerceIn(0f, 1f) * 100).toInt()}%"; extraTileSub = thermal.thermalStatusLabelZh }
        else -> { extraTileLabel = "系统温控"; extraTileValue = thermal.thermalStatusLabelZh.substringBefore(" "); extraTileSub = "API 温控档位" }
    }
    val peakNorm = ((listOfNotNull(thermal.cpuTempC, thermal.motherboardTempC, thermal.batteryTempC).maxOrNull() ?: 30f) - 24f).div(46f).coerceIn(0.08f, 1f)

    Surface(
        modifier = Modifier.fillMaxWidth().testTag("thermal_monitor_card"),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f))
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(accent.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Thermostat, "设备实时温度", tint = accent, modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text("实时设备温度与发热诊断", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                        Text(if (thermal.isCharging) "${thermal.chargeTypeLabel}中 · 实时监测" else "${thermal.chargeTypeLabel} · 实时监测", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TunerBadge(thermal.severity.labelZh, accent)
                    IconButton(onClick = onRefresh, modifier = Modifier.size(48.dp).testTag("thermal_refresh_button")) {
                        Icon(Icons.Rounded.Sync, "刷新温度读数", tint = accent, modifier = Modifier.size(18.dp))
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThermalSensorTile("主板 / PCB", fmt(thermal.motherboardTempC), thermal.motherboardSensorSource ?: "需 Shizuku 读热区", accent, Modifier.weight(1f))
                    ThermalSensorTile("处理器 CPU", fmt(thermal.cpuTempC), thermal.cpuSensorSource ?: "需 Shizuku 读热区", MaterialTheme.colorScheme.primary, Modifier.weight(1f))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThermalSensorTile("电池温度", fmt(thermal.batteryTempC), if (thermal.batteryLevelPct >= 0) "${thermal.chargeTypeLabel} · ${thermal.batteryLevelPct}%" else thermal.chargeTypeLabel, MaterialTheme.colorScheme.tertiary, Modifier.weight(1f))
                    ThermalSensorTile(extraTileLabel, extraTileValue, extraTileSub, accent, Modifier.weight(1f))
                }
            }

            Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                Box(Modifier.fillMaxWidth(peakNorm).fillMaxHeight().background(Brush.horizontalGradient(listOf(MaterialTheme.colorScheme.secondary, MaterialTheme.colorScheme.tertiary, accent))))
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("发热原因识别", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                thermal.heatingCauses.forEach { cause ->
                    Row(verticalAlignment = Alignment.Top) {
                        Icon(Icons.Rounded.Info, null, tint = accent, modifier = Modifier.padding(top = 2.dp).size(15.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(cause, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                    }
                }
            }

            if (thermal.suggestions.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("降温与优化建议", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    thermal.suggestions.forEach { tip ->
                        Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Column(Modifier.weight(1f)) {
                                    Text(tip.titleZh, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
                                    Text(tip.detailZh, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (tip.actionLabelZh != null && tip.actionTarget != null) {
                                    Spacer(Modifier.width(8.dp))
                                    FilledTonalButton(
                                        onClick = { onAction(tip.actionTarget) },
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                        modifier = Modifier.testTag("thermal_action_${tip.actionTarget.name.lowercase()}")
                                    ) { Text(tip.actionLabelZh, maxLines = 1) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ThermalSensorTile(label: String, tempText: String, source: String, accent: Color, modifier: Modifier = Modifier) {
    Surface(modifier = modifier, shape = RoundedCornerShape(14.dp), color = accent.copy(alpha = 0.09f)) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            Text(tempText, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold)
            Text(source, style = MaterialTheme.typography.labelSmall, color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun PurityRingGauge(score: Int) {
    val p = MaterialTheme.colorScheme.primary; val s = MaterialTheme.colorScheme.secondary; val tr = MaterialTheme.colorScheme.surfaceVariant
    Box(Modifier.size(86.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) { val w = 9.dp.toPx(); val arc = Size(size.width - w, size.height - w); val tl = Offset(w / 2f, w / 2f); drawArc(tr, 135f, 270f, false, tl, arc, style = Stroke(w, cap = StrokeCap.Round)); drawArc(Brush.sweepGradient(listOf(p, s)), 135f, 270f * (score / 100f), false, tl, arc, style = Stroke(w, cap = StrokeCap.Round)) }
        Column(horizontalAlignment = Alignment.CenterHorizontally) { Text("$score", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold); Text("纯净度", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun MetricCard(icon: ImageVector, title: String, value: String, subtitle: String, accent: Color, onClick: () -> Unit, modifier: Modifier = Modifier) =
    Surface(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))) {
        Column(Modifier.padding(14.dp)) { Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) { Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant); Icon(icon, title, tint = accent, modifier = Modifier.size(18.dp)) }; Spacer(Modifier.height(8.dp)); Text(value, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold); Spacer(Modifier.height(2.dp)); Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
