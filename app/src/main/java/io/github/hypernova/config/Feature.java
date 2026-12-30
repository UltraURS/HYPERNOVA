package io.github.hypernova.config;

import java.util.Set;

public enum Feature {
    DESKTOP_ICONS("desktop_custom_icons", "自定义桌面图标和名称", "长按桌面应用，点编辑修改名称或从相册裁剪图标。四种尺寸独立保存，未设置图片时显示默认图标。需勾选系统桌面和主题壁纸。", "com.miui.home", "com.android.thememanager"),
    TRAFFIC("traffic_daily_usage", "今日移动流量", "在移动数据磁贴标题显示今日用量，保留开关状态。全部移动网络，不含 Wi-Fi。", "com.android.systemui"),
    OTA_ENTRY("ota_hide_device_entry", "隐藏系统更新条目", "仅隐藏设置中 miui_updater 对应条目；不包含搜索、通知或更新请求阻断。", "com.android.settings"),
    RESET_ENTRY("reset_hide_device_entry", "隐藏恢复出厂入口", "隐藏“我的设备”、底部推荐及设置搜索中的对应结果；不阻断实际重置。", "com.android.settings"),
    NOTIFICATION_CONTROLS("notification_item_controls", "通知锁定与置顶", "长按通知，在“更多设置”两侧选择锁定或置顶。各保留一条通知；置顶条目独立显示，点击取消立即恢复。", "com.android.systemui"),
    NOTIFICATION_CLEAR_ALL("notification_clear_all", "通知中心一键清理", "竖屏时在通知中心底部居中显示清理按钮，横屏时移到右侧中部。保留锁定及系统不可清除的通知，单独置顶不阻止清理。", "com.android.systemui"),
    SIDEBAR_GESTURE("sidebar_back_gesture", "屏幕边缘返回手势呼出侧边栏", "左右两侧返回手势的系统震动后开始计时，到期再次震动并切换图标，松手呼出、回划取消。需先开启系统侧边栏，并勾选系统桌面与手机管家作用域。", "com.miui.home", "com.miui.securitycenter"),
    SIDEBAR_HIDE_TRIGGER("sidebar_hide_native_trigger", "隐藏系统侧边栏触发条", "隐藏并禁用原生触发条的触摸区域，保留侧边栏服务和面板；可配合返回手势呼出，普通返回仍由系统处理。", "com.miui.securitycenter"),
    CALENDAR_ADS("calendar_block_ads", "屏蔽日历广告", "阻止日历的专用广告请求，并屏蔽推广及缓存广告卡片；保留日程、节日和普通日历请求。", "com.android.calendar"),
    WEATHER_ADS("weather_block_ads", "屏蔽天气广告", "阻止天气的专用广告请求，隐藏预报广告并过滤缓存及共用内容中的广告卡片；保留天气预报、空气质量和普通内容。", "com.miui.weather2"),
    HEALTH_FORCE_UPDATE("health_hide_force_update", "屏蔽强制更新弹窗", "跳过小米运动健康中只有“下载并更新”按钮的 App 更新提示。仍可在应用内手动检查更新。", "com.mi.health"),
    STK_WELCOME("stk_hide_welcome", "屏蔽运营商欢迎弹窗", "过滤 USIM 卡应用在开机时显示的运营商欢迎提示，例如“尊敬的用户，感谢您使用中国移动”。", "com.android.stk"),
    SIDEBAR_SWIPE_CLOSE("sidebar_swipe_close", "侧边栏向外滑动收回", "在侧边栏应用列表上向所在屏幕边缘滑动，松手复用系统动画收回；左侧向左、右侧向右，保留纵向滚动与长按拖动。", "com.miui.securitycenter"),
    CORNER_WHEEL("corner_freeform_wheel", "竖屏底角斜划", "竖屏时触碰屏幕左下角或右下角并斜向内划呼出四分之一圆环，松手打开小窗；移至底部或侧边灰色提示条可顺/逆时针闭环转动，悬停 1 秒可收藏（排在最前）或取消收藏。", "com.miui.home"),
    CORNER_WHEEL_LANDSCAPE("corner_freeform_wheel_landscape", "横屏底角斜划", "横屏时触碰屏幕左下角或右下角边缘并斜向内划呼出四分之一圆环（默认采用窄边缘触发区，降低游戏与视频控件误触），交互逻辑与竖屏一致。", "com.miui.home"),
    SIDEBAR_EXPAND("sidebar_expand", "侧边栏拓展", "在原生侧边栏底部固定切换按钮（列表在其上方滚动不遮挡），提供搜索、编辑入口、可折叠“推荐应用”（最近打开）与“快捷功能”、全部小窗应用三列预览及工具箱状态切换。", "com.miui.securitycenter"),
    FREEFORM_CLOSE("freeform_close_button", "小窗右上角关闭按钮", "在普通小窗右上角显示 ×，点击沿用系统原生关闭：退出当前小窗并将任务转到后台。", "com.android.systemui"),
    BLUETOOTH_RECONNECT("bluetooth_reconnect", "蓝牙自动重连", "在系统蓝牙的已配对设备详情页增加自动连接和 1～5 次尝试设置，每台默认关闭。需同时勾选设置与系统界面作用域；手动断开后暂停，重新开蓝牙或重启恢复。", "com.android.settings", "com.android.systemui"),
    BLUETOOTH_PROMPTS("bluetooth_reconnect_prompts", "蓝牙重连提示", "尝试重连、成功或次数耗尽时显示短暂文字提示。需先开启蓝牙自动重连；仅关闭提示不会停止重连。", "com.android.systemui"),
    SKIP_PERMISSION_COUNTDOWN("skip_permission_countdown", "移除敏感权限授权倒计时", "移除手机管家敏感权限警告页的 10 秒等待。仍需手动勾选已知晓风险并点击确定。", "com.miui.securitycenter"),
    AUTO_POWER_SAVE("auto_power_save_options", "自动省电设置", "未接通电源且未开启省电或超级省电时，电量严格低于设定阈值（20%～80%）自动打开普通省电模式；本轮手动关闭后不再重复开启。", "com.miui.securitycenter"),
    CHARGE_CONTROL("charge_control", "开启充电控制", "插线前电量低于设定阈值（50%～100%）时，充至阈值后自动断开充电，直到拔出充电器并重新插入；插线时已达到或超过阈值则本次正常充电。断充期间关闭开关或将阈值调高至高于当前电量会立即恢复充电。", "com.miui.securitycenter"),
    XIAOAI_CUSTOM("xiaoai_custom", "自定义模型与人格", "在超级小爱设置中管理 API Key 和模型，在侧栏的“人格”中设置头像、身份、性格与表达风格。仅参考自定义人格需使用自定义模型。", "com.miui.voiceassist"),
    SCREENSHOT_MENU("screenshot_tile_menu", "控制中心截屏菜单", "长按截屏磁贴可选择截屏、区域截屏或长截屏。区域截屏在系统选区界面保存。需勾选系统界面和截屏作用域。", "com.android.systemui", "com.miui.screenshot"),
    SYSTEM_HELPER_APP_STATS("systemhelper_disable_app_stats", "停用应用统计", "停止 SystemHelper 采集和上报应用使用时长、按应用流量，并拦截该类缓存记录的补传。保留终端登记。", "com.mobiletools.systemhelper"),
    SYSTEM_HELPER_SIGNAL_STATS("systemhelper_disable_signal_stats", "停用信号定位采样", "停止 SystemHelper 为信号统计发起高精度定位，同时停止这类信号记录的采集、上报和补传。", "com.mobiletools.systemhelper"),
    REG_SERVICE_APP_STATS("regservice_disable_app_stats", "停用应用统计", "关闭 RegService 的应用清单、使用时长和按应用流量统计任务。保留运营商注册、配置与心跳。", "com.miui.dmregservice"),
    ANALYTICS_USAGE_STATS("analytics_disable_usage_stats", "停用应用使用时长统计", "停止 Analytics 生成新的应用使用时长事件。已有队列仍由 Analytics 处理。", "com.miui.analytics"),
    GUARDPROVIDER_BLOCK_CAPTURE("guardprovider_block_capture", "阻止屏幕与语音采集", "拒绝系统安全组件的静默录屏与麦克风采集，视频和电话反诈都不再启动检测。", "com.miui.guardprovider"),
    GUARDPROVIDER_BLOCK_UPLOAD("guardprovider_block_upload", "阻止检测上传", "拦截发往 AI 检测服务的屏幕录像与识别文字，本地录制片段随之中止并删除。", "com.miui.guardprovider"),
    MARKET_DETAIL("market_detail", "移除应用详情精选页", "隐藏「精选」标签和推荐内容，保留详情、评论，下载时不再跳转到精选。", "com.xiaomi.market"),
    MARKET_ADS("market_ads", "移除应用商店广告", "过滤开屏、推广弹窗、搜索广告、推广横幅和应用列表中的广告条目。", "com.xiaomi.market"),
    MARKET_SEARCH("market_search", "移除搜索页推广", "隐藏搜索框轮播词、热搜软件、24 小时热门、猜你喜欢和热搜游戏等推荐，保留搜索历史。", "com.xiaomi.market"),
    MARKET_SEARCH_RECS("market_search_recs", "移除搜索结果推广", "隐藏「搜索某应用的人也在看」推荐板块，保留正常搜索结果。", "com.xiaomi.market"),
    MARKET_INSTALL_RECS("market_install_recs", "移除点击安装推广", "隐藏点击安装后出现的「安装某应用的用户还喜欢」推荐板块。", "com.xiaomi.market"),
    MARKET_SECOND_FLOOR("market_second_floor", "移除下拉进入商店二楼", "关闭首页下拉时的二楼推广和跳转，保留普通刷新。", "com.xiaomi.market"),
    MARKET_DOWNLOAD_RECS("market_download_recs", "移除下载队列推广", "隐藏「大家还安装了」「为你优选」等推荐，保留下载任务和最近安装完成的应用。", "com.xiaomi.market"),
    MARKET_UPDATE_RECS("market_update_recs", "移除应用升级页推广", "移除精选推荐、已安装应用精彩内容、热门下载和大家还安装了等推荐。", "com.xiaomi.market"),
    MARKET_UPDATE_ALL("market_update_all", "移除一键升级", "隐藏「我的」、首页、升级页和更新通知里的批量升级按钮，保留查看全部升级和逐个升级。", "com.xiaomi.market"),
    MARKET_HIDE_HOME("market_hide_home", "隐藏首页", "从底部导航栏移除首页。", "com.xiaomi.market"),
    MARKET_HIDE_GAMES("market_hide_games", "隐藏游戏", "从底部导航栏移除游戏。", "com.xiaomi.market"),
    MARKET_HIDE_RANK("market_hide_rank", "隐藏榜单", "从底部导航栏移除榜单。", "com.xiaomi.market"),
    MARKET_HIDE_QUICK("market_hide_quick", "隐藏小游戏", "从底部导航栏移除小游戏。", "com.xiaomi.market"),
    MARKET_HIDE_MINE("market_hide_mine", "隐藏我的", "从底部导航栏移除我的。", "com.xiaomi.market"),
    PACKAGEINSTALLER_SKIP_RISK_CHECK("packageinstaller_skip_risk_check", "跳过安装风险提示检测", "跳过安装器的风险检测，保留应用信息、权限详情和安装确认页。打开 APK 后可选择继续安装或取消。", "com.miui.packageinstaller");

    public static final String PACKAGE = "io.github.hypernova";
    public static final String PREFS = "features";
    public static final String SCHEMA = "config_version";
    public final String key, title, description;
    public final Set<String> packages;
    Feature(String key, String title, String description, String... packages) {
        this.key = key;
        this.title = title;
        this.description = description;
        this.packages = Set.of(packages);
    }
}
