package com.example

import android.graphics.Color
import android.os.Bundle
import androidx.activity.*
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.*
import androidx.lifecycle.compose.*
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.*
import com.example.data.local.ThemeModePreference
import com.example.ui.*
import com.example.ui.components.*
import com.example.ui.screens.*
import com.example.ui.theme.StarShieldTheme
import kotlinx.serialization.Serializable

@Serializable object OverviewRoute
@Serializable object SettingsRoute
@Serializable object BackgroundRoute
@Serializable object ComponentsRoute
@Serializable object HistoryRoute

private data class NavTabItem<T : Any>(val route: T, val label: String, val selIcon: ImageVector, val unselIcon: ImageVector, val tag: String)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vm: TunerViewModel = viewModel()
            val st by vm.uiState.collectAsStateWithLifecycle()
            val isDark = when (st.preferences.themeMode) { ThemeModePreference.SYSTEM -> isSystemInDarkTheme(); ThemeModePreference.DARK -> true; ThemeModePreference.LIGHT -> false }
            LaunchedEffect(isDark) {
                val style = if (isDark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                enableEdgeToEdge(style, style)
            }
            val owner = LocalLifecycleOwner.current
            DisposableEffect(owner, vm) {
                val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) vm.onResumeRefresh() }
                owner.lifecycle.addObserver(obs); onDispose { owner.lifecycle.removeObserver(obs) }
            }
            StarShieldTheme(darkTheme = isDark) {
                when {
                    st.launchGateState == LaunchGateState.CHECKING && !st.bypassedGate -> EnvironmentCheckSplash()
                    st.launchGateState == LaunchGateState.SETUP_REQUIRED && !st.bypassedGate -> SetupGuideScreen(st.shizukuStatus, st.deviceProfile?.canWriteSystemSettings ?: false, vm::requestShizukuPermission, vm::recheckEnvironment, vm::continueOfflinePreview)
                    else -> StarShieldAppShell(vm)
                }
            }
        }
    }
}

@Composable
private fun TabIcon(tab: NavTabItem<out Any>, selected: Boolean, activeCount: Int) {
    val icon = if (selected) tab.selIcon else tab.unselIcon
    if (tab.route is HistoryRoute && activeCount > 0) BadgedBox(badge = { Badge { Text("$activeCount") } }) { Icon(icon, tab.label) } else Icon(icon, tab.label)
}

@Composable
private fun StarShieldAppShell(vm: TunerViewModel) {
    val st by vm.uiState.collectAsStateWithLifecycle()
    val nav = rememberNavController()
    val dest = nav.currentBackStackEntryAsState().value?.destination
    val tabs = remember {
        listOf(
            NavTabItem(OverviewRoute, "总览", Icons.Rounded.Dashboard, Icons.Outlined.Dashboard, "nav_overview"),
            NavTabItem(SettingsRoute, "系统智管", Icons.Rounded.Tune, Icons.Outlined.Tune, "nav_settings"),
            NavTabItem(BackgroundRoute, "权限后台", Icons.Rounded.Memory, Icons.Outlined.Memory, "nav_background"),
            NavTabItem(ComponentsRoute, "净化检测", Icons.Rounded.CleaningServices, Icons.Outlined.CleaningServices, "nav_components"),
            NavTabItem(HistoryRoute, "可逆还原", Icons.Rounded.History, Icons.Outlined.History, "nav_history")
        )
    }
    val go: (Any) -> Unit = { r -> nav.navigate(r) { popUpTo(nav.graph.findStartDestination().id) { saveState = true }; launchSingleTop = true; restoreState = true } }
    val activeCount = st.activeSnapshots.size
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp
        Scaffold(
            contentWindowInsets = WindowInsets.navigationBars, containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                if (!useRail) NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                    tabs.forEach { t -> val sel = dest?.hasRoute(t.route::class) == true; NavigationBarItem(sel, { go(t.route) }, { TabIcon(t, sel, activeCount) }, label = { Text(t.label, maxLines = 1) }, modifier = Modifier.testTag(t.tag)) }
                }
            }
        ) { pad ->
            Row(Modifier.fillMaxSize().padding(pad)) {
                if (useRail) NavigationRail(containerColor = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxHeight().statusBarsPadding()) {
                    tabs.forEach { t -> val sel = dest?.hasRoute(t.route::class) == true; NavigationRailItem(sel, { go(t.route) }, { TabIcon(t, sel, activeCount) }, label = { Text(t.label) }, modifier = Modifier.testTag(t.tag)) }
                }
                Column(Modifier.fillMaxSize().statusBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                    TunerTopBarHeader("三星净化", "One UI 8.5+ 免 Root 可逆净化台", st.preferences.themeMode, vm::setThemeMode)
                    OutcomeBannerCard(st.latestOutcome, vm::dismissOutcomeBanner)
                    Box(Modifier.weight(1f).widthIn(max = 760.dp)) {
                        NavHost(nav, startDestination = OverviewRoute) {
                            composable<OverviewRoute> { OverviewScreen(st, { vm.refreshAll(true) }, vm::undoAllApplied, vm::syncPreExistingChangesToLedger, vm::applyPreset, { go(SettingsRoute) }, { go(BackgroundRoute) }, { go(ComponentsRoute) }, { go(HistoryRoute) }) }
                            composable<SettingsRoute> { SystemSettingsScreen(st, vm::setSettingSubcategoryFilter, vm::applySystemSetting, vm::restoreSettingDefault, vm::toggleSmartManagerFeature, vm::undoSnapshot) }
                            composable<BackgroundRoute> { BackgroundAppsScreen(st, vm::setAppSearchQuery, vm::setAppFilter, vm::toggleBackgroundRestriction, vm::toggleClipboardPermission, vm::batchRestrictThirdPartyClipboard, vm::setNetworkMode, vm::toggleGlobalDataSaver, vm::forceStopApp) }
                            composable<ComponentsRoute> { BloatTelemetryScreen(st, vm::setComponentSearchQuery, vm::setOnlyShowInstalled, vm::disableBloatware, vm::disableTelemetry, vm::restorePackageComponent, vm::disableShakeAd, vm::restoreShakeAd, vm::undoSnapshot, vm::batchDisableSafeBloatware, vm::batchDisableSafeTelemetry, vm::batchDisableHighRiskShakeAds) }
                            composable<HistoryRoute> { UndoHistoryScreen(st, vm::undoSnapshot, vm::redoSnapshot, vm::undoAllApplied, vm::syncPreExistingChangesToLedger, vm::exportUndoScript, vm::clearUndoneHistory) }
                        }
                    }
                }
            }
        }
    }
    UndoScriptExportDialog(st.exportedScriptText, vm::dismissExportedScript)
}
