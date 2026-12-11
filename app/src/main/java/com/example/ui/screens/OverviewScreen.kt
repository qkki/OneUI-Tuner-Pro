package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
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
import com.example.shizuku.ShizukuStatus
import com.example.ui.TunerUiState
import com.example.ui.components.*
import kotlinx.coroutines.delay
import java.util.Locale

private val CardCorner = RoundedCornerShape(18.dp)
private val TileCorner = RoundedCornerShape(12.dp)

@Composable
fun OverviewScreen(
    uiState: TunerUiState,
    thermal: ThermalDiagnosticSnapshot,
    onRefreshThermal: () -> Unit,
    onRefreshScan: () -> Unit,
    onOpenShizukuGuide: () -> Unit,
    onEnablePowerSaver: () -> Unit,
    onUndoAll: () -> Unit,
    onSyncPreExisting: () -> Unit,
    onApplyPreset: (String) -> Unit,
    onNavigateToSettings: () -> Unit,
    onNavigateToPurifyApps: () -> Unit,
    onNavigateToPurifyAds: () -> Unit,
    onNavigateToHistory: () -> Unit,
    modifier: Modifier = Modifier
) {
    val showDetails = uiState.preferences.showDetails
    val online = uiState.shizukuStatus == ShizukuStatus.READY
    LaunchedEffect(online) {
        if (thermal.sampledAtMillis == 0L) onRefreshThermal()
        while (true) { delay(5000L); onRefreshThermal() }
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val tightHeight = maxHeight < 540.dp
        val colMod = Modifier
            .fillMaxSize()
            .then(if (tightHeight) Modifier.verticalScroll(rememberScrollState()) else Modifier)
            .padding(horizontal = 14.dp, vertical = 8.dp)

        Column(colMod, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!online) {
                OfflineOverviewContent(uiState, thermal, showDetails, onRefreshThermal, onRefreshScan, onOpenShizukuGuide)
            } else {
                OnlineOverviewContent(
                    uiState = uiState,
                    thermal = thermal,
                    showDetails = showDetails,
                    onRefreshThermal = onRefreshThermal,
                    onRefreshScan = onRefreshScan,
                    onOpenShizukuGuide = onOpenShizukuGuide,
                    onEnablePowerSaver = onEnablePowerSaver,
                    onUndoAll = onUndoAll,
                    onSyncPreExisting = onSyncPreExisting,
                    onApplyPreset = onApplyPreset,
                    onNavigateToSettings = onNavigateToSettings,
                    onNavigateToPurifyApps = onNavigateToPurifyApps,
                    onNavigateToPurifyAds = onNavigateToPurifyAds,
                    onNavigateToHistory = onNavigateToHistory
                )
            }
        }
    }
}

@Composable
private fun ColumnScope.OfflineOverviewContent(
    uiState: TunerUiState,
    thermal: ThermalDiagnosticSnapshot,
    showDetails: Boolean,
    onRefreshThermal: () -> Unit,
    onRefreshScan: () -> Unit,
    onOpenShizukuGuide: () -> Unit
) {
    val profile = uiState.deviceProfile
    Surface(shape = CardCorner, color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.48f))) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.PhoneAndroid, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(profile?.let { "${it.manufacturer.uppercase()} ${it.model}" } ?: "读取设备信息...", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(profile?.let { "${it.oneUiVersionLabel} · Android ${it.androidVersion} · ${it.cscCode}" } ?: "读取框架中", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                TunerBadge("离线只读", MaterialTheme.colorScheme.error)
            }
            AnimatedVisibility(uiState.isScanning) {
                LinearProgressIndicator(Modifier.fillMaxWidth().height(3.dp), color = MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.surfaceVariant)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onOpenShizukuGuide, modifier = Modifier.weight(1.4f).testTag("offline_connect_shizuku_button"), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)) {
                    TunerIconLabel(Icons.Rounded.VerifiedUser, "连接授权 Shizuku", 16.dp)
                }
                FilledTonalButton(onRefreshScan, enabled = !uiState.isScanning, modifier = Modifier.weight(1f).testTag("overview_rescan_button"), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)) {
                    TunerIconLabel(Icons.Rounded.Refresh, if (uiState.isScanning) "读取中" else "刷新", 16.dp)
                }
            }
        }
    }

    CompactThermalCard(thermal, showDetails, online = false, onRefreshThermal = onRefreshThermal, onAction = {})

    Surface(shape = CardCorner, color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("本机确定可读状态总览", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                TunerBadge("直读清单", MaterialTheme.colorScheme.primary)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ReadOnlyMetricTile("桌面应用", "${uiState.managedApps.size}", MaterialTheme.colorScheme.primary, Modifier.weight(1f))
                ReadOnlyMetricTile("已装预装", "${uiState.installedBloatCount}", MaterialTheme.colorScheme.tertiary, Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ReadOnlyMetricTile("已装遥测", "${uiState.activeTelemetryCount}", MaterialTheme.colorScheme.error, Modifier.weight(1f))
                ReadOnlyMetricTile("可读设置改动", "${uiState.preExistingModifiedCount}", MaterialTheme.colorScheme.secondary, Modifier.weight(1f))
            }
        }
    }

    Surface(shape = TileCorner, color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.48f), border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f))) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Lock, "离线限制说明", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                if (showDetails) "离线模式仅展示可直接读取的设备概况、电池/系统温控、已安装包及直读设置；冻结、限权、省电与撤销需连接并授权 Shizuku。" else "离线只读模式：冻结、限权与还原功能需先授权 Shizuku。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun ColumnScope.OnlineOverviewContent(
    uiState: TunerUiState,
    thermal: ThermalDiagnosticSnapshot,
    showDetails: Boolean,
    onRefreshThermal: () -> Unit,
    onRefreshScan: () -> Unit,
    onOpenShizukuGuide: () -> Unit,
    onEnablePowerSaver: () -> Unit,
    onUndoAll: () -> Unit,
    onSyncPreExisting: () -> Unit,
    onApplyPreset: (String) -> Unit,
    onNavigateToSettings: () -> Unit,
    onNavigateToPurifyApps: () -> Unit,
    onNavigateToPurifyAds: () -> Unit,
    onNavigateToHistory: () -> Unit
) {
    val profile = uiState.deviceProfile
    val activeCount = uiState.activeSnapshots.size
    val bloatActive = uiState.installedBloatCount
    val telActive = uiState.activeTelemetryCount
    val purityScore = (100 - ((bloatActive + telActive).coerceAtLeast(0) * 4).coerceAtMost(65)).coerceIn(25, 100)
    val activeSettingsCount = remember(uiState.systemSettings) { uiState.systemSettings.count { it.isActiveOrModified } }

    Surface(shape = CardCorner, color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.48f))) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.PhoneAndroid, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(profile?.let { "${it.manufacturer.uppercase()} ${it.model}" } ?: "探测设备中...", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (showDetails) {
                        Text(profile?.let { "${it.oneUiVersionLabel} · Android ${it.androidVersion} (API ${it.sdkInt})" } ?: "读取系统框架中", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        TunerBadge(profile?.let { "${it.oneUiVersionLabel} · ${it.cscCode}" } ?: "CSC --", MaterialTheme.colorScheme.primary)
                        TunerBadge("Shizuku 已连接", MaterialTheme.colorScheme.secondary, Modifier.clickable { onOpenShizukuGuide() })
                    }
                }
                Spacer(Modifier.width(8.dp))
                CompactPurityGauge(purityScore)
            }
            AnimatedVisibility(uiState.isScanning) {
                LinearProgressIndicator(Modifier.fillMaxWidth().height(3.dp), color = MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.surfaceVariant)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val spin = if (uiState.isScanning) rememberInfiniteTransition(label = "scan").animateFloat(0f, 360f, infiniteRepeatable(tween(800, easing = LinearEasing)), label = "spin") else null
                FilledTonalButton(onRefreshScan, enabled = !uiState.isScanning, modifier = Modifier.weight(1f).testTag("overview_rescan_button"), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)) {
                    Icon(Icons.Rounded.Refresh, null, Modifier.size(16.dp).graphicsLayer { rotationZ = spin?.value ?: 0f })
                    Spacer(Modifier.width(4.dp))
                    Text(if (uiState.isScanning) "扫描中" else "扫描", maxLines = 1)
                }
                Button(onEnablePowerSaver, enabled = !uiState.isScanning && !uiState.isBusy, colors = ButtonDefaults.buttonColors(MaterialTheme.colorScheme.secondary, MaterialTheme.colorScheme.onSecondary), modifier = Modifier.weight(1.1f).testTag("overview_power_saver_button"), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)) {
                    TunerIconLabel(Icons.Rounded.BatterySaver, "一键省电", 16.dp)
                }
                if (activeCount > 0) {
                    OutlinedButton(onUndoAll, enabled = !uiState.isBusy, modifier = Modifier.weight(0.95f).testTag("overview_undo_all_button"), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)) {
                        TunerIconLabel(Icons.Rounded.RestartAlt, "还原($activeCount)", 15.dp)
                    }
                } else if (uiState.preExistingModifiedCount > 0) {
                    OutlinedButton(onSyncPreExisting, enabled = !uiState.isBusy, modifier = Modifier.weight(0.95f).testTag("overview_sync_preexisting_button"), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)) {
                        TunerIconLabel(Icons.Rounded.Sync, "接管(${uiState.preExistingModifiedCount})", 15.dp)
                    }
                }
            }
        }
    }

    CompactThermalCard(thermal, showDetails, online = true, onRefreshThermal = onRefreshThermal) {
        when (it) {
            ThermalActionTarget.POWER_SAVER -> onEnablePowerSaver()
            ThermalActionTarget.BACKGROUND_APPS -> onNavigateToPurifyApps()
            ThermalActionTarget.SYSTEM_SETTINGS -> onNavigateToSettings()
            ThermalActionTarget.COMPONENTS -> onNavigateToPurifyAds()
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CompactMetricCard(Icons.Rounded.Tune, "系统 & 智管", "$activeSettingsCount/${uiState.systemSettings.size}", if (showDetails) "智管分控 ${uiState.smartManagerFeatures.size} 项" else null, MaterialTheme.colorScheme.primary, onNavigateToSettings, Modifier.weight(1f))
            CompactMetricCard(Icons.Rounded.Memory, "应用权限", "${uiState.managedApps.size}", if (showDetails) "剪贴板 ${uiState.restrictedClipboardCount} · 联网 ${uiState.restrictedNetworkCount}" else null, MaterialTheme.colorScheme.secondary, onNavigateToPurifyApps, Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CompactMetricCard(Icons.Rounded.CleaningServices, "预装 & 摇一摇", "${bloatActive + uiState.activeShakeAdRiskCount}", if (showDetails) "预装 $bloatActive · 摇一摇 ${uiState.activeShakeAdRiskCount}" else null, MaterialTheme.colorScheme.tertiary, onNavigateToPurifyAds, Modifier.weight(1f))
            CompactMetricCard(Icons.Rounded.CellTower, "遥测 & 账本", "$telActive · $activeCount", if (showDetails) "活跃遥测 $telActive · 生效快照 $activeCount" else null, MaterialTheme.colorScheme.error, onNavigateToHistory, Modifier.weight(1f))
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("一键可逆预设", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onBackground)
            TextButton(onNavigateToHistory, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp), modifier = Modifier.height(28.dp)) {
                Text("账本 ($activeCount)", style = MaterialTheme.typography.labelMedium)
            }
        }
        OneUiCatalog.presets.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { p ->
                    CompactPresetTile(p.id, p.titleZh, if (showDetails) p.subtitleZh else null, p.settingIdsAndValues.size + p.targetPackagesToDisable.size, { onApplyPreset(p.id) }, Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun CompactThermalCard(
    thermal: ThermalDiagnosticSnapshot,
    showDetails: Boolean,
    online: Boolean,
    onRefreshThermal: () -> Unit,
    onAction: (ThermalActionTarget) -> Unit
) {
    val accent = when (thermal.severity) {
        ThermalSeverity.COOL, ThermalSeverity.NORMAL -> MaterialTheme.colorScheme.secondary
        ThermalSeverity.WARM -> MaterialTheme.colorScheme.tertiary
        ThermalSeverity.HOT, ThermalSeverity.CRITICAL -> MaterialTheme.colorScheme.error
    }
    val sec = MaterialTheme.colorScheme.secondary; val ter = MaterialTheme.colorScheme.tertiary
    val barBrush = remember(sec, ter, accent) { Brush.horizontalGradient(listOf(sec, ter, accent)) }
    fun fmt(t: Float?) = if (t != null) String.format(Locale.US, "%.1f°", t) else "--"
    val (exLabel, exVal) = when {
        thermal.gpuTempC != null -> "GPU" to fmt(thermal.gpuTempC)
        thermal.skinTempC != null -> "机身" to fmt(thermal.skinTempC)
        thermal.thermalHeadroom != null -> "余量" to "${((1f - thermal.thermalHeadroom).coerceIn(0f, 1f) * 100).toInt()}%"
        else -> "温控" to thermal.thermalStatusLabelZh.substringBefore(" ")
    }
    val peakNorm = ((listOfNotNull(thermal.cpuTempC, thermal.motherboardTempC, thermal.batteryTempC).maxOrNull() ?: 30f) - 24f).div(46f).coerceIn(0.08f, 1f)

    Surface(Modifier.fillMaxWidth().testTag("thermal_monitor_card"), shape = CardCorner, color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, accent.copy(alpha = 0.45f))) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Rounded.Thermostat, "实时温度", tint = accent, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("实时温度", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    if (showDetails) {
                        Spacer(Modifier.width(6.dp))
                        Text("· ${thermal.chargeTypeLabel}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TunerBadge(thermal.severity.labelZh, accent)
                    IconButton(onRefreshThermal, Modifier.size(36.dp).testTag("thermal_refresh_button")) {
                        Icon(Icons.Rounded.Sync, "刷新温度读数", tint = accent, modifier = Modifier.size(16.dp))
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MiniThermalTile("主板", fmt(thermal.motherboardTempC), if (showDetails) (thermal.motherboardSensorSource ?: if (online) "未读到" else "需授权") else null, accent, Modifier.weight(1f))
                MiniThermalTile("CPU", fmt(thermal.cpuTempC), if (showDetails) (thermal.cpuSensorSource ?: if (online) "未读到" else "需授权") else null, MaterialTheme.colorScheme.primary, Modifier.weight(1f))
                MiniThermalTile("电池", fmt(thermal.batteryTempC), if (showDetails && thermal.batteryLevelPct >= 0) "${thermal.batteryLevelPct}%" else null, ter, Modifier.weight(1f))
                MiniThermalTile(exLabel, exVal, if (showDetails) thermal.thermalStatusLabelZh else null, accent, Modifier.weight(1f))
            }
            Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                Box(Modifier.fillMaxWidth(peakNorm).fillMaxHeight().background(barBrush))
            }
            if (showDetails) {
                thermal.heatingCauses.take(2).forEach { cause ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Info, null, tint = accent, modifier = Modifier.size(13.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(cause, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            } else {
                val primaryCause = thermal.heatingCauses.firstOrNull()
                val tip = if (online) thermal.suggestions.firstOrNull { it.actionTarget != null && it.actionLabelZh != null } else null
                if (primaryCause != null || tip != null) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(primaryCause ?: tip?.titleZh.orEmpty(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        if (tip?.actionTarget != null && tip.actionLabelZh != null) {
                            Spacer(Modifier.width(6.dp))
                            Text(tip.actionLabelZh, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.clip(TileCorner).clickable { onAction(tip.actionTarget) }.padding(horizontal = 6.dp, vertical = 2.dp).testTag("thermal_action_${tip.actionTarget.name.lowercase()}"))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniThermalTile(label: String, temp: String, detail: String?, accent: Color, modifier: Modifier = Modifier) {
    Column(modifier.background(accent.copy(alpha = 0.09f), TileCorner).padding(horizontal = 8.dp, vertical = 6.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        Text(temp, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
        if (!detail.isNullOrBlank()) Text(detail, style = MaterialTheme.typography.labelSmall, color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ReadOnlyMetricTile(title: String, value: String, accent: Color, modifier: Modifier = Modifier) {
    Row(modifier.background(accent.copy(alpha = 0.08f), TileCorner).padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = accent)
    }
}

@Composable
private fun CompactPurityGauge(score: Int) {
    val p = MaterialTheme.colorScheme.primary; val s = MaterialTheme.colorScheme.secondary; val tr = MaterialTheme.colorScheme.surfaceVariant
    val sweep = remember(p, s) { Brush.sweepGradient(listOf(p, s)) }
    Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w = 7.dp.toPx(); val arc = Size(size.width - w, size.height - w); val tl = Offset(w / 2f, w / 2f)
            drawArc(tr, 135f, 270f, false, tl, arc, style = Stroke(w, cap = StrokeCap.Round))
            drawArc(sweep, 135f, 270f * (score / 100f), false, tl, arc, style = Stroke(w, cap = StrokeCap.Round))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("$score", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            Text("纯净度", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun CompactMetricCard(icon: ImageVector, title: String, value: String, subtitle: String?, accent: Color, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.42f))) {
        Column(Modifier.padding(horizontal = 11.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(icon, title, tint = accent, modifier = Modifier.size(16.dp))
            }
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
            if (!subtitle.isNullOrBlank()) Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun CompactPresetTile(id: String, title: String, subtitle: String?, count: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(onClick = onClick, modifier = modifier.testTag("apply_$id"), shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f))) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(4.dp))
                TunerBadge("${count}项", MaterialTheme.colorScheme.primary)
            }
            if (!subtitle.isNullOrBlank()) Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.AutoFixHigh, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(4.dp))
                Text("立即应用", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
            }
        }
    }
}
