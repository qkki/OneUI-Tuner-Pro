package com.example

import android.graphics.Color
import android.os.Bundle
import androidx.activity.*
import androidx.activity.compose.setContent
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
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
import com.example.shizuku.ShizukuStatus
import com.example.ui.*
import com.example.ui.components.*
import com.example.ui.screens.*
import com.example.ui.theme.StarShieldTheme
import kotlinx.serialization.Serializable

@Serializable object OverviewRoute
@Serializable object SettingsRoute
@Serializable object PurifyRoute
@Serializable object HistoryRoute

private data class NavTabItem<T : Any>(
    val route: T,
    val label: String,
    val selIcon: ImageVector,
    val unselIcon: ImageVector,
    val tag: String
)

private val NAV_TABS = listOf(
    NavTabItem(OverviewRoute, "总览", Icons.Rounded.Dashboard, Icons.Outlined.Dashboard, "nav_overview"),
    NavTabItem(SettingsRoute, "系统", Icons.Rounded.Tune, Icons.Outlined.Tune, "nav_settings"),
    NavTabItem(PurifyRoute, "净化", Icons.Rounded.CleaningServices, Icons.Outlined.CleaningServices, "nav_purify"),
    NavTabItem(HistoryRoute, "还原", Icons.Rounded.History, Icons.Outlined.History, "nav_history")
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vm: TunerViewModel = viewModel()
            val st by vm.uiState.collectAsStateWithLifecycle()
            val isDark = when (st.preferences.themeMode) {
                ThemeModePreference.SYSTEM -> isSystemInDarkTheme()
                ThemeModePreference.DARK -> true
                ThemeModePreference.LIGHT -> false
            }
            LaunchedEffect(isDark) {
                val style = if (isDark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                enableEdgeToEdge(style, style)
            }
            val owner = LocalLifecycleOwner.current
            DisposableEffect(owner, vm) {
                val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) vm.onResumeRefresh() }
                owner.lifecycle.addObserver(obs)
                onDispose { owner.lifecycle.removeObserver(obs) }
            }
            StarShieldTheme(darkTheme = isDark) {
                when {
                    st.launchGateState == LaunchGateState.CHECKING && !st.bypassedGate -> EnvironmentCheckSplash()
                    st.launchGateState == LaunchGateState.SETUP_REQUIRED && !st.bypassedGate -> SetupGuideScreen(
                        st.shizukuStatus,
                        st.deviceProfile?.canWriteSystemSettings ?: false,
                        vm::requestShizukuPermission,
                        vm::recheckEnvironment,
                        vm::continueOfflinePreview
                    )
                    else -> StarShieldAppShell(vm, st)
                }
            }
        }
    }
}

@Composable
private fun TabIcon(t: NavTabItem<out Any>, sel: Boolean, activeCount: Int) {
    val ic = if (sel) t.selIcon else t.unselIcon
    if (t.route is HistoryRoute && activeCount > 0) {
        BadgedBox(badge = { Badge { Text("$activeCount") } }) { Icon(ic, t.label) }
    } else {
        Icon(ic, t.label)
    }
}

@Composable
private fun StarShieldAppShell(vm: TunerViewModel, st: TunerUiState) {
    val online = st.shizukuStatus == ShizukuStatus.READY
    val showDetails = st.preferences.showDetails
    val nav = rememberNavController()
    val dest = nav.currentBackStackEntryAsState().value?.destination
    val go: (Any) -> Unit = { r ->
        nav.navigate(r) {
            popUpTo(nav.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }
    val active = st.activeSnapshots.size
    val th by vm.thermalState.collectAsStateWithLifecycle()
    val restoreProg by vm.restoreProgress.collectAsStateWithLifecycle()

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val useRail = online && maxWidth >= 600.dp
        Scaffold(
            contentWindowInsets = WindowInsets.navigationBars,
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                if (online && !useRail) {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                        NAV_TABS.forEach { t ->
                            val sel = dest?.hasRoute(t.route::class) == true
                            NavigationBarItem(sel, { go(t.route) }, { TabIcon(t, sel, active) }, label = { Text(t.label, maxLines = 1) }, modifier = Modifier.testTag(t.tag))
                        }
                    }
                }
            }
        ) { pad ->
            Row(Modifier.fillMaxSize().padding(pad)) {
                if (useRail) {
                    NavigationRail(containerColor = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxHeight().statusBarsPadding()) {
                        NAV_TABS.forEach { t ->
                            val sel = dest?.hasRoute(t.route::class) == true
                            NavigationRailItem(sel, { go(t.route) }, { TabIcon(t, sel, active) }, label = { Text(t.label) }, modifier = Modifier.testTag(t.tag))
                        }
                    }
                }
                Column(Modifier.fillMaxSize().statusBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                    TunerTopBarHeader(
                        title = "三星净化",
                        subtitle = if (online) "One UI 免 Root 可逆净化台" else "离线只读 · 仅展示可读设备概览",
                        showDetails = showDetails,
                        onToggleShowDetails = vm::setShowDetails,
                        themeMode = st.preferences.themeMode,
                        onSelectThemeMode = vm::setThemeMode
                    )
                    OutcomeBannerCard(st.latestOutcome, showDetails, vm::dismissOutcomeBanner)
                    Box(Modifier.weight(1f).widthIn(max = 760.dp)) {
                        if (!online) {
                            OverviewScreen(
                                uiState = st,
                                thermal = th,
                                onRefreshThermal = vm::refreshThermalOnly,
                                onOpenShizukuGuide = vm::openEnvironmentGuide,
                                onEnablePowerSaver = vm::enableDeepPowerSaving,
                                onUndoAll = vm::undoAllApplied,
                                onSyncPreExisting = vm::syncPreExistingChangesToLedger,
                                onApplyPreset = vm::applyPreset,
                                onNavigateToSettings = {},
                                onNavigateToPurifyApps = {},
                                onNavigateToPurifyAds = {},
                                onNavigateToHistory = {}
                            )
                        } else {
                            NavHost(
                                navController = nav,
                                startDestination = OverviewRoute,
                                enterTransition = { fadeIn(tween(140)) + slideInVertically(tween(160)) { it / 32 } },
                                exitTransition = { fadeOut(tween(100)) },
                                popEnterTransition = { fadeIn(tween(140)) },
                                popExitTransition = { fadeOut(tween(100)) }
                            ) {
                                composable<OverviewRoute> {
                                    OverviewScreen(
                                        uiState = st,
                                        thermal = th,
                                        onRefreshThermal = vm::refreshThermalOnly,
                                        onOpenShizukuGuide = vm::openEnvironmentGuide,
                                        onEnablePowerSaver = vm::enableDeepPowerSaving,
                                        onUndoAll = vm::undoAllApplied,
                                        onSyncPreExisting = vm::syncPreExistingChangesToLedger,
                                        onApplyPreset = vm::applyPreset,
                                        onNavigateToSettings = { go(SettingsRoute) },
                                        onNavigateToPurifyApps = { vm.setPurifyTab(0); go(PurifyRoute) },
                                        onNavigateToPurifyAds = { vm.setPurifyTab(1); go(PurifyRoute) },
                                        onNavigateToHistory = { go(HistoryRoute) }
                                    )
                                }
                                composable<SettingsRoute> {
                                    SystemSettingsScreen(st, vm::setSettingSubcategoryFilter, vm::applySystemSetting, vm::restoreSettingDefault, vm::toggleSmartManagerFeature, vm::undoSnapshot, vm::setAutoLockSettings)
                                }
                                composable<PurifyRoute> {
                                    PurifyCenterScreen(
                                        uiState = st,
                                        onSelectTab = vm::setPurifyTab,
                                        onAppSearchChange = vm::setAppSearchQuery,
                                        onSelectAppFilter = vm::setAppFilter,
                                        onToggleBackgroundRestrict = vm::toggleBackgroundRestriction,
                                        onToggleClipboard = vm::toggleClipboardPermission,
                                        onBatchRestrictClipboard = vm::batchRestrictThirdPartyClipboard,
                                        onSelectNetworkMode = vm::setNetworkMode,
                                        onToggleGlobalDataSaver = vm::toggleGlobalDataSaver,
                                        onForceStop = vm::forceStopApp,
                                        onComponentSearchChange = vm::setComponentSearchQuery,
                                        onToggleOnlyInstalled = vm::setOnlyShowInstalled,
                                        onDisableShakeAd = vm::disableShakeAd,
                                        onRestoreShakeAd = vm::restoreShakeAd,
                                        onDisableBloatware = vm::disableBloatware,
                                        onDisableTelemetry = vm::disableTelemetry,
                                        onRestorePackageComponent = vm::restorePackageComponent,
                                        onUndoSnapshot = vm::undoSnapshot,
                                        onBatchDisableShakeAds = vm::batchDisableHighRiskShakeAds,
                                        onBatchDisableSafeBloat = vm::batchDisableSafeBloatware,
                                        onBatchDisableSafeTelemetry = vm::batchDisableSafeTelemetry
                                    )
                                }
                                composable<HistoryRoute> {
                                    UndoHistoryScreen(st, vm::undoSnapshot, vm::redoSnapshot, vm::undoAllApplied, vm::syncPreExistingChangesToLedger, vm::exportUndoScript, vm::clearUndoneHistory)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (online) UndoScriptExportDialog(st.exportedScriptText, vm::dismissExportedScript)
    RestoreProgressDialog(restoreProg, vm::cancelRestoreAll, vm::dismissRestoreProgress)
}
