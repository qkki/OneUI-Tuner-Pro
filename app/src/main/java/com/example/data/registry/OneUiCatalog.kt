package com.example.data.registry

enum class SettingNamespace(val cliName: String, val labelZh: String) { GLOBAL("global", "Global 全局"), SECURE("secure", "Secure 安全"), SYSTEM("system", "System 系统") }
enum class SettingSubcategory(val labelZh: String) { HIDE_DECLUTTER("隐藏与精简"), ANIMATION_TOUCH("动画与交互"), PRIVACY_NETWORK("隐私与省电") }
data class SettingOption(val value: String, val labelZh: String)
data class SystemSettingDefinition(val id: String, val namespace: SettingNamespace, val key: String, val titleZh: String, val descriptionZh: String, val subcategory: SettingSubcategory, val options: List<SettingOption>, val recommendedValue: String, val defaultFallbackValue: String, val supportsDirectSystemWrite: Boolean = false, val isOneUiSpecific: Boolean = false)
enum class ComponentRiskLevel(val labelZh: String) { SAFE("安全停用"), CAUTION("谨慎停用") }
enum class BloatCategory(val labelZh: String) { SAMSUNG_PREINSTALLED("国行三星预装"), AD_PUSH_SERVICE("广告与推送组件") }
data class BloatwareEntry(val packageName: String, val titleZh: String, val category: BloatCategory, val riskLevel: ComponentRiskLevel, val descriptionZh: String)
data class TelemetryEntry(val packageName: String, val titleZh: String, val carrierOrSourceZh: String, val riskLevel: ComponentRiskLevel, val behaviorZh: String)
data class TuningPreset(val id: String, val titleZh: String, val subtitleZh: String, val settingIdsAndValues: List<Pair<String, String>>, val targetPackagesToDisable: List<String>)
data class AdSdkSignature(val prefix: String, val sdkNameZh: String)
enum class SmartManagerControlType(val labelZh: String) { PACKAGE_COMPONENT("独立组件开关"), SETTING_SWITCH("系统策略开关") }
data class SmartManagerFeatureDef(val id: String, val titleZh: String, val subtitleZh: String, val controlType: SmartManagerControlType, val targetKeyOrPackage: String, val settingNamespace: SettingNamespace? = null, val enabledValue: String = "1", val disabledValue: String = "0", val defaultEnabled: Boolean = true, val riskLevel: ComponentRiskLevel = ComponentRiskLevel.SAFE, val candidatePackages: List<String> = listOf(targetKeyOrPackage))

private fun opt(v: String, l: String) = SettingOption(v, l)
private fun s(id: String, ns: SettingNamespace, k: String, t: String, d: String, sub: SettingSubcategory, o: List<SettingOption>, rec: String, def: String, direct: Boolean = false, oneUi: Boolean = false) = SystemSettingDefinition(id, ns, k, t, d, sub, o, rec, def, direct, oneUi)
private fun b(p: String, t: String, c: BloatCategory, r: ComponentRiskLevel, d: String) = BloatwareEntry(p, t, c, r, d)
private fun t(p: String, t: String, src: String, r: ComponentRiskLevel, d: String) = TelemetryEntry(p, t, src, r, d)
private fun sm(id: String, t: String, s: String, type: SmartManagerControlType, key: String, ns: SettingNamespace? = null, defOn: Boolean = true, r: ComponentRiskLevel = ComponentRiskLevel.SAFE, candidates: List<String> = listOf(key)) = SmartManagerFeatureDef(id, t, s, type, key, ns, defaultEnabled = defOn, riskLevel = r, candidatePackages = candidates)

object OneUiCatalog {
    private val animOpts = listOf(opt("0.0", "关闭动画 (0.0x)"), opt("0.5", "极速响应 (0.5x)"), opt("0.85", "丝滑均衡 (0.85x)"), opt("1.0", "系统默认 (1.0x)"))

    val systemSettings: List<SystemSettingDefinition> = listOf(
        s("marketing_info", SettingNamespace.SYSTEM, "marketing_info_enabled", "隐藏三星营销与推广信息", "关闭国行 One UI 系统内接收营销活动及弹窗推广的底层开关。", SettingSubcategory.HIDE_DECLUTTER, listOf(opt("0", "已隐藏 (0)"), opt("1", "允许接收 (1)")), "0", "1", direct = true, oneUi = true),
        s("error_log_agree", SettingNamespace.SYSTEM, "samsung_errorlog_agree", "停用三星系统错误日志回传", "撤回自动向三星服务器发送设备异常诊断日志的授权状态。", SettingSubcategory.HIDE_DECLUTTER, listOf(opt("0", "已关闭 (0)"), opt("1", "已启用 (1)")), "0", "1", direct = true, oneUi = true),
        s("status_bar_blacklist", SettingNamespace.SECURE, "icon_blacklist", "隐藏状态栏冗余与集成电池图标", "隐藏 VoLTE/HD/VPN/闹钟，或在 One UI 8.5 集成电池胶囊下直接隐藏 battery 控件。", SettingSubcategory.HIDE_DECLUTTER, listOf(opt("volte,ims_volte,hd_call,vpn,alarm_clock", "隐藏 VoLTE/VPN/闹钟"), opt("volte,ims_volte,hd_call,vpn,alarm_clock,battery", "同时隐藏集成电池图标"), opt("battery", "仅隐藏集成电池图标"), opt("", "显示全部默认图标")), "volte,ims_volte,hd_call,vpn,alarm_clock", "", oneUi = true),
        s("ram_plus_tuning", SettingNamespace.GLOBAL, "ram_expand_size_list", "One UI RAM Plus 虚拟内存策略", "调节国行三星虚拟内存扩展档位（0 表示关闭额外 Swap 写入以延长闪存寿命）。", SettingSubcategory.HIDE_DECLUTTER, listOf(opt("0", "关闭 (0 GB)"), opt("2048", "轻量 (2 GB)"), opt("4096", "标准 (4 GB)"), opt("8192", "扩展 (8 GB)")), "0", "4096", oneUi = true),
        s("oneui_bixby_gesture", SettingNamespace.SECURE, "assist_gesture_enabled", "隐藏侧滑/手势唤醒助手入口", "防止全面屏手势误触底部角唤醒 Bixby 或语音助手。", SettingSubcategory.HIDE_DECLUTTER, listOf(opt("0", "已隐藏 (0)"), opt("1", "已开启 (1)")), "0", "1", oneUi = true),
        s("dev_settings_visibility", SettingNamespace.GLOBAL, "development_settings_enabled", "系统设置中“开发者选项”显隐", "隐藏设置底部开发者选项入口，避免第三方金融/政企应用检测提示。", SettingSubcategory.HIDE_DECLUTTER, listOf(opt("0", "隐藏入口 (0)"), opt("1", "显示入口 (1)")), "1", "1"),
        s("window_anim_scale", SettingNamespace.GLOBAL, "window_animation_scale", "窗口动画缩放倍速", "微调 One UI 8.5 应用弹窗及窗口打开关闭动画速度。", SettingSubcategory.ANIMATION_TOUCH, animOpts, "0.5", "1.0"),
        s("transition_anim_scale", SettingNamespace.GLOBAL, "transition_animation_scale", "过渡动画缩放倍速", "控制页面切换转场动画时长，0.5x 可显著提升跟手感。", SettingSubcategory.ANIMATION_TOUCH, animOpts, "0.5", "1.0"),
        s("animator_duration_scale", SettingNamespace.GLOBAL, "animator_duration_scale", "动画程序时长缩放", "调节控件状态切换、下拉控制中心和指纹波纹等内部动画速度。", SettingSubcategory.ANIMATION_TOUCH, animOpts, "0.5", "1.0"),
        s("haptic_feedback", SettingNamespace.SYSTEM, "haptic_feedback_enabled", "系统导航与触控震动反馈", "直接调整系统级触控震动开关（支持免 Shizuku 直接修改）。", SettingSubcategory.ANIMATION_TOUCH, listOf(opt("1", "开启震动 (1)"), opt("0", "关闭震动 (0)")), "1", "1", direct = true),
        s("refresh_rate_lock", SettingNamespace.SYSTEM, "min_refresh_rate", "屏幕刷新率锁定 (120Hz / 自适应)", "同时锁定 min/peak_refresh_rate，支持强锁 120Hz、省电 96Hz 或恢复自适应（支持免无线调试系统直写）。", SettingSubcategory.ANIMATION_TOUCH, listOf(opt("lock_120", "强制锁定 120Hz"), opt("lock_96", "锁定 96Hz"), opt("adaptive_120", "自适应 120Hz (初始)"), opt("lock_60", "锁定 60Hz (续航)")), "lock_120", "adaptive_120", direct = true, oneUi = true),
        s("screen_timeout", SettingNamespace.SYSTEM, "screen_off_timeout", "屏幕自动熄屏时间微调", "快捷设定屏幕无操作自动锁定时间，支持系统设置直写与一键还原。", SettingSubcategory.ANIMATION_TOUCH, listOf(opt("30000", "30 秒"), opt("60000", "1 分钟"), opt("120000", "2 分钟"), opt("300000", "5 分钟")), "60000", "30000", direct = true),
        s("cached_apps_freezer", SettingNamespace.GLOBAL, "cached_apps_freezer", "暂停执行已缓存应用 (墓碑省电)", "在底层 cgroup 冻结已退到后台的缓存进程，消除后台 CPU 空转与唤醒耗电。", SettingSubcategory.PRIVACY_NETWORK, listOf(opt("enabled", "强制开启冻结"), opt("device_default", "跟随系统默认"), opt("disabled", "关闭冻结")), "enabled", "device_default"),
        s("preferred_network_mode", SettingNamespace.GLOBAL, "preferred_network_mode1", "移动信号 5G / 4G 网络模式偏好", "在系统微调中切换主卡首选网络制式，支持 Shizuku 或已授 WRITE_SECURE_SETTINGS 直改并随时还原初始。", SettingSubcategory.PRIVACY_NETWORK, listOf(opt("26", "5G/4G 自动 (初始)"), opt("11", "锁定 4G (LTE Only)"), opt("23", "仅 5G (NR Only)")), "26", "26", oneUi = true),
        s("low_power_mode", SettingNamespace.GLOBAL, "low_power", "系统省电模式全局开关", "开启后限制后台同步、传感器高频唤醒及非必要动画，显著延长续航。", SettingSubcategory.PRIVACY_NETWORK, listOf(opt("1", "开启省电模式 (1)"), opt("0", "关闭省电模式 (0)")), "1", "0"),
        s("app_auto_restriction", SettingNamespace.GLOBAL, "app_auto_restriction_enabled", "后台高耗电自动限制", "自动收紧异常耗电与高频唤醒后台应用的运行配额。", SettingSubcategory.PRIVACY_NETWORK, listOf(opt("true", "自动限制 (true)"), opt("false", "关闭限制 (false)")), "true", "true"),
        s("private_dns", SettingNamespace.GLOBAL, "private_dns_mode", "加密私人 DNS 模式", "减少运营商 DNS 劫持与明文域名嗅探，国行可配合国内 DoT 服务器。", SettingSubcategory.PRIVACY_NETWORK, listOf(opt("opportunistic", "自动尝试加密"), opt("off", "关闭私人 DNS"), opt("hostname", "指定加密主机")), "opportunistic", "opportunistic"),
        s("wifi_scan_always", SettingNamespace.GLOBAL, "wifi_scan_always_enabled", "关闭 WLAN 后台随时扫描", "即使关闭 Wi-Fi 开关仍阻止后台定位与商业 Wi-Fi 探测扫描，省电且防追踪。", SettingSubcategory.PRIVACY_NETWORK, listOf(opt("0", "禁止后台扫描 (0)"), opt("1", "允许随时扫描 (1)")), "0", "1"),
        s("ble_scan_always", SettingNamespace.GLOBAL, "ble_scan_always_enabled", "关闭蓝牙低功耗随时扫描", "减少附近信标探测及后台位置蓝牙扫描带来的电量消耗。", SettingSubcategory.PRIVACY_NETWORK, listOf(opt("0", "禁止蓝牙扫描 (0)"), opt("1", "允许蓝牙扫描 (1)")), "0", "1"),
        s("limit_ad_tracking", SettingNamespace.SECURE, "limit_ad_tracking", "限制系统广告追踪标识", "向内置服务及广告框架声明拒绝跨应用个性化广告画像跟踪。", SettingSubcategory.PRIVACY_NETWORK, listOf(opt("1", "限制广告追踪 (1)"), opt("0", "允许广告追踪 (0)")), "1", "0"),
        s("clipboard_access_toast", SettingNamespace.SECURE, "clipboard_show_access_notifications", "剪贴板读取实时气泡提醒", "任何应用在后台或前台读取剪贴板时立即弹出系统提示，配合单应用禁止读取更安心。", SettingSubcategory.PRIVACY_NETWORK, listOf(opt("1", "开启提醒 (1)"), opt("0", "关闭提醒 (0)")), "1", "1")
    )

    val bloatwareRegistry: List<BloatwareEntry> = listOf(
        b("com.samsung.android.rubin.app", "三星个性化定制服务 (Customization Service)", BloatCategory.AD_PUSH_SERVICE, ComponentRiskLevel.SAFE, "收集日常使用习惯用于情境推荐和广告定向，停用后大幅降低唤醒与信息流推送。"),
        b("com.samsung.android.push", "三星推送服务 (Samsung Push Service)", BloatCategory.AD_PUSH_SERVICE, ComponentRiskLevel.SAFE, "向国行三星预装应用推送营销角标及活动通知的常驻推送通道。"),
        b("com.samsung.android.smartsuggestions", "智能建议与桌面推荐组件", BloatCategory.AD_PUSH_SERVICE, ComponentRiskLevel.SAFE, "在负一屏或桌面小组件生成行为预测与推广卡片。"),
        b("com.samsung.android.ads.adservices", "三星系统广告框架服务", BloatCategory.AD_PUSH_SERVICE, ComponentRiskLevel.SAFE, "为系统内置商店、天气及浏览器提供广告投放与归因能力。"),
        b("com.samsung.android.app.spage", "Samsung Free / 国行负一屏资讯", BloatCategory.AD_PUSH_SERVICE, ComponentRiskLevel.SAFE, "桌面最左侧资讯流与热点广告聚合页面，停用不影响桌面主体运行。"),
        b("com.samsung.android.app.tips", "三星使用技巧 (Tips)", BloatCategory.SAMSUNG_PREINSTALLED, ComponentRiskLevel.SAFE, "新手引导与系统功能推荐弹出组件。"),
        b("com.samsung.android.game.gamehome", "三星游戏中心 (Gaming Hub)", BloatCategory.SAMSUNG_PREINSTALLED, ComponentRiskLevel.SAFE, "内置联运游戏分发与开屏推荐中心（停用不影响 Game Booster 性能调度）。"),
        b("com.samsung.android.bixby.agent", "Bixby 语音助手主程序", BloatCategory.SAMSUNG_PREINSTALLED, ComponentRiskLevel.CAUTION, "Bixby 语音交互主模块，停用后侧边按键长按需在系统设置改为电源菜单。"),
        b("com.samsung.android.bixby.wakeup", "Bixby 语音唤醒监听", BloatCategory.SAMSUNG_PREINSTALLED, ComponentRiskLevel.SAFE, "低功耗麦克风关键词唤醒监听进程，不使用语音唤醒可安全停用。"),
        b("com.samsung.android.bixbyvision.framework", "Bixby 视觉识别引擎", BloatCategory.SAMSUNG_PREINSTALLED, ComponentRiskLevel.SAFE, "相机内嵌识图购物/扫码框架组件。"),
        b("com.samsung.android.visionintelligence", "视觉智能后台服务", BloatCategory.SAMSUNG_PREINSTALLED, ComponentRiskLevel.SAFE, "配合 Bixby 视觉的场景识别常驻组件。"),
        b("com.samsung.android.ardrawing", "AR 涂鸦 (AR Doodle)", BloatCategory.SAMSUNG_PREINSTALLED, ComponentRiskLevel.SAFE, "相机 AR 空间绘图扩展应用。"),
        b("com.samsung.android.app.dressroom", "AR 虚拟形象工坊", BloatCategory.SAMSUNG_PREINSTALLED, ComponentRiskLevel.SAFE, "动态萌拍虚拟形象预装组件。"),
        b("com.samsung.android.kidsinstaller", "三星儿童模式安装器", BloatCategory.SAMSUNG_PREINSTALLED, ComponentRiskLevel.SAFE, "控制中心内置“儿童空间”快捷下载引导组件。"),
        b("com.samsung.android.mapsagent", "国行生活黄页与地图代理", BloatCategory.SAMSUNG_PREINSTALLED, ComponentRiskLevel.SAFE, "国行系统内置商家位置与生活服务推荐代理。"),
        b("com.baidu.searchbox.samsung", "国行定制百度搜索组件", BloatCategory.AD_PUSH_SERVICE, ComponentRiskLevel.SAFE, "国行三星内置桌面搜索及浏览器默认推广引擎。"),
        b("com.sohu.inputmethod.sogou.samsung", "三星定制版搜狗输入法", BloatCategory.SAMSUNG_PREINSTALLED, ComponentRiskLevel.CAUTION, "国行预装输入法（请确保已启用其他输入法后再停用）。"),
        b("com.sec.android.app.samsungapps", "三星应用商店推广与更新服务", BloatCategory.SAMSUNG_PREINSTALLED, ComponentRiskLevel.CAUTION, "国行应用分发中心（若需更新 One UI 系统内置组件可保留或按需还原启用）。"),
        b("com.samsung.android.spay", "三星钱包 (Samsung Pay)", BloatCategory.SAMSUNG_PREINSTALLED, ComponentRiskLevel.CAUTION, "交通卡/门禁卡/NFC 支付应用，不使用三星钱包时可停用减少后台驻留。"),
        b("com.baidu.android.pushservice", "百度推送组件", BloatCategory.AD_PUSH_SERVICE, ComponentRiskLevel.SAFE, "第三方及预装应用附带的百度静默推送通道。"),
        b("com.bytedance.sdk.openadsdk", "穿山甲广告 SDK 独立进程", BloatCategory.AD_PUSH_SERVICE, ComponentRiskLevel.SAFE, "信息流与开屏广告投放模块。"),
        b("com.qq.e.ads", "优量汇广告组件", BloatCategory.AD_PUSH_SERVICE, ComponentRiskLevel.SAFE, "移动广告联盟展示及唤醒组件。")
    )

    val carrierTelemetryRegistry: List<TelemetryEntry> = listOf(
        t("com.sec.android.diagmonagent", "DiagMonAgent 诊断监控遥测代理", "三星系统遥测", ComponentRiskLevel.SAFE, "周期性收集应用崩溃、电量曲线与硬件运行诊断报告并上传服务器。"),
        t("com.samsung.android.dqagent", "Device Quality Agent 设备质量回传", "三星系统遥测", ComponentRiskLevel.SAFE, "监测基带信号、Wi-Fi 吞吐与设备温度统计并定时上报质量日志。"),
        t("com.samsung.android.sdm.config", "SDM 运营商设备管理配置组件", "运营商/OMC", ComponentRiskLevel.SAFE, "根据插入的 SIM 卡向运营商配置服务器拉取并下发网络参数策略。"),
        t("com.samsung.android.app.omcagent", "OMC 运营商定制包下载代理", "国行 CSC / 运营商", ComponentRiskLevel.SAFE, "检测 SIM 卡变更后自动静默安装运营商预置应用与配置。"),
        t("com.samsung.android.cidmanager", "CID 运营商区域识别管理", "国行 CSC / 运营商", ComponentRiskLevel.CAUTION, "识别插入 SIM 卡归属运营商（CHC/CHM/CHU/CTC），切卡时触发配置重载。"),
        t("com.wssyncmldm", "OMA-DM 系统与运营商远程同步服务", "FOTA / 运营商 DM", ComponentRiskLevel.CAUTION, "后台轮询系统固件更新与运营商设备管理指令（停用可阻止静默检测更新）。"),
        t("com.sec.android.soagent", "Software Update Agent 软件更新代理", "系统更新遥测", ComponentRiskLevel.CAUTION, "向更新服务器汇报当前 ROM 版本、CSC 区域及设备激活状态。"),
        t("com.samsung.android.beaconmanager", "BeaconManager 蓝牙信标探测服务", "近场感知遥测", ComponentRiskLevel.SAFE, "后台监听周围 BLE 商业信标广播并唤醒关联服务。"),
        t("com.samsung.android.ipsgeofence", "IPS 地理围栏位置监听服务", "位置场景遥测", ComponentRiskLevel.SAFE, "在后台维护地理围栏触发器以推送场景化通知与服务卡片。"),
        t("com.cmcc.mid.softsim", "中国移动 SoftSIM / 号卡认证代理", "中国移动 CMCC", ComponentRiskLevel.SAFE, "移动一键认证与 SIM 卡状态检测后台组件。"),
        t("com.chinatelecom.esim", "中国电信 eSIM / 自注册遥测", "中国电信 CTCC", ComponentRiskLevel.CAUTION, "开卡与换卡时自动向电信自注册平台上报设备 IMEI 与网络状态。"),
        t("com.mobiletools.systemhelper", "MobileTools SystemHelper 运营商采集插件", "运营商 DM / 反诈插件", ComponentRiskLevel.CAUTION, "无桌面图标的国行系统级运营商终端采集组件（已精准排除高通底层系统服务）。"),
        t("com.android.systemhelper", "SystemHelper 运营商反诈与系统辅助插件", "运营商反诈 / SystemHelper", ComponentRiskLevel.CAUTION, "国行机型与运营商下发的无图标后台辅助/反诈插件，支持随时冻结与还原。"),
        t("com.samsung.android.systemhelper", "三星定制 SystemHelper 插件", "运营商反诈 / SystemHelper", ComponentRiskLevel.CAUTION, "面向国行 One UI 渠道的 SystemHelper 后台服务组件。"),
        t("com.sec.android.systemhelper", "SEC SystemHelper 后台服务", "运营商反诈 / SystemHelper", ComponentRiskLevel.CAUTION, "系统关联的无图标 SystemHelper 服务模块。"),
        t("com.cmcc.systemhelper", "中国移动 SystemHelper 插件", "中国移动 / 反诈插件", ComponentRiskLevel.SAFE, "移动渠道关联的无图标系统辅助与反诈检测组件。"),
        t("com.chinaunicom.systemhelper", "中国联通 SystemHelper 插件", "中国联通 / 反诈插件", ComponentRiskLevel.SAFE, "联通渠道关联的无图标系统辅助与反诈检测组件。"),
        t("com.chinatelecom.systemhelper", "中国电信 SystemHelper 插件", "中国电信 / 反诈插件", ComponentRiskLevel.SAFE, "电信渠道关联的无图标系统辅助与反诈检测组件。"),
        t("com.samsung.android.antifraud", "三星内置反诈检测组件", "反诈插件 / 安全策略", ComponentRiskLevel.CAUTION, "系统内嵌网络/应用风控与反诈上报服务组件。")
    )

    val presets: List<TuningPreset> = listOf(
        TuningPreset("preset_clean_privacy", "国行纯净隐私预设", "关闭营销推送、错误日志、广告追踪与安全遥测代理，全程可一键还原", listOf("marketing_info" to "0", "error_log_agree" to "0", "limit_ad_tracking" to "1", "wifi_scan_always" to "0", "ble_scan_always" to "0"), listOf("com.samsung.android.rubin.app", "com.samsung.android.push", "com.samsung.android.ads.adservices", "com.sec.android.diagmonagent", "com.samsung.android.dqagent")),
        TuningPreset("preset_deep_battery", "深度省电与墓碑续航预设", "开启缓存进程冻结、后台高耗电限制、关闭后台 Wi-Fi/BLE 扫描并停用唤醒型遥测", listOf("cached_apps_freezer" to "enabled", "app_auto_restriction" to "true", "wifi_scan_always" to "0", "ble_scan_always" to "0"), listOf("com.sec.android.diagmonagent", "com.samsung.android.dqagent", "com.samsung.android.beaconmanager", "com.samsung.android.ipsgeofence")),
        TuningPreset("preset_snappy_oneui", "One UI 8.5 极速响应预设", "三项系统动画设为 0.5x，隐藏冗余状态栏图标，丝滑兼顾续航", listOf("window_anim_scale" to "0.5", "transition_anim_scale" to "0.5", "animator_duration_scale" to "0.5", "status_bar_blacklist" to "volte,ims_volte,hd_call,vpn,alarm_clock"), listOf("com.samsung.android.app.tips", "com.samsung.android.smartsuggestions"))
    )

    val shakeAdSdkSignatures: List<AdSdkSignature> = listOf(
        "com.baidu.tieba.ad" to "贴吧自研广告组件", "com.baidu.tieba.splash" to "贴吧开屏/摇一摇广告", "com.baidu.tbadk" to "百度 TBAdK 广告引擎",
        "com.baidu.mobad" to "百度百青藤广告 SDK", "com.baidu.unionads" to "百度联盟广告 SDK",
        "com.bytedance.sdk.openadsdk" to "穿山甲广告 SDK", "com.bytedance.pangle" to "穿山甲 Pangle 广告插件", "com.bytedance.sdk.dp" to "字节聚合广告 SDK", "com.ss.android.ad" to "巨量引擎广告组件",
        "com.qq.e." to "优量汇 (广点通) SDK", "com.kwad.sdk" to "快手联盟广告 SDK", "com.kuaishou.ad" to "快手开屏广告组件",
        "com.sigmob" to "Sigmob 广告 SDK", "com.beizi" to "倍孜 (BeiZi) 摇一摇广告 SDK", "com.jd.ad" to "京东开屏广告 SDK",
        "com.anythink" to "TopOn 聚合广告 SDK", "com.mbridge" to "Mintegral 广告 SDK", "com.tanx" to "阿里 Tanx 广告 SDK",
        "com.alimm.tanx" to "阿里妈妈 Tanx 摇一摇 SDK", "com.octopus.ad" to "章鱼摇一摇广告 SDK", "com.windmill.sdk" to "ToBid/Windmill 广告 SDK",
        "com.tobid" to "ToBid 聚合广告 SDK", "com.fusion.ad" to "Fusion 聚合广告 SDK", "com.huawei.hms.ads" to "华为鲸鸿动能 SDK",
        "com.vivo.mobilead" to "vivo 广告 SDK", "com.opos.mobad" to "OPPO 广告 SDK"
    ).map { AdSdkSignature(it.first, it.second) }

    val smartManagerFeatures: List<SmartManagerFeatureDef> = listOf(
        sm("sm_device_security", "设备保护与安全扫描引擎", "控制国行智能管理器内置病毒/安装包云端扫描组件（自动兼容 tcm/cn/标准版包名）。", SmartManagerControlType.PACKAGE_COMPONENT, "com.samsung.android.sm.devicesecurity", candidates = listOf("com.samsung.android.sm.devicesecurity.tcm", "com.samsung.android.sm.devicesecurity.cn", "com.samsung.android.sm.devicesecurity")),
        sm("sm_cloud_policy", "智能管理器云端策略同步 (SCPM / SM Policy)", "管控向三星服务器定期拉取后台限制名单、流量校准与耗电策略的后台代理。", SmartManagerControlType.PACKAGE_COMPONENT, "com.samsung.android.sm.policy", candidates = listOf("com.samsung.android.sm.policy", "com.samsung.android.scpm", "com.samsung.android.sm.policymanager")),
        sm("sm_cn_clean", "国行定制垃圾清理与加速引擎", "独立开关国行版智能管理器集成的存储扫描/垃圾清理扩展包 (sm_cn / cleaner)。", SmartManagerControlType.PACKAGE_COMPONENT, "com.samsung.android.sm_cn", candidates = listOf("com.samsung.android.sm_cn", "com.samsung.android.sm.cleaner", "com.samsung.android.cleanengine", "com.samsung.android.sm.cn")),
        sm("sm_adaptive_battery", "自适应电池与未使用应用自动休眠", "控制智能管理器根据使用频率自动将应用放入深度休眠队列的开关。", SmartManagerControlType.SETTING_SWITCH, "adaptive_battery_management_enabled", SettingNamespace.GLOBAL, defOn = true),
        sm("sm_app_standby", "智能管理器应用待机分级 (App Standby)", "关闭后可避免即时通讯或工具类应用被系统静默降级延迟收消息。", SmartManagerControlType.SETTING_SWITCH, "app_standby_enabled", SettingNamespace.GLOBAL, defOn = true),
        sm("sm_enhanced_processing", "智能管理器「增强处理」性能调度", "独立开启或关闭 One UI 8.5 更高 CPU 响应调度（非游戏应用更跟手）。", SmartManagerControlType.SETTING_SWITCH, "sem_enhanced_processing", SettingNamespace.GLOBAL, defOn = false),
        sm("sm_auto_restart", "自动优化与定时自动重启", "独立启用或停用智能管理器夜间自动清理并重启设备的调度策略。", SmartManagerControlType.SETTING_SWITCH, "auto_restart_enabled", SettingNamespace.SYSTEM, defOn = false),
        sm("sm_core_suite", "三星智能管理器主界面与常驻服务", "总控智能管理器主包（停用将隐藏电池/存储/内存卡片，建议优先仅关闭上方子模块）。", SmartManagerControlType.PACKAGE_COMPONENT, "com.samsung.android.lool", r = ComponentRiskLevel.CAUTION, candidates = listOf("com.samsung.android.lool", "com.samsung.android.sm_cn", "com.samsung.android.sm"))
    )
}
