package com.example.ui.screens

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.shizuku.ShizukuStatus
import com.example.ui.components.*

private val SETUP_STEPS = listOf(
    "1" to ("开启开发者选项（或保持隐藏留存 ADB）" to "若已通过 Shizuku「关闭开发者选项但保留 ADB/无线调试」，无需重新打开开发者选项，直接确保服务在运行即可。"),
    "2" to ("准备 Shizuku / Sui 免 Root 服务" to "确保 Shizuku（含修改版/Sui）已启动；若已隐藏主包或仅开启无线调试，可直接点击下方重新检测实时通道。"),
    "3" to ("授权并自动进入主界面" to "在 Shizuku 中开启对「三星净化」的授权后返回本页，应用将自动探测通道并直接进入主界面。")
)

@Composable fun EnvironmentCheckSplash(modifier: Modifier = Modifier) = Box(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), contentAlignment = Alignment.Center) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp)) {
        Box(Modifier.size(64.dp).clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Shield, "三星净化徽标", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(34.dp)) }
        Spacer(Modifier.height(16.dp)); Text("三星净化", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground)
        Spacer(Modifier.height(6.dp)); Text("正在自动检测运行环境...", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(18.dp)); LinearProgressIndicator(Modifier.width(160.dp).height(4.dp).clip(CircleShape))
    }
}

@Composable fun SetupGuideScreen(shizukuStatus: ShizukuStatus, canWriteSettings: Boolean, onRequestPermission: () -> Unit, onRecheck: () -> Unit, onContinueOffline: () -> Unit, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current; val c1 = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f); val c2 = MaterialTheme.colorScheme.background; val grad = remember(c1, c2) { Brush.verticalGradient(listOf(c1, c2)) }
    Box(modifier.fillMaxSize().background(grad).statusBarsPadding().navigationBarsPadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.fillMaxSize().widthIn(max = 600.dp).verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Shield, "三星净化徽标", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(26.dp)) }
                Spacer(Modifier.width(12.dp)); Column { Text("三星净化", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground); Text("One UI 免 Root 可逆净化台", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            TunerCard(accentOverride = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)) {
                val permReq = shizukuStatus == ShizukuStatus.PERMISSION_REQUIRED
                Text(if (permReq) "最后一步：授予执行权限" else "开始前需要完成环境准备", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.height(6.dp)); Text(if (permReq) "点击下方授权按钮后，系统将自动进入「三星净化」主界面，无需解锁 Bootloader，不触发 Knox 熔断。" else "「三星净化」需要通过系统免 Root 调校通道才能调整 One UI 参数、冻结预装组件与管控后台权限，请按下方指引完成设置。", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(14.dp))
                when (shizukuStatus) {
                    ShizukuStatus.PERMISSION_REQUIRED -> Button(onRequestPermission, Modifier.fillMaxWidth().testTag("setup_grant_button")) { TunerIconLabel(Icons.Rounded.VerifiedUser, "立即授权并进入", 18.dp) }
                    ShizukuStatus.SERVICE_NOT_RUNNING -> Button({ openShizukuApp(ctx) }, Modifier.fillMaxWidth().testTag("setup_open_shizuku_button")) { TunerIconLabel(Icons.AutoMirrored.Rounded.OpenInNew, "打开 Shizuku 完成配置", 18.dp) }
                    else -> Button({ openDeveloperOptions(ctx) }, Modifier.fillMaxWidth().testTag("setup_open_dev_button")) { TunerIconLabel(Icons.Rounded.DeveloperMode, "前往系统「开发者选项」", 18.dp) }
                }
                Spacer(Modifier.height(8.dp)); FilledTonalButton(onRecheck, Modifier.fillMaxWidth().testTag("setup_recheck_button")) { TunerIconLabel(Icons.Rounded.Refresh, "我已完成配置，重新检测并进入", 18.dp) }
            }
            if (shizukuStatus != ShizukuStatus.PERMISSION_REQUIRED) TunerCard {
                Text("配置步骤指引", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                SETUP_STEPS.forEach { (step, td) -> Spacer(Modifier.height(10.dp)); Row(verticalAlignment = Alignment.Top) { Box(Modifier.size(24.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) { Text(step, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold) }; Spacer(Modifier.width(10.dp)); Column(Modifier.weight(1f)) { Text(td.first, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface); Text(td.second, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } } }
                if (shizukuStatus == ShizukuStatus.SERVICE_NOT_RUNNING) { Spacer(Modifier.height(12.dp)); OutlinedButton({ openDeveloperOptions(ctx) }, Modifier.fillMaxWidth()) { Text("快捷跳转系统「开发者选项」") } }
            }
            TunerCard {
                Text("连接稳定性建议 (One UI 9.0)", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.height(6.dp))
                Text(
                    "• 建议使用 GitHub 最新版 Shizuku (v13.6.0+) 或 Sui\n• 将 Shizuku 电池设为「不受限制」，加入「从不休眠的应用」并锁定后台\n• 开发者选项开启「停用 ADB 授权超时」，避免久置后通道失效",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (!canWriteSettings) TunerCard { Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) { Column(Modifier.weight(1f)) { Text("可选：允许修改系统设置", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface); Text("用于调节熄屏超时、系统营销开关等本地系统项。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }; Spacer(Modifier.width(8.dp)); OutlinedButton({ openWriteSettingsPermission(ctx) }) { Text("去开启") } } }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { TextButton(onContinueOffline, Modifier.testTag("setup_offline_preview_button")) { Text("暂不配置，仅离线查看或生成还原脚本") } }
        }
    }
}
