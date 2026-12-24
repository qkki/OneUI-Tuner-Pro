package com.example.ui.components

import android.content.*
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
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
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.engine.OperationActionOutcome
import com.example.data.engine.RestoreProgressState
import com.example.data.local.ThemeModePreference
import com.example.shizuku.ShizukuBridge

private val BadgeShape = RoundedCornerShape(8.dp); private val CardShape = RoundedCornerShape(18.dp); private val BannerShape = RoundedCornerShape(16.dp); private val FieldShape = RoundedCornerShape(14.dp)

fun copyTextToClipboard(context: Context, label: String, text: String) { (context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager)?.setPrimaryClip(ClipData.newPlainText(label, text)); Toast.makeText(context, "已复制：$label", Toast.LENGTH_SHORT).show() }
fun openAppDetailsSettings(context: Context, pkg: String) = runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", pkg, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
fun openWriteSettingsPermission(context: Context) = runCatching { context.startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.fromParts("package", context.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
fun openDeveloperOptions(context: Context) { runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } } }
fun openShizukuApp(context: Context) { val i = ShizukuBridge.SHIZUKU_PACKAGES.firstNotNullOfOrNull { context.packageManager.getLaunchIntentForPackage(it) }?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); if (i != null) runCatching { context.startActivity(i) }.onFailure { Toast.makeText(context, "无法启动 Shizuku 应用", Toast.LENGTH_SHORT).show() } else Toast.makeText(context, "本机未检测到 Shizuku，请先安装后再打开", Toast.LENGTH_SHORT).show() }

fun openSamsungSmartManager(context: Context) {
    val pm = context.packageManager
    val list = buildList {
        add(Intent("com.samsung.android.sm.ACTION_DASHBOARD")); add(Intent("com.samsung.android.sm.ACTION_OPEN_SMART_MANAGER"))
        listOf("com.samsung.android.lool" to "com.samsung.android.sm.ui.cstyleboard.SmartManagerDashBoardActivity", "com.samsung.android.lool" to "com.samsung.android.sm.ui.SmartManagerMainActivity", "com.samsung.android.lool" to "com.samsung.android.sm.score.ui.ScoreBoardActivity", "com.samsung.android.sm_cn" to "com.samsung.android.sm.ui.cstyleboard.SmartManagerDashBoardActivity", "com.samsung.android.sm_cn" to "com.samsung.android.sm.ui.SmartManagerMainActivity", "com.android.settings" to "com.android.settings.Settings\$DeviceCareSettingsActivity").forEach { (p, c) -> add(Intent().setComponent(ComponentName(p, c))) }
        pm.getLaunchIntentForPackage("com.samsung.android.lool")?.let(::add); pm.getLaunchIntentForPackage("com.samsung.android.sm_cn")?.let(::add)
    }
    for (i in list) { i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); if (runCatching { context.startActivity(i); true }.getOrDefault(false)) return }
    Toast.makeText(context, "系统未暴露智能管理器直达入口（或主包已停用），已为您跳转系统设置", Toast.LENGTH_LONG).show(); runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

@Composable
fun TunerSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        colors = SwitchDefaults.colors(
            checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
            checkedTrackColor = MaterialTheme.colorScheme.primary,
            checkedBorderColor = MaterialTheme.colorScheme.primary,
            uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
            uncheckedTrackColor = MaterialTheme.colorScheme.background,
            uncheckedBorderColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
            disabledUncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.36f),
            disabledUncheckedTrackColor = MaterialTheme.colorScheme.background.copy(alpha = 0.55f),
            disabledUncheckedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
        ),
        modifier = modifier
    )
}

@Composable fun TunerIconLabel(icon: ImageVector, text: String, iconSize: Dp = 16.dp) { Icon(icon, null, Modifier.size(iconSize)); Spacer(Modifier.width(4.dp)); Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis) }
@Composable fun TunerBadge(text: String, accent: Color, modifier: Modifier = Modifier) = Box(modifier.background(accent.copy(alpha = 0.14f), BadgeShape).padding(horizontal = 7.dp, vertical = 3.dp)) { Text(text, style = MaterialTheme.typography.labelSmall, color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis) }

@Composable
fun TunerCard(highlighted: Boolean = false, accentOverride: Color? = null, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val targetBorder = accentOverride ?: if (highlighted) MaterialTheme.colorScheme.secondary.copy(alpha = 0.62f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
    val borderColor by animateColorAsState(targetBorder, tween(160), label = "card_border")
    Surface(modifier.fillMaxWidth(), shape = CardShape, color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, borderColor)) {
        Column(Modifier.padding(12.dp), content = content)
    }
}

@Composable fun TunerSegmentedTabs(items: List<Triple<ImageVector, String, String>>, selected: Int, onSelect: (Int) -> Unit) = SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)) { items.forEachIndexed { i, (ic, lb, tag) -> SegmentedButton(selected == i, { onSelect(i) }, SegmentedButtonDefaults.itemShape(i, items.size), icon = { Icon(ic, null, Modifier.size(15.dp)) }, modifier = Modifier.testTag(tag)) { Text(lb, maxLines = 1, overflow = TextOverflow.Ellipsis) } } }
@Composable fun TunerSearchField(value: String, onValueChange: (String) -> Unit, placeholder: String, tag: String, modifier: Modifier = Modifier) = OutlinedTextField(value, onValueChange, placeholder = { Text(placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis) }, leadingIcon = { Icon(Icons.Rounded.Search, "搜索") }, singleLine = true, shape = FieldShape, modifier = modifier.fillMaxWidth().padding(horizontal = 14.dp).testTag(tag))
@Composable fun PreExistingSyncBanner(count: Int, title: String, subtitle: String, btnLabel: String, tag: String, onSync: () -> Unit, showDetails: Boolean = false, modifier: Modifier = Modifier) { if (count > 0) Surface(modifier.fillMaxWidth(), shape = CardShape, color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.62f), border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.42f))) { Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) { Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface); if (showDetails) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }; Spacer(Modifier.width(8.dp)); FilledTonalButton(onSync, Modifier.testTag(tag)) { TunerIconLabel(Icons.Rounded.Sync, btnLabel) } } } }
@Composable fun EmptyPlaceholderBox(title: String, subtitle: String, icon: ImageVector = Icons.Rounded.Apps) = Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) { Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(44.dp)); Spacer(Modifier.height(10.dp)); Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface); Spacer(Modifier.height(4.dp)); Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
private fun ThemeModePreference.iconAndShort() = when (this) { ThemeModePreference.SYSTEM -> Icons.Rounded.SettingsSuggest to "自动"; ThemeModePreference.DARK -> Icons.Rounded.DarkMode to "深色"; ThemeModePreference.LIGHT -> Icons.Rounded.LightMode to "浅色" }

@Composable fun TunerTopBarHeader(title: String, subtitle: String, showDetails: Boolean, onToggleShowDetails: (Boolean) -> Unit, themeMode: ThemeModePreference, onSelectThemeMode: (ThemeModePreference) -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }; val (mIcon, mShort) = themeMode.iconAndShort()
    val c1 = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f); val c2 = MaterialTheme.colorScheme.surface
    val grad = remember(c1, c2) { Brush.horizontalGradient(listOf(c1, c2)) }
    Row(modifier.fillMaxWidth().background(grad).padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
            Box(Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Shield, "三星净化徽标", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp)) }
            Spacer(Modifier.width(10.dp))
            Column {
                Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (showDetails) Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(
                onClick = { onToggleShowDetails(!showDetails) },
                shape = CircleShape,
                color = if (showDetails) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(1.dp, (if (showDetails) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline).copy(alpha = 0.45f)),
                modifier = Modifier.testTag("show_details_toggle")
            ) {
                Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (showDetails) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff, "显示详情总开关", tint = if (showDetails) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (showDetails) "详情开" else "详情关", style = MaterialTheme.typography.labelMedium, color = if (showDetails) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Box {
                Surface(onClick = { open = true }, shape = CircleShape, color = MaterialTheme.colorScheme.surfaceVariant, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)), modifier = Modifier.testTag("theme_cycle_button")) { Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) { Icon(mIcon, "界面主题：${themeMode.labelZh}", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(15.dp)); Spacer(Modifier.width(4.dp)); Text(mShort, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
                DropdownMenu(open, { open = false }) { ThemeModePreference.entries.forEach { o -> DropdownMenuItem({ Text(o.labelZh) }, { onSelectThemeMode(o); open = false }, leadingIcon = { Icon(o.iconAndShort().first, null) }, trailingIcon = if (themeMode == o) ({ Icon(Icons.Rounded.Check, "已选中", tint = MaterialTheme.colorScheme.primary) }) else null, modifier = Modifier.testTag("theme_option_${o.name.lowercase()}")) } }
            }
        }
    }
}

@Composable fun OutcomeBannerCard(outcome: OperationActionOutcome?, showDetails: Boolean, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    AnimatedVisibility(
        visible = outcome != null,
        enter = fadeIn(tween(150)) + expandVertically(tween(180)),
        exit = fadeOut(tween(110)) + shrinkVertically(tween(140)),
        modifier = modifier
    ) {
        outcome?.let { item ->
            val accent = if (item.success) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error
            Surface(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp), shape = BannerShape, color = if (item.success) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.errorContainer, border = BorderStroke(1.dp, accent.copy(alpha = 0.35f))) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (item.success) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber, null, tint = accent, modifier = Modifier.size(17.dp)); Spacer(Modifier.width(8.dp))
                        Text(item.messageZh, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        IconButton(onDismiss, Modifier.size(32.dp)) { Icon(Icons.Rounded.Close, "关闭提示", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp)) }
                    }
                    if (showDetails) item.adbCommandPreview?.takeIf { it.isNotBlank() }?.let { cmd ->
                        Spacer(Modifier.height(4.dp))
                        Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f), onClick = { copyTextToClipboard(ctx, "ADB 指令", cmd) }) { Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) { Text(cmd, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis); Spacer(Modifier.width(8.dp)); Icon(Icons.Rounded.ContentCopy, "复制指令", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(15.dp)) } }
                    }
                }
            }
        }
    }
}

@Composable fun UndoScriptExportDialog(scriptText: String?, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    if (scriptText != null) AlertDialog(onDismiss, { Button({ copyTextToClipboard(ctx, "可逆还原脚本", scriptText) }) { Text("复制完整脚本") } }, dismissButton = { TextButton(onDismiss) { Text("关闭") } }, title = { Text("ADB / Shell 可逆还原脚本") }, text = { Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) { Text(scriptText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.verticalScroll(rememberScrollState()).padding(12.dp)) } })
}

@Composable
fun RestoreProgressDialog(
    progress: RestoreProgressState?,
    onCancel: () -> Unit,
    onDismiss: () -> Unit
) {
    if (progress == null) return
    val p = progress
    val rawFraction = if (p.total > 0) p.completed.toFloat() / p.total.toFloat() else 0f
    val animFraction by animateFloatAsState(
        targetValue = rawFraction.coerceIn(0f, 1f),
        animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
        label = "restore_fraction"
    )
    val infTransition = rememberInfiniteTransition(label = "restore_spin")
    val spinAngle by infTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing)),
        label = "restore_arc_angle"
    )
    var stopping by remember(p.isRunning) { mutableStateOf(false) }

    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val error = MaterialTheme.colorScheme.error
    val trackColor = MaterialTheme.colorScheme.surfaceVariant
    val statusAccent = when {
        p.isRunning -> primary
        p.failed > 0 || p.cancelled -> MaterialTheme.colorScheme.tertiary
        p.succeeded > 0 -> secondary
        else -> error
    }
    val pct = (animFraction * 100f).toInt().coerceIn(0, 100)

    Dialog(
        onDismissRequest = { if (!p.isRunning) onDismiss() },
        properties = DialogProperties(dismissOnBackPress = !p.isRunning, dismissOnClickOutside = !p.isRunning)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, statusAccent.copy(alpha = 0.35f)),
            tonalElevation = 6.dp,
            modifier = Modifier.fillMaxWidth().testTag("restore_progress_dialog")
        ) {
            Column(
                Modifier.padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(Modifier.size(92.dp), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.fillMaxSize()) {
                        val strokePx = 7.dp.toPx()
                        val pad = strokePx / 2f
                        val arcSize = Size(size.width - strokePx, size.height - strokePx)
                        val tl = Offset(pad, pad)
                        drawArc(
                            color = trackColor,
                            startAngle = 0f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = tl,
                            size = arcSize,
                            style = Stroke(width = strokePx, cap = StrokeCap.Round)
                        )
                        if (p.isRunning) {
                            drawArc(
                                color = statusAccent.copy(alpha = 0.25f),
                                startAngle = spinAngle,
                                sweepAngle = 80f,
                                useCenter = false,
                                topLeft = tl,
                                size = arcSize,
                                style = Stroke(width = strokePx, cap = StrokeCap.Round)
                            )
                        }
                        if (animFraction > 0.001f || !p.isRunning) {
                            drawArc(
                                color = statusAccent,
                                startAngle = -90f,
                                sweepAngle = (if (p.finished && p.failed == 0 && !p.cancelled) 360f else 360f * animFraction).coerceAtLeast(if (p.isRunning) 8f else 0f),
                                useCenter = false,
                                topLeft = tl,
                                size = arcSize,
                                style = Stroke(width = strokePx, cap = StrokeCap.Round)
                            )
                        }
                    }
                    AnimatedContent(
                        targetState = p.isRunning,
                        transitionSpec = {
                            (fadeIn(tween(180)) + scaleIn(spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium)))
                                .togetherWith(fadeOut(tween(120)) + scaleOut(tween(120)))
                        },
                        label = "ring_center"
                    ) { running ->
                        if (running) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    "$pct%",
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    "${p.completed}/${p.total}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            val icon = when {
                                p.succeeded == 0 && p.failed > 0 -> Icons.Rounded.ErrorOutline
                                p.failed > 0 || p.cancelled -> Icons.Rounded.WarningAmber
                                else -> Icons.Rounded.CheckCircle
                            }
                            Icon(icon, "还原结果", tint = statusAccent, modifier = Modifier.size(40.dp))
                        }
                    }
                }

                Text(
                    text = when {
                        stopping && p.isRunning -> "正在安全停止..."
                        p.isRunning -> "正在逐项还原系统状态"
                        p.cancelled -> "已停止剩余还原"
                        p.failed > 0 && p.succeeded > 0 -> "还原完成（部分跳过）"
                        p.succeeded == 0 -> "还原未成功"
                        else -> "已全部还原至初始状态"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center
                )

                AnimatedContent(
                    targetState = if (p.isRunning) "${p.currentCategory}|${p.currentTitle}" else "summary|${p.summaryMessage}",
                    transitionSpec = {
                        (fadeIn(tween(140)) + slideInVertically(tween(160)) { it / 3 })
                            .togetherWith(fadeOut(tween(90)))
                    },
                    label = "restore_ticker"
                ) { payload ->
                    val parts = payload.split("|", limit = 2)
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                        if (p.isRunning && parts[0].isNotBlank()) {
                            TunerBadge(parts[0], primary)
                            Spacer(Modifier.height(4.dp))
                        }
                        Text(
                            text = parts.getOrElse(1) { "" },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center
                        )
                    }
                }

                LinearProgressIndicator(
                    progress = { animFraction },
                    color = statusAccent,
                    trackColor = trackColor,
                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape)
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TunerBadge("成功 ${p.succeeded}", secondary)
                    if (p.failed > 0) TunerBadge("失败 ${p.failed}", error)
                    if (p.isRunning && p.total > p.completed) {
                        TunerBadge("剩余 ${p.total - p.completed}", MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                if (!p.isRunning && p.failedTitles.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                        modifier = Modifier.fillMaxWidth().heightIn(max = 120.dp)
                    ) {
                        Column(Modifier.verticalScroll(rememberScrollState()).padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            p.failedTitles.forEach { title ->
                                Text(
                                    "• $title",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = error,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                if (p.isRunning) {
                    OutlinedButton(
                        onClick = { stopping = true; onCancel() },
                        enabled = !stopping,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("restore_cancel_button")
                    ) {
                        Text(if (stopping) "等待当前项完成..." else "停止剩余")
                    }
                } else {
                    Button(
                        onClick = onDismiss,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("restore_done_button")
                    ) {
                        Text("完成")
                    }
                }
            }
        }
    }
}
