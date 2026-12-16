package club.xiaojiawei.hs.app.utils

import ch.qos.logback.classic.Level
import club.xiaojiawei.hs.app.bean.*
import club.xiaojiawei.hs.app.consts.GAME_PROGRAM_NAME
import club.xiaojiawei.hs.app.consts.PLATFORM_PROGRAM_NAME
import club.xiaojiawei.hs.app.consts.PROJECT_NAME
import club.xiaojiawei.hs.app.dll.CSystemDll
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.enums.GameStartupModeEnum
import club.xiaojiawei.hs.app.enums.MouseControlModeEnum
import club.xiaojiawei.hs.app.enums.SoftProtectedModeEnum
import club.xiaojiawei.hs.app.initializer.DriverInitializer
import club.xiaojiawei.hs.app.injection.InjectionManager
import club.xiaojiawei.hs.app.listener.WorkRuleListener
import club.xiaojiawei.hs.app.starter.InjectGameStarter
import club.xiaojiawei.hs.app.starter.InjectedAfterStarter
import club.xiaojiawei.hs.app.status.ScriptStatus
import club.xiaojiawei.hs.host.update.AbstractRepository
import club.xiaojiawei.hs.host.update.ReleaseRepositoryEnum
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.Path

/**
 * @author 肖嘉威 xjw580@qq.com
 * @date 2024/10/2 13:19
 */
object ConfigExUtil {

    fun getSearchCardTableColumn(): SearchCardTableColumnConfig =
        requireNotNull(
            ConfigUtil.getObject(
                ConfigEnum.CARD_SEARCH_TABLE_COLUMNS,
                SearchCardTableColumnConfig::class.java
            )
        )

    fun storeSearchCardTableColumn(config: SearchCardTableColumnConfig) {
        ConfigUtil.putObject(ConfigEnum.CARD_SEARCH_TABLE_COLUMNS, config)
    }

    private val objectMapper: ObjectMapper by lazy {
        jacksonObjectMapper().apply {
            registerModule(JavaTimeModule())
        }
    }

    fun storeGamePath(gameInstallPath: String?): Boolean {
        gameInstallPath ?: return false

        if (Path.of(gameInstallPath, GAME_PROGRAM_NAME).toFile().exists()) {
            ConfigUtil.putString(ConfigEnum.GAME_PATH, gameInstallPath)
            return true
        }
        return false
    }

    fun storePlatformPath(platformInstallPath: String?): Boolean {
        platformInstallPath ?: return false
        val programAbsolutePath =
            if (platformInstallPath.endsWith(".exe")) {
                platformInstallPath
            } else {
                platformInstallPath + File.separator + PLATFORM_PROGRAM_NAME
            }
        if (File(programAbsolutePath).exists()) {
            ConfigUtil.putString(ConfigEnum.PLATFORM_PATH, programAbsolutePath)
            return true
        }
        return false
    }

    fun getExitHotKey(): HotKey? = ConfigUtil.getObject(ConfigEnum.EXIT_HOT_KEY, HotKey::class.java)

    fun storeExitHotKey(hotKey: HotKey) {
        ConfigUtil.putObject(ConfigEnum.EXIT_HOT_KEY, hotKey)
    }

    fun getPauseHotKey(): HotKey? = ConfigUtil.getObject(ConfigEnum.PAUSE_HOT_KEY, HotKey::class.java)

    fun storePauseHotKey(hotKey: HotKey) {
        ConfigUtil.putObject(ConfigEnum.PAUSE_HOT_KEY, hotKey)
    }

    fun getFileLogLevel(): Level = Level.toLevel(ConfigUtil.getString(ConfigEnum.FILE_LOG_LEVEL))

    fun storeFileLogLevel(level: String) {
        ConfigUtil.putString(ConfigEnum.FILE_LOG_LEVEL, level)
        ScriptStatus.fileLogLevel = getFileLogLevel().toInt()
    }

    fun storeMouseControlMode(mouseControlModeEnum: MouseControlModeEnum): Boolean {
        val oldMouseControlMode = getMouseControlMode()
        ConfigUtil.putString(ConfigEnum.MOUSE_CONTROL_MODE, mouseControlModeEnum.name)
        when (mouseControlModeEnum) {
            MouseControlModeEnum.MESSAGE -> {
                if (oldMouseControlMode === MouseControlModeEnum.DRIVE) {
                    DriverInitializer().uninstall()
                }
                if (GameUtil.isAliveOfGame()){
                    InjectGameStarter().apply {
                        setNextStarter(InjectedAfterStarter())
                    }.start()
                }
            }

            MouseControlModeEnum.EVENT -> {
                if (oldMouseControlMode === MouseControlModeEnum.DRIVE) {
                    DriverInitializer().uninstall()
                }
                InjectionManager.setGameFeature(ConfigEnum.MOUSE_CONTROL_MODE, false)
            }

            MouseControlModeEnum.DRIVE -> {
                DriverInitializer().install()
                InjectionManager.setGameFeature(ConfigEnum.MOUSE_CONTROL_MODE, false)
            }
        }
        return true
    }

    fun getMouseControlMode(): MouseControlModeEnum =
        MouseControlModeEnum.fromString(ConfigUtil.getString(ConfigEnum.MOUSE_CONTROL_MODE))

    fun storeTopGameWindow(enabled: Boolean) {
        ConfigUtil.putBoolean(ConfigEnum.TOP_GAME_WINDOW, enabled)
        if (enabled) {
            if (WorkRuleListener.working) {
                CSystemDll.INSTANCE.topWindow(ScriptStatus.gameHWND, true)
            }
        } else {
            CSystemDll.INSTANCE.topWindow(ScriptStatus.gameHWND, false)
        }
    }

    fun getUpdateSource(): AbstractRepository {
        return resolveUpdateSource(
            ConfigUtil.getString(ConfigEnum.UPDATE_SOURCE),
            ConfigUtil.getString(ConfigEnum.CUSTOM_UPDATE_SERVER_DOMAIN),
            ConfigUtil.getString(ConfigEnum.CUSTOM_UPDATE_SERVER_USER)
        )
    }

    internal fun resolveUpdateSource(
        source: String,
        customDomain: String,
        customUser: String
    ): AbstractRepository {
        val repository = ReleaseRepositoryEnum.entries.firstOrNull { it.label.equals(source, ignoreCase = true) }
            ?: if (source.isBlank()) ReleaseRepositoryEnum.GITEE
            else error("当前版本不支持更新源：${source.lowercase()}")
        if (repository == ReleaseRepositoryEnum.CUSTOM) {
            check(customDomain.isNotBlank()) { "自定义更新源未配置服务器地址" }
        }
        return AbstractRepository.of(repository, customDomain, customUser, PROJECT_NAME)
    }

    fun storePreventAntiCheat(status: Boolean) {
        ConfigUtil.putBoolean(ConfigEnum.PREVENT_AC, status, true)
        val gameDir = File(ConfigUtil.getString(ConfigEnum.GAME_PATH))
        if (gameDir.exists()) {
            val acFile = gameDir.resolve(".ac")
            if (acFile.exists()) {
                Files.setAttribute(acFile.toPath(), "dos:hidden", false)
            }
            FileOutputStream(acFile).use {
                it.write(status.toString().toByteArray())
            }
            Files.setAttribute(acFile.toPath(), "dos:hidden", true)
        }
    }

    fun getWorkRuleSet(): MutableList<WorkRuleSet> =
        ConfigUtil.getArray(
            ConfigEnum.WORK_TIME_RULE_SET,
            WorkRuleSet::class.java,
        ) ?: mutableListOf()

    fun storeWorkRuleSet(workRuleSets: List<WorkRuleSet>) {
        ConfigUtil.putString(ConfigEnum.WORK_TIME_RULE_SET, objectMapper.writeValueAsString(workRuleSets))
    }

    /**
     * @return 长度为7的集合，依次记录周一到周日的[WorkRuleSet.id]
     */
    fun getWorkRuleSetting(): MutableList<String> {
        return ConfigUtil.getArray(
            ConfigEnum.WORK_TIME_SETTING,
            String::class.java,
        ) ?: let {
            val res = mutableListOf<String>()
            for (i in 0 until 7) {
                res.add("")
            }
            return res
        }
    }

    /**
     * @param workRuleSetting 长度为7的集合，依次记录周一到周日的[WorkRuleSet.id]
     */
    fun storeWorkRuleSetting(workRuleSetting: List<String>) {
        ConfigUtil.putString(ConfigEnum.WORK_TIME_SETTING, objectMapper.writeValueAsString(workRuleSetting))
    }

    fun getGameStartupMode(): MutableList<GameStartupModeEnum> {
        return ConfigUtil.getArray(
            ConfigEnum.GAME_STARTUP_MODE,
            GameStartupModeEnum::class.java,
        ) ?: GameStartupModeEnum.entries.toMutableList()
    }

    fun storeGameStartupMode(gameStartupModeEnums: List<GameStartupModeEnum>) {
        ConfigUtil.putString(ConfigEnum.GAME_STARTUP_MODE, objectMapper.writeValueAsString(gameStartupModeEnums))
    }

    fun getSoftProtectedMode(): SoftProtectedModeEnum {
        return ConfigUtil.getObject(
            ConfigEnum.SOFT_PROTECTED_MODE,
            SoftProtectedModeEnum::class.java,
        ) ?: SoftProtectedModeEnum.NONE
    }

    fun storeSoftProtectedMode(softProtectedModeEnum: SoftProtectedModeEnum) {
        ConfigUtil.putObject(ConfigEnum.SOFT_PROTECTED_MODE, softProtectedModeEnum)
    }

    fun getChooseDeckPos(): MutableList<Int> {
        return ConfigUtil.getArray(
            ConfigEnum.CHOOSE_DECK_POS,
            Int::class.java,
        ) ?: mutableListOf<Int>()
    }

    fun storeChooseDeckPos(chooseDeckPos: List<Int>) {
        ConfigUtil.putArray(ConfigEnum.CHOOSE_DECK_POS, chooseDeckPos)
    }

    fun getGameTask(): GameTask {
        return ConfigUtil.getObject(ConfigEnum.GAME_TASK_STATUS, GameTask::class.java)
            ?: try {
                objectMapper.readValue(ConfigEnum.GAME_TASK_STATUS.defaultValue, GameTask::class.java)
            } catch (e: Exception) {
                GameTask()
            }
    }

    fun storeGameTask(gameTaskStatus: GameTask) {
        ConfigUtil.putString(ConfigEnum.GAME_TASK_STATUS, objectMapper.writeValueAsString(gameTaskStatus))
    }

    fun getWindowConfig(): MutableList<WindowConfig> {
        return ConfigUtil.getArray(ConfigEnum.WINDOW_CONFIG, WindowConfig::class.java)
            ?: mutableListOf()
    }

    fun storeWindowConfig(windowConfigs: List<WindowConfig>) {
        ConfigUtil.putString(ConfigEnum.WINDOW_CONFIG, objectMapper.writeValueAsString(windowConfigs))
    }

}
