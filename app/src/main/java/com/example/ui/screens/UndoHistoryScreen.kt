package com.example.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.unit.dp
import com.example.data.local.*
import com.example.ui.TunerUiState
import com.example.ui.components.*
import java.text.SimpleDateFormat
import java.util.*

private val ledgerFmt = ThreadLocal.withInitial { SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA) }

@Composable
fun UndoHistoryScreen(uiState: TunerUiState, onUndoSnapshot: (Long) -> Unit, onRedoSnapshot: (Long) -> Unit, onUndoAll: () -> Unit, onSyncPreExisting: () -> Unit, onExportScript: () -> Unit, onClearUndone: () -> Unit, modifier: Modifier = Modifier) {
    val activeCount = uiState.activeSnapshots.size; val undoneCount = remember(uiState.allSnapshots) { uiState.allSnapshots.count { it.status == OperationStatus.UNDONE } }
    Column(modifier.fillMaxSize()) {
        TunerCard(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column { Text("全操作可逆审计账本", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface); Text("生效中 $activeCount 项 · 已还原 $undoneCount 项", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (undoneCount > 0) TextButton(onClearUndone, Modifier.testTag("clear_undone_button")) { TunerIconLabel(Icons.Rounded.DeleteSweep, "清理已还原") }
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onUndoAll, enabled = activeCount > 0, colors = ButtonDefaults.buttonColors(MaterialTheme.colorScheme.secondary, MaterialTheme.colorScheme.onSecondary), modifier = Modifier.weight(1f).testTag("history_undo_all_button")) { TunerIconLabel(Icons.Rounded.RestartAlt, "一键全部还原") }
                FilledTonalButton(onExportScript, Modifier.weight(1f).testTag("export_undo_script_button")) { TunerIconLabel(Icons.Rounded.Code, "导出还原脚本") }
            }
        }
        PreExistingSyncBanner(uiState.preExistingModifiedCount, "检测到 ${uiState.preExistingModifiedCount} 项重装前或外部调校", "一键接管后可在本页还原或导出完整还原脚本", "同步接管", "history_sync_preexisting_button", onSyncPreExisting, Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        if (uiState.allSnapshots.isEmpty()) EmptyPlaceholderBox("暂无调校快照记录", "你在系统微调、后台管控或预装/遥测模块执行的每一步改动都会在此保存原值与逆向指令。", Icons.Rounded.History)
        else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(uiState.allSnapshots, key = { it.id }, contentType = { "snapshot" }) { s -> SnapshotCard(s, { onUndoSnapshot(s.id) }, { onRedoSnapshot(s.id) }) }
            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun SnapshotCard(s: OperationSnapshotEntity, onUndo: () -> Unit, onRedo: () -> Unit) {
    val ctx = LocalContext.current; val isApp = s.status == OperationStatus.APPLIED; val time = remember(s.updatedAtMillis) { ledgerFmt.get()?.format(Date(s.updatedAtMillis)) ?: "" }
    TunerCard(highlighted = isApp) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(s.title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface); Text("${s.targetIdentifier} · $time", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            TunerBadge(s.status.labelZh, if (isApp) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(8.dp))
        Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)) {
            Column(Modifier.padding(10.dp)) {
                Text("原值: ${s.previousValue}  ->  目标值: ${s.appliedValue}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.height(4.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("还原指令: ${s.undoCommand}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                    IconButton({ copyTextToClipboard(ctx, "还原指令", s.undoCommand) }, Modifier.size(32.dp)) { Icon(Icons.Rounded.ContentCopy, "复制还原指令", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp)) }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("${s.category.labelZh} · ${s.executionMode.labelZh}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (isApp) OutlinedButton(onUndo, Modifier.testTag("undo_snapshot_${s.id}")) { TunerIconLabel(Icons.AutoMirrored.Rounded.Undo, "撤销此操作") }
            else FilledTonalButton(onRedo, Modifier.testTag("redo_snapshot_${s.id}")) { TunerIconLabel(Icons.AutoMirrored.Rounded.Redo, "重新应用") }
        }
    }
}
