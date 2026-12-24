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
    fun `excludes qualcomm systemhelper and user carrier clients while locking onto headless plugins`() = runTest {
        enableAuthorizedShizukuForTest()
        val probe = com.example.data.engine.LiveSystemAuditProbe(
            allInstalledPackages = setOf(
                "com.qualcomm.qti.services.systemhelper",
                "com.ct.client",
                "com.chinatelecom.bestpayclient",
                "com.sinovatech.unicom.ui",
                "com.mobiletools.systemhelper",
                "com.android.systemhelper",
                "com.vendor.custom.systemhelper"
            )
        )
        val telemetry = inspector.inspectCarrierTelemetry(emptyMap(), probe)
        assertTrue(telemetry.none { it.packageName == "com.qualcomm.qti.services.systemhelper" })
        assertTrue(telemetry.none { it.packageName == "com.ct.client" })
        assertTrue(telemetry.none { it.packageName == "com.chinatelecom.bestpayclient" })
        assertTrue(telemetry.none { it.packageName == "com.sinovatech.unicom.ui" })

        val mobileToolsHelper = telemetry.firstOrNull { it.packageName == "com.mobiletools.systemhelper" }
        val knownHelper = telemetry.firstOrNull { it.packageName == "com.android.systemhelper" }
        val customHelper = telemetry.firstOrNull { it.packageName == "com.vendor.custom.systemhelper" }
        assertTrue(mobileToolsHelper != null && mobileToolsHelper.isInstalled && mobileToolsHelper.isEnabled)
        assertTrue(knownHelper != null && knownHelper.isInstalled && knownHelper.isEnabled)
        assertTrue(customHelper != null && customHelper.isInstalled && customHelper.isDynamicHeuristicHit)

        assertTrue(
            repository.stopAndDisableComponent(
                packageName = "com.mobiletools.systemhelper",
                titleZh = mobileToolsHelper!!.titleZh,
                category = OperationCategory.CARRIER_TELEMETRY
            ).success
        )
        assertTrue(repository.undoAllApplied().success)
    }

    @Test
    fun `resolves china one ui smart manager variant packages and toggles resolved target`() = runTest {
        enableAuthorizedShizukuForTest()
        val probe = com.example.data.engine.LiveSystemAuditProbe(
            allInstalledPackages = setOf(
                "com.samsung.android.sm.devicesecurity.tcm",
                "com.samsung.android.scpm",
                "com.samsung.android.sm_cn"
            )
        )
        val states = inspector.inspectSmartManagerFeatures(emptyMap(), probe)
        val sec = states.first { it.definition.id == "sm_device_security" }
        val policy = states.first { it.definition.id == "sm_cloud_policy" }
        val clean = states.first { it.definition.id == "sm_cn_clean" }

        assertTrue(sec.isInstalledOrSupported)
        assertEquals("com.samsung.android.sm.devicesecurity.tcm", sec.resolvedTarget)
        assertTrue(policy.isInstalledOrSupported)
        assertEquals("com.samsung.android.scpm", policy.resolvedTarget)
        assertTrue(clean.isInstalledOrSupported)
        assertEquals("com.samsung.android.sm_cn", clean.resolvedTarget)

        val toggleOutcome = repository.toggleSmartManagerFeature(sec, targetEnabled = false)
        assertTrue(toggleOutcome.success)
        assertTrue(toggleOutcome.adbCommandPreview.orEmpty().contains("com.samsung.android.sm.devicesecurity.tcm"))
    }

    @Test
    fun `large multi-app shake ad batch splits safely across shell chunks without timeout failure`() = runTest {
        var shellCalls = 0
        shizukuBridge.setTestExecutorForUnitTest { cmd ->
            shellCalls++
            assertTrue("Shell script chunk too large (${cmd.length})", cmd.length < 6000)
            val markerRegex = Regex("(__SHB_\\d+__):(\\d+)")
            val out = markerRegex.findAll(cmd).joinToString("\n") { m -> "${m.groupValues[1]}:${m.groupValues[2]}:0" }
            ShellExecutionResult(0, out, "")
        }

        val apps = (1..18).map { i ->
            DetectedShakeAdAppState(
                packageName = "com.example.shake$i",
                appName = "测试广告应用$i",
                riskTier = ShakeAdRiskTier.HIGH,
                detectedSdks = listOf("穿山甲广告 SDK"),
                detectedSensorPermissions = listOf("HIGH_SAMPLING_RATE_SENSORS"),
                matchedAdComponents = (1..40).map { c -> "com.bytedance.sdk.openadsdk.stub.AdActivity${i}_$c" },
                isDisabledByTuner = false
            )
        }
        val batchRes = repository.batchDisableHighRiskShakeAds(apps)
        assertTrue(batchRes.success)
        assertTrue(shellCalls > 1)
        assertEquals(18, repository.activeSnapshots.first().size)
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

    @Test
    fun `refresh rate lock sets min and peak 120Hz and restores to system initial adaptive 120Hz`() = runTest {
        val commands = mutableListOf<String>()
        shizukuBridge.setTestExecutorForUnitTest { cmd ->
            commands.add(cmd)
            ShellExecutionResult(0, "", "")
        }

        val refreshDef = OneUiCatalog.systemSettings.first { it.id == "refresh_rate_lock" }
        val lockOutcome = repository.applySystemSetting(refreshDef, "lock_120")
        assertTrue(lockOutcome.success)
        assertTrue(commands.last().contains("peak_refresh_rate 120.0"))
        assertTrue(commands.last().contains("min_refresh_rate 120.0"))

        android.provider.Settings.System.putString(context.contentResolver, "peak_refresh_rate", "120.0")
        android.provider.Settings.System.putString(context.contentResolver, "min_refresh_rate", "120.0")
        val inspectedLocked = inspector.inspectSystemSettings(
            repository.activeSnapshots.first().associate { it.operationKey to it.id }
        ).first { it.definition.id == "refresh_rate_lock" }
        assertEquals("lock_120", inspectedLocked.currentValue)
        assertTrue(inspectedLocked.isModifiedByUser)

        val snapId = repository.activeSnapshots.first().first { it.operationKey == "setting:system:min_refresh_rate" }.id
        assertTrue(repository.undoSnapshot(snapId).success)
        assertTrue(commands.last().contains("peak_refresh_rate 120.0"))
        assertTrue(commands.last().contains("min_refresh_rate 24.0"))
        assertEquals(0, repository.activeSnapshots.first().size)
    }

    @Test
    fun `restore always returns settings and permissions to stock system initial state`() = runTest {
        val cmds = mutableListOf<String>()
        shizukuBridge.setTestExecutorForUnitTest { cmd ->
            cmds.add(cmd)
            ShellExecutionResult(0, "", "")
        }

        // Pre-modify animation scale to 0.5x externally, then tune to 0.0x and restore
        android.provider.Settings.Global.putString(context.contentResolver, "window_animation_scale", "0.5")
        val animDef = OneUiCatalog.systemSettings.first { it.id == "window_anim_scale" }
        assertTrue(repository.applySystemSetting(animDef, "0.0").success)

        val snap = repository.activeSnapshots.first().first { it.operationKey == "setting:global:window_animation_scale" }
        assertEquals("1.0", snap.previousValue)
        assertTrue(snap.undoCommand.contains("window_animation_scale 1.0"))

        assertTrue(repository.undoSnapshot(snap.id).success)
        assertTrue(cmds.last().contains("window_animation_scale 1.0"))

        // Clipboard undo resets to stock default state
        assertTrue(repository.toggleClipboardPermission("com.example.clip", "ClipApp", true).success)
        val clipSnap = repository.activeSnapshots.first().first { it.operationKey == "clip:com.example.clip" }
        assertEquals("default", clipSnap.previousValue)
        assertTrue(clipSnap.undoCommand.contains("READ_CLIPBOARD default"))

        // Preferred network mode setting switches 4G/5G and restores to 26 (5G/4G auto)
        val netDef = OneUiCatalog.systemSettings.first { it.id == "preferred_network_mode" }
        assertTrue(repository.applySystemSetting(netDef, "11").success)
        val netSnap = repository.activeSnapshots.first().first { it.operationKey == "setting:global:preferred_network_mode1" }
        assertEquals("26", netSnap.previousValue)
        assertTrue(repository.undoAllApplied().success)
        assertTrue(cmds.any { it.contains("preferred_network_mode1 26") })
        assertEquals(0, repository.activeSnapshots.first().size)
    }

    @Test
    fun `repeat inspection completes quickly with static app cache reuse`() = runTest {
        enableAuthorizedShizukuForTest()
        val first = inspector.inspectAllFast(emptyMap(), shizukuBridge, forcePackageRescan = true, shizukuReady = true)
        val second = inspector.inspectAllFast(emptyMap(), shizukuBridge, forcePackageRescan = true, shizukuReady = true)
        assertEquals(first.settings.size, second.settings.size)
        assertEquals(first.smartManager.size, second.smartManager.size)
    }

    @Test
    fun `undoAllApplied emits progress isolates single failure and splits huge shake ad commands`() = runTest {
        val executedCommands = mutableListOf<String>()
        var failBroken = false
        shizukuBridge.setTestExecutorForUnitTest { cmd ->
            executedCommands.add(cmd)
            if (failBroken && cmd.contains("com.example.broken")) {
                ShellExecutionResult(-1, "", "Unknown package: com.example.broken")
            } else {
                ShellExecutionResult(0, "", "")
            }
        }

        // Insert 2 normal packages (1 failing on undo) + 1 massive shake-ad snapshot
        assertTrue(repository.stopAndDisableComponent("com.example.ok1", "正常组件1", OperationCategory.BLOATWARE_AD).success)
        assertTrue(repository.stopAndDisableComponent("com.example.broken", "已卸载组件", OperationCategory.BLOATWARE_AD).success)
        val bigShakeApp = DetectedShakeAdAppState(
            packageName = "com.example.megashake",
            appName = "大体积摇一摇应用",
            riskTier = ShakeAdRiskTier.HIGH,
            detectedSdks = listOf("穿山甲广告 SDK"),
            detectedSensorPermissions = listOf("HIGH_SAMPLING_RATE_SENSORS"),
            matchedAdComponents = (1..60).map { c -> "com.bytedance.sdk.openadsdk.stub.activity.AdActivity_$c" },
            isDisabledByTuner = false
        )
        assertTrue(repository.disableShakeAdBehavior(bigShakeApp).success)
        executedCommands.clear()
        failBroken = true

        val progressEvents = mutableListOf<com.example.data.engine.RestoreProgressState>()
        val outcome = repository.undoAllApplied(onProgress = { progressEvents.add(it) })

        assertTrue(outcome.success)
        assertTrue(outcome.messageZh.contains("2/3"))
        assertTrue(progressEvents.isNotEmpty())
        assertTrue(progressEvents.first().isRunning)
        assertEquals(3, progressEvents.first().total)
        val terminal = progressEvents.last()
        assertTrue(terminal.finished)
        assertFalse(terminal.isRunning)
        assertEquals(2, terminal.succeeded)
        assertEquals(1, terminal.failed)
        assertEquals(listOf("停用组件 · 已卸载组件"), terminal.failedTitles)

        // Ensure compound shake-ad undo command was split into multiple smaller calls
        assertTrue("Expected shake-ad undo to be split into > 1 segments", executedCommands.count { it.contains("com.example.megashake") } > 1)
        assertEquals(1, repository.activeSnapshots.first().size)
        assertEquals("com.example.broken", repository.activeSnapshots.first().first().targetIdentifier)
    }

    @Test
    fun `undoAllApplied supports clean cancellation between items`() = runTest {
        enableAuthorizedShizukuForTest()
        assertTrue(repository.stopAndDisableComponent("com.example.a", "A", OperationCategory.BLOATWARE_AD).success)
        assertTrue(repository.stopAndDisableComponent("com.example.b", "B", OperationCategory.BLOATWARE_AD).success)
        assertTrue(repository.stopAndDisableComponent("com.example.c", "C", OperationCategory.BLOATWARE_AD).success)

        var seenCompleted = 0
        val events = mutableListOf<com.example.data.engine.RestoreProgressState>()
        val outcome = repository.undoAllApplied(
            onProgress = { p ->
                events.add(p)
                if (p.isRunning && p.completed > seenCompleted) seenCompleted = p.completed
            },
            isCancelled = { seenCompleted >= 1 }
        )

        assertTrue(outcome.success)
        assertTrue(events.last().cancelled)
        assertTrue(events.last().finished)
        assertEquals(1, events.last().succeeded)
        assertEquals(2, repository.activeSnapshots.first().size)
    }

    @Test
    fun `catalog removes outdated 8_5 labels and splitBatchChunks isolates oversized commands`() {
        assertTrue(OneUiCatalog.presets.none { it.titleZh.contains("8.5") || it.subtitleZh.contains("8.5") })
        assertTrue(OneUiCatalog.systemSettings.none { it.titleZh.contains("8.5") || it.descriptionZh.contains("8.5") })
        assertTrue(OneUiCatalog.smartManagerFeatures.none { it.titleZh.contains("8.5") || it.subtitleZh.contains("8.5") })

        val commands = List(10) { "echo short_$it" } + listOf("x".repeat(1200)) + listOf("echo tail")
        val chunks = ShizukuBridge.splitBatchChunks(commands, maxItemsPerChunk = 6, maxCharsPerChunk = 1800)
        assertTrue(chunks.all { it.size <= 6 })
        // Oversized command at index 10 must be isolated alone in its own chunk
        val bigChunk = chunks.first { 10 in it }
        assertEquals(listOf(10), bigChunk)
        assertEquals((0..11).toList(), chunks.flatten())

        val compound = "cmd appops set pkg A default; for c in 'pkg/Comp1' 'pkg/Comp2'; do echo \$c; done; " + "y".repeat(950)
        val segs = TunerRepository.splitUndoSegments(compound)
        assertEquals(3, segs.size)
        assertEquals("cmd appops set pkg A default", segs[0])
    }
}
