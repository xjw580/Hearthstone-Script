package club.xiaojiawei.hs.app.injection

import club.xiaojiawei.hs.app.auth.*
import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.consts.*
import club.xiaojiawei.hs.app.dll.CSystemDll
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.enums.GameLogModeEnum
import club.xiaojiawei.hs.app.enums.MouseControlModeEnum
import club.xiaojiawei.hs.app.service.AutomationBlockedException
import club.xiaojiawei.hs.app.utils.*
import java.io.IOException

/**
 * 注入管理与配置需求查询
 * @author 肖嘉威
 * @date 2026/11/11 11:20
 */
object InjectionManager {

    val platformDependencies: Map<ConfigEnum, PlatformInjectionFeatureEnum> = mapOf(
        ConfigEnum.BATTLE_NET_LOGIN to PlatformInjectionFeatureEnum.LOGIN_HOOK,
        ConfigEnum.PLATFORM_WINDOW_REDUCTION_FACTOR to PlatformInjectionFeatureEnum.WINDOW_RESIZE,
        ConfigEnum.PREVENT_AC to PlatformInjectionFeatureEnum.ACSDK_PRELOAD,
    )

    /**
     * 查询战网配置所需能力；原生模块在注入时安装登录与窗口 Hook。
     */
    fun platformRequirements(
        loginEnabled: Boolean = BattleNetAuthService.settings().enabled,
        windowReductionFactor: Float = ConfigUtil.getFloat(ConfigEnum.PLATFORM_WINDOW_REDUCTION_FACTOR),
        preventAcEnabled: Boolean = ConfigUtil.getBoolean(ConfigEnum.PREVENT_AC),
    ): Map<ConfigEnum, PlatformInjectionFeatureEnum> = platformDependencies.filterKeys {
        when (it) {
            ConfigEnum.BATTLE_NET_LOGIN -> loginEnabled
            ConfigEnum.PLATFORM_WINDOW_REDUCTION_FACTOR -> windowReductionFactor > 0
            ConfigEnum.PREVENT_AC -> preventAcEnabled
            else -> false
        }
    }

    /**
     * 绑定战网进程并等待原生登录与窗口 Hook 初始化。
     */
    internal fun ensurePlatformConnected(
        pid: Int,
        bind: () -> Boolean,
        awaitInitialized: () -> NativeInitialization,
        unbind: () -> Unit,
        allowed: () -> Boolean = { ConfigEnum.ALLOW_PLATFORM_INJECT.getBoolean() },
        inject: () -> Unit = {
            val injector = SystemUtil.findToolFile(INJECT_UTIL_X86_FILE).getOrNull()
                ?: throw AuthException(AuthErrorCodeEnum.RUNTIME_NOT_FOUND)
            val dll = SystemUtil.findDllFile(LIB_BN_FILE).getOrNull()
                ?: throw AuthException(AuthErrorCodeEnum.RUNTIME_NOT_FOUND)
            val traceHook = SystemUtil.findDllFile(LIB_ACSDK_TRACE_HOOK_FILE).getOrNull()
                ?: throw AuthException(AuthErrorCodeEnum.RUNTIME_NOT_FOUND)
            val traceInjector = SystemUtil.findToolFile(INJECT_UTIL_FILE).getOrNull()
                ?: throw AuthException(AuthErrorCodeEnum.RUNTIME_NOT_FOUND)
            AcsdkTraceConfigWriter.write()
            InjectUtil.execInjectPid(
                injector = injector,
                dll = dll,
                pid = pid,
                executable = "Battle.net.exe",
                identity = AuthProcesses.identity(pid),
                dependencies = listOf(traceHook, traceInjector),
                runtimeFiles = listOf(ACSDK_TRACE_CONFIG_PATH.toFile()),
            )
        },
    ) {
        if (!allowed()) throw AuthException(AuthErrorCodeEnum.INJECTION_DISABLED)
        if (bind()) return
        try {
            inject()
            when (val result = awaitInitialized()) {
                NativeInitialization.Ready -> Unit
                NativeInitialization.TimedOut -> throw AuthException(AuthErrorCodeEnum.ATTACH_TIMEOUT)
                is NativeInitialization.Failed -> {
                    log.warn { "战网模块初始化失败，阶段=${result.stage}，错误码=${result.code}" }
                    throw AuthException(AuthErrorCodeEnum.ATTACH_FAILED)
                }
            }
        } catch (error: Exception) {
            try {
                unbind()
            } catch (cleanup: Exception) {
                error.addSuppressed(cleanup)
            }
            throw error
        }
    }

    private val gameFeatures: InjectionFeatureRegistry by lazy {
        createGameFeatures(
            logMode = GameLogModeEnum.fromLogLimit(ConfigEnum.GAME_LOG_LIMIT.getInt()),
            connectedProcess = {
                if (CSystemDll.INSTANCE.isConnected()) {
                    CSystemDll.INSTANCE.findProcessId(GAME_PROGRAM_NAME, true).takeIf { it > 0 }
                } else null
            },
            switchFeature = { feature, enabled ->
                when (feature) {
                    InjectionFeatureEnum.CONNECTION -> Unit
                    InjectionFeatureEnum.MOUSE_HOOK -> CSystemDll.INSTANCE.mouseHook(enabled)
                    InjectionFeatureEnum.LIMIT_MOUSE_RANGE -> CSystemDll.INSTANCE.limitMouseRange(enabled)
                    InjectionFeatureEnum.LOG_HOOK -> CSystemDll.INSTANCE.logHook(enabled)
                    InjectionFeatureEnum.PRESENT_DRAW -> CSystemDll.INSTANCE.presentDraw(enabled)
                    InjectionFeatureEnum.MOUSE_TRACK -> CSystemDll.INSTANCE.showMouseTrack(enabled)
                    InjectionFeatureEnum.CAPTURE -> CSystemDll.INSTANCE.capture(enabled)
                }
            },
        )
    }

    internal fun createGameFeatures(
        logMode: GameLogModeEnum,
        connectedProcess: () -> Long?,
        switchFeature: (InjectionFeatureEnum, Boolean) -> Unit,
    ): InjectionFeatureRegistry = InjectionFeatureRegistry(
        connectedProcess = connectedProcess,
        switchFeature = switchFeature,
        initialRequests = if (logMode == GameLogModeEnum.MEMORY) {
            mapOf(ConfigEnum.GAME_LOG_LIMIT.name to setOf(InjectionFeatureEnum.LOG_HOOK))
        } else emptyMap(),
    )

    /**
     * 配置所需的游戏注入能力；CONNECTION 表示仅要求注入及通信连接。
     */
    val gameDependencies: Map<ConfigEnum, InjectionFeatureEnum> = mapOf(
        ConfigEnum.MOUSE_CONTROL_MODE to InjectionFeatureEnum.MOUSE_HOOK,
        ConfigEnum.LIMIT_MOUSE_RANGE to InjectionFeatureEnum.LIMIT_MOUSE_RANGE,
        ConfigEnum.AUTO_REFRESH_GAME_TASK to InjectionFeatureEnum.CONNECTION,
        ConfigEnum.GAME_LOG_LIMIT to InjectionFeatureEnum.LOG_HOOK,
        ConfigEnum.DISPLAY_MOUSE_TRACK to InjectionFeatureEnum.MOUSE_TRACK,
        ConfigEnum.DISPLAY_GAME_RECT_POS to InjectionFeatureEnum.PRESENT_DRAW,
        ConfigEnum.DISPLAY_VISUAL_REGIONS to InjectionFeatureEnum.PRESENT_DRAW,
    )

    /**
     * 查询当前配置要求的能力及其来源，不检查注入许可或执行注入。
     */
    fun gameRequirements(
        mouseMode: MouseControlModeEnum = ConfigExUtil.getMouseControlMode(),
        logMode: GameLogModeEnum = GameLogModeEnum.fromLogLimit(ConfigEnum.GAME_LOG_LIMIT.getInt()),
        isEnabled: (ConfigEnum) -> Boolean = { it.getBoolean() },
    ): Map<ConfigEnum, Set<InjectionFeatureEnum>> = buildMap {
        for ((config, feature) in gameDependencies) {
            val enabled = when (config) {
                ConfigEnum.MOUSE_CONTROL_MODE -> mouseMode == MouseControlModeEnum.MESSAGE
                ConfigEnum.GAME_LOG_LIMIT -> logMode == GameLogModeEnum.MEMORY
                else -> isEnabled(config)
            }
            if (enabled) put(config, feature.requiredFeatures)
        }
    }

    /**
     * 登记配置对应功能的运行需求；未连接时不触发注入。
     */
    fun setGameFeature(config: ConfigEnum, enabled: Boolean) {
        val feature = gameDependencies.getValue(config)
        val features = if (enabled) setOf(feature) else emptySet()
        gameFeatures.update(mapOf(config.name to features))
    }

    /**
     * 将启动配置同步到各配置使用方，不额外创建启动器使用方。
     */
    internal fun applyGameRequirements(requirements: Map<ConfigEnum, Set<InjectionFeatureEnum>>) {
        gameFeatures.update(gameDependencies.keys.associate { it.name to requirements[it].orEmpty() })
    }

    internal fun setGameCapture(enabled: Boolean) {
        gameFeatures.update(mapOf("GameCapture" to if (enabled) setOf(InjectionFeatureEnum.CAPTURE) else emptySet()))
    }

    /**
     * 查询当前登记的能力需求来源，不表示原生端运行状态。
     */
    fun gameFeatureUsers(): Map<InjectionFeatureEnum, Set<String>> = gameFeatures.users()

    fun uninstallGame() {
        CSystemDll.INSTANCE.uninstall()
        gameFeatures.reset()
    }

    /**
     * 确保游戏通信连接可用；失败由调用者处理，不改变脚本暂停状态。
     */
    internal fun ensureGameConnected(
        enableDebug: () -> Boolean = { ConfigEnum.ENABLE_CONSOLE_HOTKEY.getBoolean() },
        connected: () -> Boolean = { CSystemDll.INSTANCE.isConnected() },
        allowed: () -> Boolean = { ConfigEnum.ALLOW_GAME_INJECT.getBoolean() },
        inject: () -> Boolean = { GameUtil.findGameHWND() != null && injectGame(enableDebug()) },
        waitForConnection: () -> Unit = { Thread.sleep(200) },
        onConnected: () -> Unit = { gameFeatures.synchronize() },
    ) {
        try {
            if (connected()) {
                onConnected()
                return
            }
            if (!allowed()) throw AutomationBlockedException("已禁用${GAME_CN_NAME}注入，无法初始化游戏通信连接")
            if (!inject()) throw IOException("游戏注入失败，请检查游戏窗口、注入权限及配套 DLL")
            repeat(50) {
                if (connected()) {
                    onConnected()
                    return
                }
                waitForConnection()
            }
            if (!connected()) throw IOException("等待游戏注入通信连接超时，请检查注入权限及配套 DLL，并重启炉石后重新启动脚本")
            onConnected()
        } catch (failure: LinkageError) {
            throw IOException("游戏通信组件无法加载：${failure.message}", failure)
        }
    }

    private fun injectGame(enableDebug: Boolean): Boolean {
        val dllResourceFile = if (enableDebug) LIB_HS_FILE else LIB_HS_BASE_FILE
        val pid = CSystemDll.INSTANCE.findProcessId(GAME_PROGRAM_NAME, true)
        if (pid > 0) {
            if (CSystemDll.INSTANCE.isDllLoadedInProcess(pid, dllResourceFile.name)) return true
        } else {
            return false
        }
        uninstallGame()
        try {
            val injectFile = SystemUtil.findToolFile(INJECT_UTIL_FILE).getOrThrow()
            val dllFile = SystemUtil.findDllFile(dllResourceFile).getOrThrow()
            return InjectUtil.execInject(injectFile.absolutePath, dllFile.absolutePath, GAME_PROGRAM_NAME)
        } catch (e: Exception) {
            log.error { e }
            return false
        }
    }
}
