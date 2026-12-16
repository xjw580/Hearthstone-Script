package club.xiaojiawei.hs.app.initializer

import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.consts.GAME_CN_NAME
import club.xiaojiawei.hs.app.consts.GAME_US_NAME
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.utils.ConfigUtil
import club.xiaojiawei.hs.app.utils.FileUtil
import club.xiaojiawei.hs.app.utils.SystemUtil
import club.xiaojiawei.hs.app.utils.go
import club.xiaojiawei.hs.common.util.isTrue
import club.xiaojiawei.hs.host.logging.GameLogConfig
import java.nio.file.Path

/**
 * 开启游戏日志输出
 * @author 肖嘉威
 * @date 2023/7/4 11:33
 */
class GameLogInitializer : AbstractInitializer() {

    public override fun exec() {
        val gameLogConfigFile = Path.of(
            System.getenv("LOCALAPPDATA"), "Blizzard", GAME_US_NAME, GameLogConfig.LOG_CONFIG_FILE_NAME,
        ).toFile()
        if (gameLogConfigFile.isDirectory || !gameLogConfigFile.exists()) {
            FileUtil.deleteFile(gameLogConfigFile)
            gameLogConfigFile.parentFile.mkdirs()
            gameLogConfigFile.createNewFile()
        }
        val gameLog = gameLogConfigFile.readText()
        val enabledLog = GameLogConfig.enableObservationLogs(gameLog)
        (gameLog != enabledLog).isTrue {
            gameLogConfigFile.writeText(enabledLog)
            val text = "${GAME_CN_NAME}日志配置已更改，请重启${GAME_CN_NAME}，否则脚本将无法正常运行"
            log.info { text }
            go {
                Thread.sleep(3000)
                SystemUtil.messageInfoOk(text)
            }
        }

        val gamePath = ConfigUtil.getString(ConfigEnum.GAME_PATH)
        if (gamePath.isBlank()) {
            log.warn { "未设置游戏安装目录，无法修改日志大小限制" }
            return
        }
        val clientConfigFile = Path.of(gamePath, GameLogConfig.CLIENT_CONFIG_FILE_NAME).toFile()
        if (clientConfigFile.isDirectory || !clientConfigFile.exists()) {
            FileUtil.deleteFile(clientConfigFile)
            clientConfigFile.parentFile.mkdirs()
            clientConfigFile.createNewFile()
        }
        val shouldLogLimitSize = ConfigUtil.getInt(ConfigEnum.GAME_LOG_LIMIT).let {
            if (it < 0) 10240 else it
        }
        val clientConfig = clientConfigFile.readText()
        val updatedConfig = GameLogConfig.setFileSizeLimit(clientConfig, shouldLogLimitSize)
        (clientConfig != updatedConfig).isTrue {
            clientConfigFile.writeText(updatedConfig)
            log.warn { "游戏日志大小限制已修改为${shouldLogLimitSize}KB，重启游戏生效" }
        }

    }

}
