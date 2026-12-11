package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.engine.DetectedShakeAdAppState
import com.example.data.engine.DeviceInspector
import com.example.data.engine.ShakeAdRiskTier
import com.example.data.engine.SmartManagerFeatureState
import com.example.data.engine.TunerRepository
import com.example.data.local.AppDatabase
import com.example.data.local.OperationCategory
import com.example.data.local.OperationStatus
import com.example.data.registry.OneUiCatalog
import com.example.shizuku.ShellExecutionResult
import com.example.shizuku.ShizukuBridge
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var shizukuBridge: ShizukuBridge
    private lateinit var inspector: DeviceInspector
    private lateinit var repository: TunerRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        shizukuBridge = ShizukuBridge(context)
        inspector = DeviceInspector(context)
        repository = TunerRepository(
            context = context,
            dao = db.operationSnapshotDao(),
            shizukuBridge = shizukuBridge,
            inspector = inspector
        )
    }

    @After
    fun tearDown() {
        shizukuBridge.setTestExecutorForUnitTest(null)
        db.close()
    }

    private fun enableAuthorizedShizukuForTest() {
        shizukuBridge.setTestExecutorForUnitTest { ShellExecutionResult(0, "", "") }
    }

    @Test
    fun `read simplified chinese app name from context`() {
        val appName = context.getString(R.string.app_name)
        assertEquals("三星净化", appName)
    }

    @Test
    fun `offline unauthorized mode blocks execution and undo without writing snapshots`() = runTest {
        assertFalse(shizukuBridge.isReadyFast())

        val settingDef = OneUiCatalog.systemSettings.first { it.id == "window_anim_scale" }
        assertFalse(repository.applySystemSetting(settingDef, "0.5").success)
        assertFalse(
            repository.stopAndDisableComponent(
                packageName = "com.sec.android.diagmonagent",
                titleZh = "DiagMonAgent",
                category = OperationCategory.CARRIER_TELEMETRY
            ).success
        )
        assertFalse(repository.toggleBackgroundRestriction("com.example.demo", "示例应用", true).success)
        assertFalse(repository.toggleClipboardPermission("com.example.demo", "示例应用", true).success)
        assertFalse(
            repository.setAppNetworkMode(
                "com.example.demo",
                "示例应用",
                10234,
                com.example.data.engine.AppNetworkMode.BLOCK_ALL
            ).success
        )
        assertFalse(
            repository.disableShakeAdBehavior(
                DetectedShakeAdAppState(
                    packageName = "com.example.adapp",
                    appName = "开屏摇一摇应用",
                    riskTier = ShakeAdRiskTier.HIGH,
                    detectedSdks = listOf("穿山甲广告 SDK"),
                    detectedSensorPermissions = listOf("HIGH_SAMPLING_RATE_SENSORS"),
                    matchedAdComponents = listOf("com.bytedance.sdk.openadsdk.stub.activity.StubActivity"),
                    isDisabledByTuner = false
                )
            ).success
        )
        assertFalse(repository.enableDeepPowerSaving(emptyList()).success)
        assertFalse(repository.applyPreset(OneUiCatalog.presets.first().id).success)
        assertFalse(repository.undoAllApplied().success)

        // Room database must remain completely empty when Shizuku is unauthorized
        assertEquals(0, repository.allSnapshots.first().size)
        assertEquals(0, repository.activeSnapshots.first().size)
    }

    @Test
    fun `offline overview inspection reads deterministic local info without appops leakage`() = runTest {
        val bundle = inspector.inspectOfflineOverviewFast(emptyMap())
        assertTrue(bundle.probe.disabledPackages.isEmpty())
        assertTrue(bundle.probe.backgroundRestrictedPackages.isEmpty())
        assertTrue(bundle.probe.clipboardRestrictedPackages.isEmpty())
        assertTrue(bundle.settings.isNotEmpty())
        assertFalse(com.example.data.local.TunerPreferences().showDetails)
    }

    @Test
    fun `all tuning categories record reversible snapshots and undo cleanly when authorized`() = runTest {
        enableAuthorizedShizukuForTest()
        val settingDef = OneUiCatalog.systemSettings.first { it.id == "window_anim_scale" }
        assertTrue(repository.applySystemSetting(settingDef, "0.5").success)

        assertTrue(
            repository.stopAndDisableComponent(
                packageName = "com.sec.android.diagmonagent",
                titleZh = "DiagMonAgent",
                category = OperationCategory.CARRIER_TELEMETRY
            ).success
        )

        assertTrue(
            repository.toggleClipboardPermission("com.example.demo", "示例应用", true).success
        )

        assertTrue(
            repository.setAppNetworkMode("com.example.demo", "示例应用", 10234, com.example.data.engine.AppNetworkMode.RESTRICT_BACKGROUND).success
        )

        assertTrue(
            repository.disableShakeAdBehavior(
                DetectedShakeAdAppState(
                    packageName = "com.example.adapp",
                    appName = "开屏摇一摇应用",
                    riskTier = ShakeAdRiskTier.HIGH,
                    detectedSdks = listOf("穿山甲广告 SDK"),
                    detectedSensorPermissions = listOf("HIGH_SAMPLING_RATE_SENSORS"),
                    matchedAdComponents = listOf("com.bytedance.sdk.openadsdk.stub.activity.Stub_Standard_Portrait_Activity"),
                    isDisabledByTuner = false
                )
            ).success
        )

        val smDef = OneUiCatalog.smartManagerFeatures.first { it.id == "sm_device_security" }
        assertTrue(
            repository.toggleSmartManagerFeature(
                SmartManagerFeatureState(
                    definition = smDef,
                    isInstalledOrSupported = true,
                    isCurrentlyEnabled = true,
                    isModifiedOutsideDb = false,
                    rawValueLabel = "启用中"
                ),
                targetEnabled = false
            ).success
        )

        val activeBeforeUndo = repository.activeSnapshots.first()
        assertEquals(6, activeBeforeUndo.size)

        val undoAllOutcome = repository.undoAllApplied()
        assertTrue(undoAllOutcome.success)

        val activeAfterUndo = repository.activeSnapshots.first()
        assertEquals(0, activeAfterUndo.size)

        val allHistory = repository.allSnapshots.first()
        assertEquals(6, allHistory.size)
        assertTrue(allHistory.all { it.status == OperationStatus.UNDONE })
    }

    @Test
    fun `detects pre-existing system setting changes after reinstall and syncs into ledger`() = runTest {
        android.provider.Settings.Global.putString(
            context.contentResolver,
            "window_animation_scale",
            "0.5"
        )

        val states = inspector.inspectSystemSettings(emptyMap())
        val animState = states.first { it.definition.id == "window_anim_scale" }
        assertTrue(animState.isDifferentFromDefault)
        assertTrue(animState.isActiveOrModified)
        assertEquals("0.5", animState.currentValue)

        val syncOutcome = repository.syncPreExistingChangesToLedger(
            systemSettings = states,
            smartManagerFeatures = emptyList(),
            bloatwareItems = emptyList(),
            telemetryItems = emptyList(),
            shakeAdApps = emptyList(),
            managedApps = emptyList()
        )
        assertTrue(syncOutcome.success)

        val activeAfterSync = repository.activeSnapshots.first()
        assertTrue(activeAfterSync.any { it.operationKey == "setting:global:window_animation_scale" })

        val defaultPrefs = com.example.data.local.TunerPreferences()
        assertEquals(com.example.data.local.ThemeModePreference.SYSTEM, defaultPrefs.themeMode)
    }

    @Test
    fun `detects headless systemhelper anti-fraud plugins and disables reversibly`() = runTest {
        enableAuthorizedShizukuForTest()
        val probe = com.example.data.engine.LiveSystemAuditProbe(
            allInstalledPackages = setOf("com.android.systemhelper", "com.vendor.custom.systemhelper")
        )
        val telemetry = inspector.inspectCarrierTelemetry(emptyMap(), probe)
        val knownHelper = telemetry.firstOrNull { it.packageName == "com.android.systemhelper" }
        val customHelper = telemetry.firstOrNull { it.packageName == "com.vendor.custom.systemhelper" }
        assertTrue(knownHelper != null && knownHelper.isInstalled && knownHelper.isEnabled)
        assertTrue(customHelper != null && customHelper.isInstalled && customHelper.isDynamicHeuristicHit)

        assertTrue(
            repository.stopAndDisableComponent(
                packageName = "com.vendor.custom.systemhelper",
                titleZh = customHelper!!.titleZh,
                category = OperationCategory.CARRIER_TELEMETRY
            ).success
        )
        assertTrue(repository.undoAllApplied().success)
    }

    @Test
    fun `three-mode network permission switches between block-all, restrict-background, and allow reversibly`() = runTest {
        enableAuthorizedShizukuForTest()
        val pkg = "com.example.chat"
        val uid = 10345
        val blockRes = repository.setAppNetworkMode(pkg, "测试应用", uid, com.example.data.engine.AppNetworkMode.BLOCK_ALL)
        assertTrue(blockRes.success)
        assertTrue(blockRes.adbCommandPreview.orEmpty().contains("set-package-networking-enabled false"))
        var active = repository.activeSnapshots.first()
        assertEquals(1, active.size)
        assertEquals("block-all", active.first().appliedValue)

        val bgRes = repository.setAppNetworkMode(pkg, "测试应用", uid, com.example.data.engine.AppNetworkMode.RESTRICT_BACKGROUND)
        assertTrue(bgRes.success)
        active = repository.activeSnapshots.first()
        assertEquals(1, active.size)
        assertEquals("restrict-background", active.first().appliedValue)

        val allowRes = repository.setAppNetworkMode(pkg, "测试应用", uid, com.example.data.engine.AppNetworkMode.ALLOW)
        assertTrue(allowRes.success)
        assertEquals(0, repository.activeSnapshots.first().size)
    }

    @Test
    fun `battery percentage setting is removed and thermal diagnostics diagnose heating causes`() {
        assertTrue(
            OneUiCatalog.systemSettings.none {
                it.id == "battery_percentage" ||
                    it.key == "display_battery_percentage" ||
                    it.key == "status_bar_show_battery_percent"
            }
        )

        assertEquals(42.3f, DeviceInspector.parseThermalTemp("42300")!!, 0.01f)
        assertEquals(36.5f, DeviceInspector.parseThermalTemp("365")!!, 0.01f)
        assertEquals(38.0f, DeviceInspector.parseThermalTemp("38")!!, 0.01f)
        assertEquals(null, DeviceInspector.parseThermalTemp("0"))

        val diag = inspector.analyzeHeatingDiagnostics(
            cpuTempC = 58.5f,
            motherboardTempC = 44.2f,
            gpuTempC = 51.0f,
            batteryTempC = 41.0f,
            skinTempC = 40.5f,
            isCharging = true,
            chargeTypeLabel = "AC 快充",
            powerThermalStatus = 2,
            runningThirdPartyApps = listOf("应用A", "应用B"),
            unoptimizedAppsCount = 2,
            activeTelemetryCount = 3,
            enhancedProcessingOn = true,
            freezerDisabled = true,
            wirelessScanOn = true
        )
        assertEquals(com.example.data.engine.ThermalSeverity.HOT, diag.severity)
        assertTrue(diag.heatingCauses.any { it.contains("充电叠加发热") })
        assertTrue(diag.heatingCauses.any { it.contains("处理器高负载") })
        assertTrue(diag.heatingCauses.any { it.contains("主板区域偏热") })
        assertTrue(diag.heatingCauses.any { it.contains("增强处理") })
        assertTrue(diag.suggestions.any { it.actionTarget == com.example.data.engine.ThermalActionTarget.POWER_SAVER })
        assertTrue(diag.suggestions.any { it.actionTarget == com.example.data.engine.ThermalActionTarget.BACKGROUND_APPS })
        assertTrue(diag.suggestions.any { it.actionTarget == com.example.data.engine.ThermalActionTarget.SYSTEM_SETTINGS })
    }

    @Test
    fun `deep power saving creates reversible snapshots for settings and draining apps`() = runTest {
        enableAuthorizedShizukuForTest()
        val apps = listOf(
            com.example.data.engine.ManagedAppState(
                packageName = "com.example.heavy",
                appName = "高耗电示例",
                uid = 10456,
                isSystemApp = false,
                isStopped = false,
                isRunningProcess = true,
                isIgnoringBatteryOptimization = true,
                hasInternetPermission = true,
                isBackgroundRestrictedByTuner = false
            )
        )
        val outcome = repository.enableDeepPowerSaving(apps)
        assertTrue(outcome.success)
        val active = repository.activeSnapshots.first()
        assertTrue(active.any { it.operationKey == "setting:global:cached_apps_freezer" })
        assertTrue(active.any { it.operationKey == "bg:com.example.heavy" })

        assertTrue(repository.undoAllApplied().success)
        assertEquals(0, repository.activeSnapshots.first().size)
    }

    @Test
    fun `shake ad quotes dollar components, includes force-stop, and survives restore plus re-disable`() = runTest {
        enableAuthorizedShizukuForTest()
        val app = DetectedShakeAdAppState(
            packageName = "com.example.shake",
            appName = "摇一摇测试",
            riskTier = ShakeAdRiskTier.HIGH,
            detectedSdks = listOf("穿山甲广告 SDK"),
            detectedSensorPermissions = listOf("HIGH_SAMPLING_RATE_SENSORS"),
            matchedAdComponents = listOf("com.bytedance.sdk.openadsdk.stub.activity.Stub\$InnerActivity"),
            isDisabledByTuner = false
        )
        val first = repository.disableShakeAdBehavior(app)
        assertTrue(first.success)
        val preview = first.adbCommandPreview.orEmpty()
        assertTrue(preview.contains("'com.example.shake/com.bytedance.sdk.openadsdk.stub.activity.Stub\$InnerActivity'"))
        assertTrue(preview.contains("am force-stop com.example.shake"))

        assertTrue(repository.restoreShakeAdBehavior(app).success)
        assertEquals(0, repository.activeSnapshots.first().size)

        val second = repository.disableShakeAdBehavior(app)
        assertTrue(second.success)
        assertEquals(1, repository.activeSnapshots.first().size)
    }

    @Test
    fun `normalizes 0_5x animation scale formats and detects overnight system drift`() = runTest {
        enableAuthorizedShizukuForTest()
        assertEquals("0.5", DeviceInspector.normalizeSettingValue("window_animation_scale", "0.50"))
        assertEquals("0.5", DeviceInspector.normalizeSettingValue("transition_animation_scale", ".5"))
        assertEquals("1.0", DeviceInspector.normalizeSettingValue("animator_duration_scale", "1"))
        assertEquals("0.0", DeviceInspector.normalizeSettingValue("window_animation_scale", "0"))
        assertTrue(com.example.data.local.TunerPreferences().autoLockSettings)

        android.provider.Settings.Global.putString(context.contentResolver, "window_animation_scale", "0.50")
        val initialStates = inspector.inspectSystemSettings(emptyMap())
        val winSetting = initialStates.first { it.definition.id == "window_anim_scale" }
        assertEquals("0.5", winSetting.currentValue)
        assertTrue(winSetting.isDifferentFromDefault)

        assertTrue(repository.applySystemSetting(winSetting.definition, "0.5").success)
        val activeSnaps = repository.activeSnapshots.first()

        // Simulate One UI / Power Saver overnight reset back to 1.0
        android.provider.Settings.Global.putString(context.contentResolver, "window_animation_scale", "1")
        val driftedStates = inspector.inspectSystemSettings(
            activeSnaps.associate { it.operationKey to it.id }
        )
        val driftedWin = driftedStates.first { it.definition.id == "window_anim_scale" }
        assertEquals("1.0", driftedWin.currentValue)
        assertEquals(
            "0.5",
            DeviceInspector.normalizeSettingValue(
                driftedWin.definition.key,
                activeSnaps.first { it.operationKey == "setting:global:window_animation_scale" }.appliedValue
            )
        )
        // verifyAndLockDriftedSettings restores drifted value via authorized Shizuku
        assertEquals(1, repository.verifyAndLockDriftedSettings(activeSnaps, driftedStates, emptyList()))
    }

    @Test
    fun `tieba shake ad detects over 40 components excludes launcher and requires full disablement`() = runTest {
        enableAuthorizedShizukuForTest()
        val pkg = "com.baidu.tieba"
        val launcher = "$pkg.MainActivity"
        val adActivities = (1..15).map { android.content.pm.ActivityInfo().apply { packageName = pkg; name = "com.baidu.tieba.ad.SplashAdActivity$it" } } +
            (1..12).map { android.content.pm.ActivityInfo().apply { packageName = pkg; name = "com.baidu.tbadk.core.AdActivity$it" } } +
            (1..10).map { android.content.pm.ActivityInfo().apply { packageName = pkg; name = "com.baidu.mobads.sdk.api.MobRewardVideoActivity$it" } } +
            (1..8).map { android.content.pm.ActivityInfo().apply { packageName = pkg; name = "com.bytedance.sdk.openadsdk.stub.activity.StubActivity$it" } } +
            listOf(android.content.pm.ActivityInfo().apply { packageName = pkg; name = launcher })

        val pi = android.content.pm.PackageInfo().apply {
            packageName = pkg
            activities = adActivities.toTypedArray()
            requestedPermissions = arrayOf("android.permission.HIGH_SAMPLING_RATE_SENSORS")
        }
        val pm = context.packageManager
        val detected = inspector.detectShakeAdFromPkgInfo(
            pm = pm,
            ci = pi,
            pkg = pkg,
            label = "百度贴吧",
            perms = pi.requestedPermissions!!,
            launcherComponents = setOf(launcher)
        )!!
        assertEquals(ShakeAdRiskTier.HIGH, detected.riskTier)
        assertEquals(45, detected.matchedAdComponents.size)
        assertTrue(launcher !in detected.matchedAdComponents)
        assertTrue("贴吧自研广告组件" in detected.detectedSdks)
        assertTrue("百度 TBAdK 广告引擎" in detected.detectedSdks)
        assertTrue("百度百青藤广告 SDK" in detected.detectedSdks)
        assertTrue("穿山甲广告 SDK" in detected.detectedSdks)
        assertTrue(!detected.isDisabledByTuner)

        pm.setComponentEnabledSetting(
            android.content.ComponentName(pkg, detected.matchedAdComponents.first()),
            android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
            0
        )
        val partialDetect = inspector.detectShakeAdFromPkgInfo(
            pm = pm,
            ci = pi,
            pkg = pkg,
            label = "百度贴吧",
            perms = pi.requestedPermissions!!,
            launcherComponents = setOf(launcher)
        )!!
        assertTrue(!partialDetect.isDisabledByTuner)

        detected.matchedAdComponents.forEach {
            pm.setComponentEnabledSetting(
                android.content.ComponentName(pkg, it),
                android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
                0
            )
        }
        val fullDetect = inspector.detectShakeAdFromPkgInfo(
            pm = pm,
            ci = pi,
            pkg = pkg,
            label = "百度贴吧",
            perms = pi.requestedPermissions!!,
            launcherComponents = setOf(launcher)
        )!!
        assertTrue(fullDetect.isDisabledByTuner)

        val outcome = repository.disableShakeAdBehavior(detected)
        assertTrue(outcome.success)
        val cmd = outcome.adbCommandPreview.orEmpty()
        assertTrue(cmd.contains("HIGH_SAMPLING_RATE_SENSORS ignore"))
        assertTrue(cmd.contains("for c in "))
        assertTrue(cmd.contains("SplashAdActivity15"))
        assertTrue(cmd.contains("StubActivity8"))
        assertTrue(cmd.contains("am force-stop com.baidu.tieba"))
        assertTrue(!cmd.contains(launcher))
    }

    @Test
    fun `live shizuku binder resolves ready even when official package is absent or developer options hidden`() = runTest {
        assertEquals(
            com.example.shizuku.ShizukuStatus.READY,
            ShizukuBridge.resolveStatus(binderAlive = true, permGranted = true, pkgInstalled = false)
        )
        assertEquals(
            com.example.shizuku.ShizukuStatus.PERMISSION_REQUIRED,
            ShizukuBridge.resolveStatus(binderAlive = true, permGranted = false, pkgInstalled = false)
        )
        assertEquals(
            com.example.shizuku.ShizukuStatus.SERVICE_NOT_RUNNING,
            ShizukuBridge.resolveStatus(binderAlive = false, permGranted = false, pkgInstalled = true)
        )
        assertEquals(
            com.example.shizuku.ShizukuStatus.NOT_INSTALLED,
            ShizukuBridge.resolveStatus(binderAlive = false, permGranted = false, pkgInstalled = false)
        )

        android.provider.Settings.Global.putString(context.contentResolver, "development_settings_enabled", "0")
        android.provider.Settings.Global.putString(context.contentResolver, "adb_enabled", "1")
        android.provider.Settings.Global.putString(context.contentResolver, "adb_wifi_enabled", "1")
        val settings = inspector.inspectSystemSettings(emptyMap())
        val devVisibility = settings.first { it.definition.id == "dev_settings_visibility" }
        assertEquals("0", devVisibility.currentValue)
        assertEquals(
            com.example.shizuku.ShizukuStatus.READY,
            ShizukuBridge.resolveStatus(binderAlive = true, permGranted = true, pkgInstalled = true)
        )
    }
}
