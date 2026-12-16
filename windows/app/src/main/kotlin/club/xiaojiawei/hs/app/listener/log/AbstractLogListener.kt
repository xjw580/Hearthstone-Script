package club.xiaojiawei.hs.app.listener.log

import club.xiaojiawei.hs.app.config.LISTEN_LOG_THREAD_POOL
import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.core.TaskManager
import club.xiaojiawei.hs.app.enums.GameLogModeEnum
import club.xiaojiawei.hs.app.interfaces.LogFile
import club.xiaojiawei.hs.app.interfaces.closer.ScheduledCloser
import club.xiaojiawei.hs.app.listener.WorkRuleListener
import club.xiaojiawei.hs.app.service.WorkAccountCoordinator
import club.xiaojiawei.hs.app.status.ScriptStatus
import club.xiaojiawei.hs.app.utils.GameUtil
import club.xiaojiawei.hs.common.util.isFalse
import club.xiaojiawei.hs.host.logging.MemoryLogWait
import java.nio.file.Path
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * @author 肖嘉威
 * @date 2023/9/20 16:54
 */
abstract class AbstractLogListener(
    protected var logFileName: String,
    protected var listenInitialDelay: Long,
    protected var listenPeriod: Long,
    protected var listenTimeUnit: TimeUnit
) : ScheduledCloser {

    init {
        TaskManager.addTask(this)
    }

    private val diskSource = DiskLogSource()
    private var memoryLogFile: MemoryLogFile? = null
    private val memoryLogWait = MemoryLogWait()

    val logFile: LogFile?
        get() = memoryLogFile ?: diskSource.file

    private var logScheduledFuture: ScheduledFuture<*>? = null
    private var activeSession: Any? = null
    var nextLogListener: AbstractLogListener? = null

    fun setNextLogListener(nextLogListener: AbstractLogListener): AbstractLogListener =
        nextLogListener.also { this.nextLogListener = it }

    protected abstract fun dealOldLog()
    protected abstract fun dealNewLog()

    private fun listenNextListener() {
        nextLogListener?.listen()
    }

    /** 新来源发布记录前清空界面与套牌状态。 */
    protected open fun onInputReset() {}

    /**
     * 游戏重启产生新目录时结束旧来源，随后从新文件头重放历史。
     * 文件尚未创建时保留轮询任务，由后续轮询打开，不暂停脚本。
     */
    @Synchronized
    internal fun pollDiskSource(path: Path?) {
        val change = diskSource.select(path)
        if (change.sourceChanged) onInputReset()
        if (change.opened) {
            log.info { "开始监听日志: ${diskSource.file?.path()}" }
            dealOldLog()
        }
        if (diskSource.file != null) dealNewLog()
    }

    @Synchronized
    internal fun pollMemorySource(open: () -> MemoryLogFile = { MemoryLogFile(logFileName) }) {
        try {
            if (memoryLogFile != null) {
                dealNewLog()
                return
            }
            val input = open()
            memoryLogFile = input
            if (input.historyLost) {
                log.warn { "$logFileName 初始历史已覆盖，等待新完整记录，不沿用旧界面或套牌状态" }
            }
            log.info { "开始监听日志: $logFileName" }
            dealOldLog()
            memoryLogWait.reset()
        } catch (_: MemoryChannelUnavailableException) {
            memoryLogFile?.let {
                it.close()
                memoryLogFile = null
                onInputReset()
            }
            memoryLogWait.observe(logFileName, false) { message -> log.warn { message } }
        } catch (replaced: MemoryLogReplacedException) {
            memoryLogFile?.close()
            memoryLogFile = null
            onInputReset()
            log.info { replaced.message }
        }
    }

    fun listen() {
        synchronized(this) {
            logScheduledFuture?.let {
                if (!it.isDone) {
                    log.warn { logFileName + "正在被监听，无法再次被监听" }
                    listenNextListener()
                    return
                }
            }
            closeLogFile()
            onInputReset()
            when (ScriptStatus.gameLogMode) {
                GameLogModeEnum.DISK ->
                    pollDiskSource(GameUtil.getLatestLogDir()?.resolve(logFileName)?.toPath())

                GameLogModeEnum.MEMORY -> pollMemorySource()
            }
            val session = Any()
            activeSession = session
            logScheduledFuture = LISTEN_LOG_THREAD_POOL.scheduleWithFixedDelay({
                val attempt = WorkAccountCoordinator.revision
                try {
                    synchronized(this) {
                        // 停止或重启后的旧任务不再拥有来源，不能重新打开已经关闭的文件。
                        if (activeSession === session) {
                            if (!WorkRuleListener.working) {
                                stopAll()
                            } else {
                                when (ScriptStatus.gameLogMode) {
                                    GameLogModeEnum.DISK ->
                                        pollDiskSource(GameUtil.getLatestLogDir()?.resolve(logFileName)?.toPath())

                                    GameLogModeEnum.MEMORY -> pollMemorySource()
                                }
                            }
                        }
                    }
                } catch (failure: Exception) {
                    if (failure is InterruptedException) Thread.currentThread().interrupt()
                    synchronized(this) {
                        if (activeSession === session) {
                            WorkAccountCoordinator.fail(failure, attempt)
                            stopAll()
                            onInputReset()
                        }
                    }
                }
            }, listenInitialDelay, listenPeriod, listenTimeUnit)
            listenNextListener()
        }
    }

    private fun closeLogFile() {
        synchronized(this) {
            diskSource.close()
            memoryLogWait.reset()
            memoryLogFile?.close()
            memoryLogFile = null
        }
    }

    private fun closeLogListener() {
        synchronized(this) {
            logScheduledFuture?.let {
                it.isDone.isFalse { it.cancel(true) }
            }
            logScheduledFuture = null
        }
    }

    @Synchronized
    override fun stopAll() {
        activeSession = null
        closeLogListener()
        closeLogFile()
    }
}
