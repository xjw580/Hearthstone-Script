package club.xiaojiawei.hs.runtime

import org.slf4j.LoggerFactory
import java.time.Duration
import java.time.LocalTime

/**
 * 炉石客户端场景与日志显示名称。
 * @author 肖嘉威
 * @date 2026/11/29 20:03
 */
enum class GameScreenEnum(val label: String) {
    STARTUP("准备界面"),
    LOGIN("登录界面"),
    HUB("主界面"),
    TOURNAMENT("传统对战界面"),
    PACKOPENING("开包界面"),
    COLLECTIONMANAGER("我的收藏界面"),
    ADVENTURE("冒险模式界面"),
    LETTUCE_MAP("佣兵战纪界面"),
    BACON("酒馆战棋界面"),
    BACON_COLLECTION("酒馆战棋收藏界面"),
    GAMEPLAY("游戏界面"),
    GAME_MODE("其他模式"),
    FATAL_ERROR("致命错误"),
    DRAFT("竞技场界面"),
    PVP_DUNGEON_RUN("对决界面"),
    FRIENDLY("友谊赛界面"),
    TAVERN_BRAWL("乱斗界面"),
    LUCKY_DRAW("抽奖界面"),
    JOURNAL("日志界面"),
    UNKNOW("未知界面");

    companion object {
        fun parse(value: String): GameScreenEnum? = try {
            valueOf(value.trim().uppercase())
        } catch (_: IllegalArgumentException) {
            ScreenModeLog.logger.warn("未适配{}", value)
            null
        }
    }
}

/**
 * 记录界面日志中的切换目标、确认超时及已开始执行的页面。
 */
class ScreenModeLog(private val schedule: (Long, Runnable) -> Runnable) {
    private var pending: GameScreenEnum? = null
    private var cancelTimeout: Runnable? = null
    private var sequence = 0L

    @Synchronized
    fun preparing(mode: GameScreenEnum?) {
        if (pending == mode) return
        cancelTimeout?.run()
        cancelTimeout = null
        pending = mode
        val revision = ++sequence
        if (mode == null) return
        logger.info("准备进入【{}】", mode.label)
        cancelTimeout = schedule(5_000L) {
            synchronized(this) {
                if (sequence == revision) {
                    logger.warn("尚未收到进入{}的日志确认，保持当前界面状态并等待日志", mode.label)
                }
            }
        }
    }

    fun reset(hadCurrent: Boolean) {
        preparing(null)
        if (hadCurrent) logger.info("已重置模式状态")
    }

    companion object {
        internal val logger = LoggerFactory.getLogger(ScreenModeLog::class.java)
        fun checkDelay(line: String) {
            if (line.getOrNull(1) != ' ' || line.getOrNull(4) != ':') return
            val timestamp = LocalTime.parse(line.substring(2).substringBefore(' '))
            val delay = Duration.between(timestamp, LocalTime.now()).toMillis()
            if (delay > 1500) logger.warn("LoadingScreen.log 界面日志延迟 {}ms", delay)
        }

        fun switched(mode: GameScreenEnum) {
            logger.info("切换到【{}】", mode.label)
        }

        fun enteredGameplay(previous: String?) {
            if (previous == null || previous == GameScreenEnum.LOGIN.name)
                logger.info("已进入正在进行的对局，等待新日志核心重建状态和确认本方身份")
        }

        fun restartingFatal() {
            logger.info("发生致命错误，准备重启游戏")
        }

        fun navigatingFrom(page: GamePageEnum, destination: GamePageEnum) {
            when (page) {
                GamePageEnum.HUB -> logger.info("准备进入指定模式")
                GamePageEnum.BACON, GamePageEnum.BACON_COLLECTION, GamePageEnum.COLLECTION,
                GamePageEnum.DRAFT, GamePageEnum.JOURNAL, GamePageEnum.LETTUCE_MAP,
                GamePageEnum.LUCKY_DRAW, GamePageEnum.PACKOPENING, GamePageEnum.TAVERN_BRAWL ->
                    logger.info("从{}返回{}", GameScreenEnum.valueOf(page.mode).label, GameScreenEnum.valueOf(destination.mode).label)
                else -> Unit
            }
        }
    }
}
