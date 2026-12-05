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
import androidx.compose.ui.unit.dp
import com.example.data.engine.*
import com.example.data.registry.*
import com.example.ui.TunerUiState
import com.example.ui.components.*

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SystemSettingsScreen(
    uiState: TunerUiState, onSelectSubcategory: (SettingSubcategory?) -> Unit,
    onApplySetting: (SystemSettingDefinition, String) -> Unit, onRestoreSettingDefault: (SystemSettingDefinition) -> Unit,
    onToggleSmartManagerFeature: (SmartManagerFeatureState, Boolean) -> Unit, onUndoSnapshot: (Long) -> Unit, modifier: Modifier = Modifier
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val ctx = LocalContext.current
    val filtered = remember(uiState.systemSettings, uiState.selectedSettingSubcategory) { uiState.systemSettings.filter { uiState.selectedSettingSubcategory == null || it.definition.subcategory == uiState.selectedSettingSubcategory } }
    Column(modifier.fillMaxSize()) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            SegmentedButton(tab == 0, { tab = 0 }, SegmentedButtonDefaults.itemShape(0, 2), icon = { Icon(Icons.Rounded.Tune, null, Modifier.size(18.dp)) }, modifier = Modifier.testTag("tab_system_settings")) { Text("系统设置微调") }
            SegmentedButton(tab == 1, { tab = 1 }, SegmentedButtonDefaults.itemShape(1, 2), icon = { Icon(Icons.Rounded.Security, null, Modifier.size(18.dp)) }, modifier = Modifier.testTag("tab_smart_manager")) { Text("智能管理器 (${uiState.smartManagerFeatures.size})") }
        }
        if (tab == 0) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(uiState.selectedSettingSubcategory == null, { onSelectSubcategory(null) }, { Text("全部 (${uiState.systemSettings.size})") }, modifier = Modifier.testTag("settings_filter_all"))
                SettingSubcategory.entries.forEach { c -> FilterChip(uiState.selectedSettingSubcategory == c, { onSelectSubcategory(c) }, { Text(c.labelZh) }, modifier = Modifier.testTag("settings_filter_${c.name.lowercase()}")) }
            }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(filtered, key = { it.definition.id }) { st -> SystemSettingCard(st, { onApplySetting(st.definition, it) }, { st.appliedSnapshotId?.let(onUndoSnapshot) }, { onRestoreSettingDefault(st.definition) }) }
                item { Spacer(Modifier.height(12.dp)) }
            }
        } else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f), border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))) {
                    Column(Modifier.padding(14.dp)) {
                        Text("国行三星智能管理器 (Smart Manager) 独立分控", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                        Spacer(Modifier.height(4.dp)); Text("可单独启用或停用安全扫描引擎、云端策略同步、国行清理引擎、自适应休眠与增强处理，互不干扰且全程可逆。", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(10.dp))
                        FilledTonalButton({ openSamsungSmartManager(ctx) }, Modifier.testTag("open_smart_manager_button")) { Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("打开系统智能管理器") }
                    }
                }
            }
            items(uiState.smartManagerFeatures, key = { it.definition.id }) { f -> SmartManagerCard(f, { onToggleSmartManagerFeature(f, it) }, { f.appliedSnapshotId?.let(onUndoSnapshot) }) }
        }
    }
}

@Composable
private fun SmartManagerCard(f: SmartManagerFeatureState, onToggle: (Boolean) -> Unit, onUndo: () -> Unit) {
    val d = f.definition; val hasSnap = f.appliedSnapshotId != null; val isMod = hasSnap || f.isModifiedOutsideDb
    TunerCard(highlighted = isMod) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f)) { Text(d.titleZh, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface); Spacer(Modifier.height(2.dp)); Text(f.rawValueLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
            Spacer(Modifier.width(12.dp)); Switch(f.isCurrentlyEnabled, onToggle, Modifier.testTag("sm_switch_${d.id}"))
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { TunerBadge(d.controlType.labelZh, MaterialTheme.colorScheme.primary); TunerBadge(d.riskLevel.labelZh, if (d.riskLevel == ComponentRiskLevel.SAFE) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.tertiary) }
        Spacer(Modifier.height(6.dp)); Text(d.subtitleZh, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (isMod) { Spacer(Modifier.height(10.dp)); OutlinedButton({ if (hasSnap) onUndo() else onToggle(d.defaultEnabled) }, Modifier.fillMaxWidth().testTag("undo_sm_${d.id}")) { Icon(Icons.AutoMirrored.Rounded.Undo, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text(if (hasSnap) "还原此功能至修改前状态" else "恢复此功能系统默认状态") } }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SystemSettingCard(s: LiveSystemSettingState, onOpt: (String) -> Unit, onUndo: () -> Unit, onDef: () -> Unit) {
    val d = s.definition; val pre = s.isDifferentFromDefault && !s.isModifiedByUser
    TunerCard(highlighted = s.isActiveOrModified) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(d.titleZh, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f)); Spacer(Modifier.width(8.dp))
            TunerBadge(when { pre -> "本机已生效 (含重装前)"; d.supportsDirectSystemWrite -> "支持系统直写"; else -> "Shizuku / ADB" }, if (pre || d.supportsDirectSystemWrite) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.height(4.dp)); Text("${d.namespace.cliName}.${d.key} · 当前读取值: ${s.currentValue.ifBlank { "(空)" }}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(6.dp)); Text(d.descriptionZh, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant); Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { d.options.forEach { o -> FilterChip(s.currentValue == o.value, { onOpt(o.value) }, { Text(o.labelZh) }, modifier = Modifier.testTag("setting_${d.id}_${o.value}")) } }
        if (s.isModifiedByUser && s.appliedSnapshotId != null) { Spacer(Modifier.height(10.dp)); OutlinedButton(onUndo, Modifier.fillMaxWidth().testTag("undo_setting_${d.id}")) { Icon(Icons.AutoMirrored.Rounded.Undo, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("撤销修改并恢复原值") } }
        else if (s.isDifferentFromDefault) { Spacer(Modifier.height(10.dp)); OutlinedButton(onDef, Modifier.fillMaxWidth().testTag("restore_default_setting_${d.id}")) { Icon(Icons.AutoMirrored.Rounded.Undo, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("恢复系统默认 (${d.defaultFallbackValue.ifBlank { "默认" }})") } }
    }
}
