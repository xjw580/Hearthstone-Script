package club.xiaojiawei.hs.app.listener.log

import club.xiaojiawei.hs.app.bean.Deck
import club.xiaojiawei.hs.app.consts.GAME_DECKS_LOG_NAME
import club.xiaojiawei.hs.app.interfaces.LogFile
import club.xiaojiawei.hs.app.listener.WorkRuleListener
import club.xiaojiawei.hs.host.logging.DeckLogParser
import java.util.concurrent.TimeUnit

/**
 * 套牌日志监听器
 * @author 肖嘉威
 * @date 2023/9/20 16:43
 */

object DeckLogListener : AbstractLogListener(GAME_DECKS_LOG_NAME, 0, 1500L, TimeUnit.MILLISECONDS) {

    @Volatile
    var DECKS: List<Deck> = emptyList()
        private set

    private var parser = DeckLogParser()
    private val parserLock = Any()
    private var parsedFile: LogFile? = null

    var dealing = false

    fun invalidateSnapshot() = synchronized(parserLock) {
        parser = DeckLogParser()
        parsedFile = null
        DECKS = emptyList()
    }
    override fun onInputReset() = invalidateSnapshot()

    override fun dealOldLog() {
        if (dealing) return
        dealing = true
        try {
            logFile?.let { file ->
                synchronized(parserLock) {
                    if (parsedFile !== file) {
                        parser.resetInput()
                        parsedFile = file
                    }
                }
                while (WorkRuleListener.working && !Thread.currentThread().isInterrupted) {
                    val line = file.readLine() ?: break
                    synchronized(parserLock) {
                        if (parsedFile === file && WorkRuleListener.working) parser.accept(line)?.let { decks ->
                            DECKS = decks.map { Deck(it.name, it.id, it.code) }
                        }
                    }
                }
            }
        } finally {
            dealing = false
        }
    }

    override fun dealNewLog() {
        dealOldLog()
    }

}
