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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.engine.*
import com.example.data.registry.*
import com.example.ui.TunerUiState
import com.example.ui.components.*

@Composable
fun SystemSettingsScreen(
    uiState: TunerUiState,
    onSelectSubcategory: (SettingSubcategory?) -> Unit,
    onApplySetting: (SystemSettingDefinition, String) -> Unit,
    onRestoreSettingDefault: (SystemSettingDefinition) -> Unit,
    onToggleSmartManagerFeature: (SmartManagerFeatureState, Boolean) -> Unit,
    onUndoSnapshot: (Long) -> Unit,
    onToggleAutoLock: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val ctx = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val showDetails = uiState.preferences.showDetails
    val filtered = remember(uiState.systemSettings, uiState.selectedSettingSubcategory) {
        uiState.systemSettings.filter { uiState.selectedSettingSubcategory == null || it.definition.subcategory == uiState.selectedSettingSubcategory }
    }

    Column(modifier.fillMaxSize()) {
        TunerSegmentedTabs(
            listOf(
                Triple(Icons.Rounded.Tune, "系统微调 (${uiState.systemSettings.size})", "tab_system_settings"),
                Triple(Icons.Rounded.Security, "智能管理 (${uiState.smartManagerFeatures.size})", "tab_smart_manager")
            ),
            tab
        ) { tab = it }

        if (tab == 0) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(uiState.selectedSettingSubcategory == null, { onSelectSubcategory(null) }, { Text("全部") }, modifier = Modifier.testTag("settings_filter_all"))
                SettingSubcategory.entries.forEach { c ->
                    FilterChip(uiState.selectedSettingSubcategory == c, { onSelectSubcategory(c) }, { Text(c.labelZh) }, modifier = Modifier.testTag("settings_filter_${c.name.lowercase()}"))
                }
            }
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).animateContentSize(spring(stiffness = Spring.StiffnessMedium)),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("防重置锁固守护", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                        if (showDetails) {
                            Text("重返应用时若检测到系统/省电模式重置了已设参数，自动重新应用并锁固。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    TunerSwitch(uiState.preferences.autoLockSettings, { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onToggleAutoLock(it) }, Modifier.testTag("auto_lock_settings_switch"))
                }
            }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(filtered, key = { it.definition.id }, contentType = { "setting" }) { st ->
                    SystemSettingCard(st, showDetails, { onApplySetting(st.definition, it) }, { st.appliedSnapshotId?.let(onUndoSnapshot) }, { onRestoreSettingDefault(st.definition) })
                }
            }
        } else {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item(key = "sm_hdr", contentType = "header") {
                    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f), border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))) {
                        Column(Modifier.padding(12.dp).animateContentSize(spring(stiffness = Spring.StiffnessMedium)), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("三星智能管理器独立分控", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                                FilledTonalButton({ openSamsungSmartManager(ctx) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp), modifier = Modifier.testTag("open_smart_manager_button")) {
                                    TunerIconLabel(Icons.AutoMirrored.Rounded.OpenInNew, "打开智管", 15.dp)
                                }
                            }
                            if (showDetails) {
                                Text("可单独启用或停用安全扫描引擎、云端策略同步、国行清理引擎、自适应休眠与增强处理，互不干扰且全程可逆。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                items(uiState.smartManagerFeatures, key = { it.definition.id }, contentType = { "smart" }) { f ->
                    SmartManagerCard(f, showDetails, { onToggleSmartManagerFeature(f, it) }, { f.appliedSnapshotId?.let(onUndoSnapshot) })
                }
            }
        }
    }
}

@Composable
private fun SmartManagerCard(f: SmartManagerFeatureState, showDetails: Boolean, onToggle: (Boolean) -> Unit, onUndo: () -> Unit) {
    val d = f.definition; val hasSnap = f.appliedSnapshotId != null; val isMod = hasSnap || f.isModifiedOutsideDb
    val haptic = LocalHapticFeedback.current
    TunerCard(highlighted = isMod, modifier = Modifier.animateContentSize(spring(stiffness = Spring.StiffnessMedium))) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f)) {
                Text(d.titleZh, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(f.rawValueLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.width(10.dp))
            TunerSwitch(f.isCurrentlyEnabled, { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onToggle(it) }, Modifier.testTag("sm_switch_${d.id}"), enabled = f.isInstalledOrSupported || hasSnap)
        }
        if (showDetails) {
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TunerBadge(d.controlType.labelZh, MaterialTheme.colorScheme.primary)
                TunerBadge(d.riskLevel.labelZh, if (d.riskLevel == ComponentRiskLevel.SAFE) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.tertiary)
            }
            Spacer(Modifier.height(6.dp))
            Text(d.subtitleZh, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (isMod) {
            Spacer(Modifier.height(8.dp))
            OutlinedButton({ haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); if (hasSnap) onUndo() else onToggle(d.defaultEnabled) }, Modifier.fillMaxWidth().testTag("undo_sm_${d.id}")) {
                TunerIconLabel(Icons.AutoMirrored.Rounded.Undo, "还原系统初始状态")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SystemSettingCard(s: LiveSystemSettingState, showDetails: Boolean, onOpt: (String) -> Unit, onUndo: () -> Unit, onDef: () -> Unit) {
    val d = s.definition; val pre = s.isDifferentFromDefault && !s.isModifiedByUser
    val haptic = LocalHapticFeedback.current
    val defLabel = remember(d.id, d.defaultFallbackValue) {
        d.options.firstOrNull { it.value == d.defaultFallbackValue }?.labelZh ?: d.defaultFallbackValue.ifBlank { "初始默认" }
    }
    TunerCard(highlighted = s.isActiveOrModified, modifier = Modifier.animateContentSize(spring(stiffness = Spring.StiffnessMedium))) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(d.titleZh, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.width(8.dp))
            TunerBadge(
                when {
                    pre -> "本机已生效"
                    d.supportsDirectSystemWrite -> "免调试直写"
                    else -> "Shizuku"
                },
                if (pre || d.supportsDirectSystemWrite) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary
            )
        }
        if (showDetails) {
            Spacer(Modifier.height(4.dp))
            Text("${d.namespace.cliName}.${d.key} · 当前读取值: ${s.currentValue.ifBlank { "(空)" }}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(4.dp))
            Text(d.descriptionZh, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            d.options.forEach { o ->
                FilterChip(s.currentValue == o.value, { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onOpt(o.value) }, { Text(o.labelZh) }, modifier = Modifier.testTag("setting_${d.id}_${o.value}"))
            }
        }
        if (s.isModifiedByUser && s.appliedSnapshotId != null) {
            Spacer(Modifier.height(6.dp))
            OutlinedButton({ haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onUndo() }, Modifier.fillMaxWidth().testTag("undo_setting_${d.id}")) {
                TunerIconLabel(Icons.AutoMirrored.Rounded.Undo, "还原系统初始 ($defLabel)")
            }
        } else if (s.isDifferentFromDefault) {
            Spacer(Modifier.height(6.dp))
            OutlinedButton({ haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onDef() }, Modifier.fillMaxWidth().testTag("restore_default_setting_${d.id}")) {
                TunerIconLabel(Icons.AutoMirrored.Rounded.Undo, "还原系统初始 ($defLabel)")
            }
        }
    }
}
