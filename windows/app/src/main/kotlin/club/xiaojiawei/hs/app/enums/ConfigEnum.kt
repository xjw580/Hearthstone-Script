package club.xiaojiawei.hs.app.enums

import club.xiaojiawei.hs.app.service.DisplayVisualRegionService
import club.xiaojiawei.hs.host.DEFAULT_DECK_POSITION
import club.xiaojiawei.hs.host.GamePlan
import club.xiaojiawei.hs.automation.ActionOptions
import club.xiaojiawei.hs.automation.OfflineReconnectMonitor
import club.xiaojiawei.hs.automation.PowerLogIdleMonitor

import ch.qos.logback.classic.Level
import club.xiaojiawei.hs.host.logging.DEFAULT_FILE_LOG_LEVEL
import club.xiaojiawei.hs.host.update.ReleaseRepositoryEnum
import club.xiaojiawei.hs.app.bean.GameTask
import club.xiaojiawei.hs.app.bean.HotKey
import club.xiaojiawei.hs.app.bean.SearchCardTableColumnConfig
import club.xiaojiawei.hs.app.auth.LoginProfile
import club.xiaojiawei.hs.app.bean.WorkRuleSet
import club.xiaojiawei.hs.app.service.toWindowsRuleSet
import club.xiaojiawei.hs.host.OperateEnum
import club.xiaojiawei.hs.host.WorkScheduleDraft
import club.xiaojiawei.hs.app.service.AutoRefreshGameTaskService
import club.xiaojiawei.hs.app.service.AutoStartService
import club.xiaojiawei.hs.app.service.DisplayGameRectPosService
import club.xiaojiawei.hs.app.service.DisplayMouseTrackService
import club.xiaojiawei.hs.app.service.GameLogLimitService
import club.xiaojiawei.hs.app.service.GameTimeoutService
import club.xiaojiawei.hs.app.service.GameWindowOpacityService
import club.xiaojiawei.hs.app.service.GameWindowReductionFactorService
import club.xiaojiawei.hs.app.service.LimitMouseRangeService
import club.xiaojiawei.hs.app.service.PauseStepService
import club.xiaojiawei.hs.app.service.PlatformWindowOpacityService
import club.xiaojiawei.hs.app.service.PlatformWindowReductionFactorService
import club.xiaojiawei.hs.app.service.PowerBootService
import club.xiaojiawei.hs.app.service.AcsdkTraceConfigService
import club.xiaojiawei.hs.app.service.Service
import club.xiaojiawei.hs.app.service.TopGameWindowService
import club.xiaojiawei.hs.app.service.UpdateGameWindowService
import club.xiaojiawei.hs.app.service.UseProxyService
import club.xiaojiawei.hs.app.service.WorkingMinimizeService
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.melloware.jintellitype.JIntellitype

/**
 * 软件配置信息
 * @author 肖嘉威
 * @date 2023/7/5 11:26
 */

private val objectMapper: ObjectMapper by lazy {
    jacksonObjectMapper().apply {
        registerModule(JavaTimeModule())
    }
}

@JvmInline
value class ConfigGroup(val name: String)

/*配置组-开始*/
val INIT_CONFIG_GROUP = ConfigGroup("init")

val PLUGIN_CONFIG_GROUP = ConfigGroup("plugin")
val OTHER_CONFIG_GROUP = ConfigGroup("other")
val TIME_CONFIG_GROUP = ConfigGroup("time")

val STRATEGY_CONFIG_GROUP = ConfigGroup("strategy")

val MOUSE_CONFIG_GROUP = ConfigGroup("mouse")
val WINDOW_CONFIG_GROUP = ConfigGroup("window")
val BEHAVIOR_CONFIG_GROUP = ConfigGroup("behavior")
val SYSTEM_CONFIG_GROUP = ConfigGroup("system")
val VERSION_CONFIG_GROUP = ConfigGroup("version")

val DEV_CONFIG_GROUP = ConfigGroup("dev")

/*配置组-结束*/

val DEFAULT_OPERATIONS = setOf(OperateEnum.CLOSE_GAME, OperateEnum.CLOSE_PLATFORM)

private val defaultSchedule by lazy { WorkScheduleDraft.presets<LoginProfile, OperateEnum>(DEFAULT_OPERATIONS) }
private const val FALSE_STR = false.toString()
private const val TRUE_STR = true.toString()

enum class ConfigEnum(
    val group: ConfigGroup,
    private var defaultValueInitializer: (() -> String)? = null,
    val service: Service<*>? = null,
    val isEnable: Boolean = true,
    private val optionsInitializer: (() -> List<Any>)? = null,
    val optionParser: ((String) -> Any?)? = null,
    val optionSerializer: ((Any) -> String)? = null,
) {
    /**
     * 统一 SDK 的插件与工厂选择，客户端身份单独识别。
     */
    ENGINE_STRATEGY(group = PLUGIN_CONFIG_GROUP, defaultValueInitializer = { "" }),

    /**
     * 禁用的插件标识，以逗号分隔。
     */
    DISABLED_PLUGINS(group = PLUGIN_CONFIG_GROUP, defaultValueInitializer = { "" }),

    OVER_TURN_SURRENDER(group = STRATEGY_CONFIG_GROUP, defaultValueInitializer = { "-1" }),
    KILLED_SURRENDER(group = STRATEGY_CONFIG_GROUP, defaultValueInitializer = { FALSE_STR }),
    WAR_TIMEOUT_SURRENDER(group = STRATEGY_CONFIG_GROUP, defaultValueInitializer = { "-1" }),
    MAXIMUM_WIN_RATE_LIMIT(group = STRATEGY_CONFIG_GROUP, defaultValueInitializer = { "100" }),
    MAXIMUM_WIN_STREAK_LIMIT(group = STRATEGY_CONFIG_GROUP, defaultValueInitializer = { "-1" }),

    /** 动作未指定确认超时时使用的时间，单位为秒。 */
    ACTION_CONFIRMATION_TIMEOUT(group = STRATEGY_CONFIG_GROUP, defaultValueInitializer = { ActionOptions.defaultLogTimeout.seconds.toString() }),

    /**
     * 进入传统对战未保存独立配置时使用的日志确认默认开关。
     */
    CONFIRM_ENTER_TOURNAMENT_LOG(group = STRATEGY_CONFIG_GROUP, defaultValueInitializer = { TRUE_STR }),

    /**
     * 进入传统对战未保存独立配置时使用的视觉确认默认开关。
     */
    CONFIRM_ENTER_TOURNAMENT_VISUAL(group = STRATEGY_CONFIG_GROUP, defaultValueInitializer = { TRUE_STR }),

    /**
     * 打出随从未保存独立配置时使用的日志确认默认开关。
     */
    CONFIRM_PLAY_MINION_LOG(group = STRATEGY_CONFIG_GROUP, defaultValueInitializer = { TRUE_STR }),

    /**
     * 传统对战匹配未保存独立配置时使用的视觉确认默认开关。
     */
    CONFIRM_START_MATCHING_VISUAL(group = STRATEGY_CONFIG_GROUP, defaultValueInitializer = { TRUE_STR }),

    /**
     * 六项表情操作未保存独立配置时使用的视觉确认默认开关。
     */
    CONFIRM_SEND_EMOTE_VISUAL(group = STRATEGY_CONFIG_GROUP, defaultValueInitializer = { TRUE_STR }),

    /**
     * 自动将运行时计算的卡牌 SIFT 特征写入本地。
     */
    CACHE_CARD_FEATURES(group = STRATEGY_CONFIG_GROUP, defaultValueInitializer = { FALSE_STR }),

    /**
     * 游戏安装路径
     */
    GAME_PATH(group = INIT_CONFIG_GROUP, defaultValueInitializer = { "" }),

    /**
     * 战网程序路径
     */
    PLATFORM_PATH(group = INIT_CONFIG_GROUP, defaultValueInitializer = { "" }),

    /**
     * 选择卡组位
     */
    CHOOSE_DECK_POS(group = INIT_CONFIG_GROUP, defaultValueInitializer = { "[$DEFAULT_DECK_POSITION]" }),

    /**
     * 工作规则
     */
    WORK_TIME_RULE_SET(
        group = TIME_CONFIG_GROUP,
        defaultValueInitializer = {
            val sets = defaultSchedule.sets.map { it.toWindowsRuleSet() } + WorkRuleSet("空", id = "")
            objectMapper.writeValueAsString(sets)
        },
    ),

    /**
     * 每周各天使用的工作规则预设。
     */
    WORK_TIME_SETTING(
        group = TIME_CONFIG_GROUP,
        defaultValueInitializer = { objectMapper.writeValueAsString(defaultSchedule.days) },
    ),

    /**
     * 更新源
     */
    UPDATE_SOURCE(group = VERSION_CONFIG_GROUP, defaultValueInitializer = { ReleaseRepositoryEnum.GITEE.label }),

    /**
     * 自定义更新服务器域名
     */
    CUSTOM_UPDATE_SERVER_DOMAIN(
        group = VERSION_CONFIG_GROUP,
        defaultValueInitializer = { ReleaseRepositoryEnum.CUSTOM.domain }),

    /**
     * 自定义更新服务器用户名
     */
    CUSTOM_UPDATE_SERVER_USER(
        group = VERSION_CONFIG_GROUP,
        defaultValueInitializer = { ReleaseRepositoryEnum.CUSTOM.owner }),

    /**
     * 更新开发版
     */
    UPDATE_DEV(group = VERSION_CONFIG_GROUP, defaultValueInitializer = { TRUE_STR }),

    /**
     * 自动更新
     */
    AUTO_UPDATE(group = VERSION_CONFIG_GROUP, defaultValueInitializer = { FALSE_STR }),

    /**
     * 工作时最小化软件
     */
    WORKING_MINIMIZE(
        group = BEHAVIOR_CONFIG_GROUP,
        defaultValueInitializer = { FALSE_STR },
        service = WorkingMinimizeService
    ),

    /**
     * 鼠标控制模式
     */
    MOUSE_CONTROL_MODE(
        group = MOUSE_CONFIG_GROUP,
        defaultValueInitializer = { MouseControlModeEnum.MESSAGE.name },
        optionsInitializer = { MouseControlModeEnum.entries },
        optionParser = { MouseControlModeEnum.fromString(it) },
    ),

    /**
     * 置顶游戏窗口
     */
    TOP_GAME_WINDOW(
        group = WINDOW_CONFIG_GROUP,
        defaultValueInitializer = { FALSE_STR },
        service = TopGameWindowService,
    ),

    /**
     * 鼠标移动暂停间隔，值越小越慢，最小为1
     */
    PAUSE_STEP(group = MOUSE_CONFIG_GROUP, defaultValueInitializer = { 7.toString() }, service = PauseStepService),

    /**
     * 阻止游戏的反作弊
     */
    PREVENT_AC(
        group = BEHAVIOR_CONFIG_GROUP,
        defaultValueInitializer = { FALSE_STR },
        service = AcsdkTraceConfigService,
    ),

    /**
     * 输出 ACSDK 调用数据。
     */
    ACSDK_DUMP(
        group = BEHAVIOR_CONFIG_GROUP,
        defaultValueInitializer = { FALSE_STR },
        service = AcsdkTraceConfigService,
    ),

    /**
     * 限制鼠标范围
     */
    LIMIT_MOUSE_RANGE(
        group = MOUSE_CONFIG_GROUP,
        defaultValueInitializer = { FALSE_STR },
        service = LimitMouseRangeService
    ),

    /**
     * 非负数为磁盘日志容量限制/KB；负数启用内存采集并重定向磁盘日志，需要游戏注入。
     */
    GAME_LOG_LIMIT(
        group = BEHAVIOR_CONFIG_GROUP,
        defaultValueInitializer = { 51200.toString() },
        service = GameLogLimitService
    ),

    /**
     * 游戏窗口不透明度(0~255)
     */
    GAME_WINDOW_OPACITY(
        group = WINDOW_CONFIG_GROUP,
        defaultValueInitializer = { 255.toString() },
        service = GameWindowOpacityService
    ),

    /**
     * 战网平台窗口不透明度(0~255)
     */
    PLATFORM_WINDOW_OPACITY(
        group = WINDOW_CONFIG_GROUP,
        defaultValueInitializer = { 255.toString() },
        service = PlatformWindowOpacityService,
    ),

    /**
     * 游戏窗口缩小倍数
     */
    GAME_WINDOW_REDUCTION_FACTOR(
        group = WINDOW_CONFIG_GROUP,
        defaultValueInitializer = { 0.toString() },
        service = GameWindowReductionFactorService,
    ),

    /**
     * 战网窗窗口缩小倍数
     */
    PLATFORM_WINDOW_REDUCTION_FACTOR(
        group = WINDOW_CONFIG_GROUP,
        defaultValueInitializer = { 0.toString() },
        service = PlatformWindowReductionFactorService,
    ),

    /**
     * 更新游戏窗口信息
     */
    UPDATE_GAME_WINDOW(
        group = WINDOW_CONFIG_GROUP,
        defaultValueInitializer = { TRUE_STR },
        service = UpdateGameWindowService,
    ),

    /**
     * 更新游戏窗口信息
     */
    WINDOW_CONFIG(
        group = WINDOW_CONFIG_GROUP,
        defaultValueInitializer = { "" },
    ),

    /**
     * 检查游戏响应超时(s)
     */
    GAME_TIMEOUT(
        group = BEHAVIOR_CONFIG_GROUP,
        defaultValueInitializer = { 60.toString() },
        service = GameTimeoutService,
    ),

    /**
     * 最长匹配时间/s（超过重新匹配）
     */
    MATCH_MAXIMUM_TIME(group = BEHAVIOR_CONFIG_GROUP, defaultValueInitializer = { 90.toString() }),

    /**
     * Power 日志无新增的最长时间（分钟）
     */
    IDLE_MAXIMUM_TIME(
        group = BEHAVIOR_CONFIG_GROUP,
        defaultValueInitializer = { PowerLogIdleMonitor.DEFAULT_MINUTES.toString() },
    ),

    /**
     * 离线检测间隔/s
     */
    OFFLINE_CHECK_INTERVAL(
        group = BEHAVIOR_CONFIG_GROUP,
        defaultValueInitializer = { OfflineReconnectMonitor.DEFAULT_INTERVAL_SECONDS.toString() }),

    /**
     * 离线重连超时时间/s
     */
    OFFLINE_RECONNECT_TIMEOUT(
        group = BEHAVIOR_CONFIG_GROUP,
        defaultValueInitializer = { OfflineReconnectMonitor.DEFAULT_TIMEOUT_SECONDS.toString() }),

    /**
     * 自启后自动开始
     */
    AUTO_START(group = BEHAVIOR_CONFIG_GROUP, defaultValueInitializer = { FALSE_STR }, service = AutoStartService),

    /**
     * 自动刷新游戏每日任务
     */
    AUTO_REFRESH_GAME_TASK(
        group = BEHAVIOR_CONFIG_GROUP,
        defaultValueInitializer = { FALSE_STR },
        service = AutoRefreshGameTaskService
    ),

    /**
     * 自动刷新游戏每日任务
     */
    GAME_TASK_STATUS(
        group = BEHAVIOR_CONFIG_GROUP,
        defaultValueInitializer = {
            objectMapper.writeValueAsString(GameTask())
        }
    ),

    /**
     * 避免以管理员权限启动游戏
     */
    PREVENT_ADMIN_LAUNCH_GAME(
        group = BEHAVIOR_CONFIG_GROUP,
        defaultValueInitializer = {
            TRUE_STR
        }
    ),

    /**
     * 游戏启动方式
     */
    GAME_STARTUP_MODE(
        group = BEHAVIOR_CONFIG_GROUP,
        defaultValueInitializer = {
            objectMapper.writeValueAsString(GameStartupModeEnum.entries.toTypedArray())
        },
        optionsInitializer = { GameStartupModeEnum.entries },
        optionParser = {
            runCatching { objectMapper.readValue(it, Array<GameStartupModeEnum>::class.java).firstOrNull() }
                .getOrNull() ?: GameStartupModeEnum.entries.first()
        },
        optionSerializer = { selected ->
            objectMapper.writeValueAsString(GameStartupModeEnum.entries.sortedBy { if (it == selected) 0 else 1 })
        },
    ),

    /**
     * 首次创建aot缓存
     */
    INIT_CREATE_AOT_CACHE(
        group = BEHAVIOR_CONFIG_GROUP,
        defaultValueInitializer = {
            FALSE_STR
        }
    ),

    /**
     * 退出软件后卸载注入
     */
    UNINSTALL_DLL_AFTER_QUIT_SOFT(
        group = BEHAVIOR_CONFIG_GROUP,
        defaultValueInitializer = {
            FALSE_STR
        }
    ),

    /**
     * 启动游戏后关闭战网
     */
    CLOSE_PLATFORM_AFTER_START_GAME(
        group = BEHAVIOR_CONFIG_GROUP,
        defaultValueInitializer = {
            FALSE_STR
        }
    ),

    /**
     * 启动游戏后置底战网
     */
    BOTTOM_PLACEMENT_PLATFORM_AFTER_START_GAME(
        group = BEHAVIOR_CONFIG_GROUP,
        defaultValueInitializer = {
            TRUE_STR
        }
    ),

    /**
     * 默认运行模式
     */
    DEFAULT_RUN_MODE(group = OTHER_CONFIG_GROUP, defaultValueInitializer = { GamePlan.defaultMode.name }),

    /**
     * 操作间隔/ms
     */
    MOUSE_ACTION_INTERVAL(
        group = STRATEGY_CONFIG_GROUP,
        defaultValueInitializer = { 750.toString() }
    ),


    /**
     * 开机自启
     */
    POWER_BOOT(
        group = SYSTEM_CONFIG_GROUP,
        defaultValueInitializer = { FALSE_STR },
        service = PowerBootService
    ),

    /**
     * 允许发送windows通知
     */
    SEND_NOTICE(group = SYSTEM_CONFIG_GROUP, defaultValueInitializer = { TRUE_STR }),

    /**
     * 使用系统代理
     */
    USE_PROXY(group = SYSTEM_CONFIG_GROUP, defaultValueInitializer = { TRUE_STR }, service = UseProxyService),

    /**
     * 退出程序热键
     */
    EXIT_HOT_KEY(
        group = SYSTEM_CONFIG_GROUP,
        defaultValueInitializer = { objectMapper.writeValueAsString(HotKey(JIntellitype.MOD_ALT, 'P'.code)) }
    ),

    /**
     * 暂停程序热键
     */
    PAUSE_HOT_KEY(
        group = SYSTEM_CONFIG_GROUP,
        defaultValueInitializer = { objectMapper.writeValueAsString(HotKey(JIntellitype.MOD_CONTROL, 'P'.code)) },
    ),

    /**
     * 软件保护模式
     */
    SOFT_PROTECTED_MODE(
        group = SYSTEM_CONFIG_GROUP,
        defaultValueInitializer = {
            SoftProtectedModeEnum.NONE.name
        },
        optionsInitializer = { SoftProtectedModeEnum.entries },
        optionParser = {
            runCatching { objectMapper.readValue(it, SoftProtectedModeEnum::class.java) }
                .getOrNull() ?: SoftProtectedModeEnum.NONE
        },
        optionSerializer = { objectMapper.writeValueAsString(it) },
    ),

    /**
     * 仅软件运行时保护
     */
    ONLY_RUNTIME_PROTECT(
        group = SYSTEM_CONFIG_GROUP,
        defaultValueInitializer = {
            TRUE_STR
        }
    ),

    /**
     * 是否执行策略
     */
    STRATEGY(group = DEV_CONFIG_GROUP, defaultValueInitializer = { TRUE_STR }),

    /**
     * 启用鼠标
     */
    ENABLE_MOUSE(group = DEV_CONFIG_GROUP, defaultValueInitializer = { TRUE_STR }),

    /**
     * 文件日志级别
     */
    FILE_LOG_LEVEL(
        group = DEV_CONFIG_GROUP,
        defaultValueInitializer = { DEFAULT_FILE_LOG_LEVEL.name },
        optionsInitializer = {
            listOf(
                Level.OFF,
                Level.ERROR,
                Level.WARN,
                Level.INFO,
                Level.DEBUG
            ).map { it.levelStr }
        },
    ),

    LOG_VIEW_FILTER(group = OTHER_CONFIG_GROUP),

    LOG_PAGE_CONTROL_COORDINATES(DEV_CONFIG_GROUP, { FALSE_STR }),
    LOG_INTERACTION_BORDERS(DEV_CONFIG_GROUP, { FALSE_STR }),
    LOG_RESULT_TEMPLATES(DEV_CONFIG_GROUP, { FALSE_STR }),
    LOG_OBJECT_FRAMES(DEV_CONFIG_GROUP, { FALSE_STR }),
    LOG_CARD_ARTWORK(DEV_CONFIG_GROUP, { FALSE_STR }),

    /**
     * 自动打开游戏数据分析页
     */
    AUTO_OPEN_GAME_ANALYSIS(group = DEV_CONFIG_GROUP, defaultValueInitializer = { FALSE_STR }),

    /**
     * 显示游戏控件位置
     */
    DISPLAY_GAME_RECT_POS(
        group = DEV_CONFIG_GROUP,
        defaultValueInitializer = { FALSE_STR },
        service = DisplayGameRectPosService,
    ),

    DISPLAY_VISUAL_REGIONS(
        group = DEV_CONFIG_GROUP,
        defaultValueInitializer = { FALSE_STR },
        service = DisplayVisualRegionService,
    ),

    /**
     * 显示鼠标轨迹
     */
    DISPLAY_MOUSE_TRACK(
        group = DEV_CONFIG_GROUP,
        defaultValueInitializer = { FALSE_STR },
        service = DisplayMouseTrackService,
    ),

    /**
     * 保存ocr图片
     */
    SAVE_OCR_IMG(
        group = DEV_CONFIG_GROUP,
        defaultValueInitializer = { FALSE_STR },
    ),

    /**
     * 启用控制台热键
     */
    ENABLE_CONSOLE_HOTKEY(
        group = DEV_CONFIG_GROUP,
        defaultValueInitializer = { FALSE_STR },
    ),

    /**
     * 允许游戏注入
     */
    ALLOW_GAME_INJECT(
        group = DEV_CONFIG_GROUP,
        defaultValueInitializer = { TRUE_STR },
    ),

    /**
     * 游戏画面采集方式
     */
    GAME_CAPTURE_MODE(
        group = DEV_CONFIG_GROUP,
        defaultValueInitializer = { GameCaptureModeEnum.AUTO.name },
        optionsInitializer = { GameCaptureModeEnum.entries },
    ),

    /**
     * 窗口采集的 HDR 画面转换为 SDR
     */
    WGC_HDR_TO_SDR(
        group = DEV_CONFIG_GROUP,
        defaultValueInitializer = { TRUE_STR },
    ),

    /**
     * 浏览器登录配置与账号选择
     */
    BATTLE_NET_LOGIN(
        group = OTHER_CONFIG_GROUP,
        defaultValueInitializer = { "{}" },
    ),

    /**
     * 不启动战网客户端，直接启动游戏
     */
    START_WITHOUT_BATTLE_NET(
        group = BEHAVIOR_CONFIG_GROUP,
        defaultValueInitializer = { FALSE_STR },
    ),

    /**
     * 允许战网注入
     */
    ALLOW_PLATFORM_INJECT(
        group = DEV_CONFIG_GROUP,
        defaultValueInitializer = { TRUE_STR },
    ),

    /**
     * 启用设置项搜索服务
     */
    ENABLE_SETTINGS_SEARCH_SERVICE(
        group = DEV_CONFIG_GROUP,
        defaultValueInitializer = { TRUE_STR },
    ),

    /**
     * 开发者选项解锁时的应用版本。
     */
    DEVELOPER_OPTIONS_UNLOCKED_VERSION(group = OTHER_CONFIG_GROUP, defaultValueInitializer = { "" }),

    /**
     * 当前版本
     */
    CURRENT_VERSION(group = OTHER_CONFIG_GROUP, defaultValueInitializer = { "0.0.0" }),

    /** 卡牌资料表显示列。 */
    CARD_SEARCH_TABLE_COLUMNS(
        group = OTHER_CONFIG_GROUP,
        defaultValueInitializer = { objectMapper.writeValueAsString(SearchCardTableColumnConfig()) },
    ),

    /**
     * 最后一次检查软件更新的时间
     */
    LAST_CHECK_VERSION_TIME(
        group = OTHER_CONFIG_GROUP,
        defaultValueInitializer = { System.currentTimeMillis().toString() }),

    UPDATE_CHECK_CACHE(group = OTHER_CONFIG_GROUP),

    NOTIFIED_UPDATE_VERSIONS(group = OTHER_CONFIG_GROUP),

    ;

    /**
     * 配置下拉框的可选值。
     */
    val options: List<Any>? by lazy { optionsInitializer?.invoke() }

    val defaultValue: String by lazy {
        val res = defaultValueInitializer?.invoke() ?: ""
        defaultValueInitializer = null
        res
    }
}
