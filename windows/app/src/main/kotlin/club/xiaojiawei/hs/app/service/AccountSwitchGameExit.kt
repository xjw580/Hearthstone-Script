package club.xiaojiawei.hs.app.service

import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.consts.GAME_MODE_LOG_NAME
import club.xiaojiawei.hs.app.enums.GameCaptureModeEnum
import club.xiaojiawei.hs.app.enums.GameLogModeEnum
import club.xiaojiawei.hs.app.interfaces.LogFile
import club.xiaojiawei.hs.app.listener.log.DiskLogFile
import club.xiaojiawei.hs.app.listener.log.GameLogOwner
import club.xiaojiawei.hs.app.listener.log.MemoryChannelUnavailableException
import club.xiaojiawei.hs.app.listener.log.MemoryLogFile
import club.xiaojiawei.hs.app.plugin.*
import club.xiaojiawei.hs.app.status.ScriptStatus
import club.xiaojiawei.hs.app.utils.GameUtil
import club.xiaojiawei.hs.automation.ScreenLogHistory
import club.xiaojiawei.hs.runtime.ConcedeSubmission
import club.xiaojiawei.hs.runtime.GameScreenEnum
import club.xiaojiawei.hs.runtime.ScreenModeFields
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit

/**
 * 切换战网账号前退出当前炉石对局
 * @author 肖嘉威
 * @date 2026/11/22 18:08
 */
internal object AccountSwitchGameExit {
    fun close(
        isRunning: () -> Boolean = GameUtil::isAliveOfGame,
        prepare: (() -> Unit) -> Unit = ::prepareCurrentGame,
        stopGame: () -> Unit = { GameUtil.killGame(true) },
        checkCurrent: () -> Unit,
    ) {
        checkCurrent()
        if (!isRunning()) return
        try {
            prepare(checkCurrent)
        } catch (failure: InterruptedException) {
            Thread.currentThread().interrupt()
            throw failure
        } catch (failure: Exception) {
            checkCurrent()
            log.warn(failure) { "切换账号：无法完成对局检查或投降，直接关闭游戏：${failure.message}" }
        }
        checkCurrent()
        if (Thread.currentThread().isInterrupted) throw CancellationException("切换账号已取消")
        stopGame()
        check(!isRunning()) { "等待旧炉石进程退出" }
    }

    private fun prepareCurrentGame(checkCurrent: () -> Unit) {
        val owner = GameLogOwner.currentGame()
        val source = owner?.let(::openScreenLog)
        if (source == null) {
            log.warn { "切换账号：无法识别当前炉石界面，直接关闭游戏" }
            return
        }
        source.use {
            prepareToClose(source, checkCurrent) { leftGameplay ->
                concede({
                    checkCurrent()
                    check(GameLogOwner.currentGame() == owner) { "炉石进程已改变" }
                }, leftGameplay)
            }
        }
    }

    internal fun prepareToClose(source: LogFile, checkCurrent: () -> Unit = {}, surrender: (() -> Boolean) -> Unit) {
        val diskHistory = (source as? MemoryLogFile)?.producer?.let(::openDiskLog)?.use { disk ->
            generateSequence(disk::readLine).filter { ScreenModeFields.parse(it).isNotEmpty() }.toList()
        }.orEmpty()
        if (source is DiskLogFile) source.seekLastLine { line -> ScreenModeFields.parse(line).any { it.current } }
        val history = ScreenLogHistory.restore(diskHistory, generateSequence(source::readLine))
        if (source is MemoryLogFile) source.verifySession()
        fun update() {
            while (true) history.accept(source.readLine() ?: break)
        }
        if (history.pending == GameScreenEnum.GAMEPLAY) {
            log.info { "切换账号：正在进入对局，等待游戏界面" }
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
            while (history.pending == GameScreenEnum.GAMEPLAY) {
                checkCurrent()
                if (System.nanoTime() >= deadline) {
                    log.warn { "切换账号：等待对局界面超时，直接关闭游戏" }
                    return
                }
                Thread.sleep(100)
                update()
            }
        }
        if (history.current == GameScreenEnum.GAMEPLAY) {
            log.info { "切换账号：检测到炉石对局，准备投降" }
            surrender {
                update()
                history.current != null && history.current != GameScreenEnum.UNKNOW &&
                        history.current != GameScreenEnum.GAMEPLAY && history.pending == null
            }
        } else if (history.current == null || history.current == GameScreenEnum.UNKNOW) {
            log.warn { "切换账号：无法识别当前炉石界面，直接关闭游戏" }
        } else {
            log.info { "切换账号：当前为${history.current?.label}，直接关闭游戏" }
        }
    }

    private fun openScreenLog(owner: GameLogOwner): LogFile? {
        if (ScriptStatus.gameLogMode == GameLogModeEnum.MEMORY) {
            val memory = try {
                MemoryLogFile(GAME_MODE_LOG_NAME)
            } catch (_: MemoryChannelUnavailableException) {
                null
            }
            if (memory != null) {
                if (memory.producer == owner && !memory.historyLost) return memory
                memory.close()
            }
        }
        return openDiskLog(owner)
    }

    private fun openDiskLog(owner: GameLogOwner): DiskLogFile? {
        val path = GameUtil.getLatestLogDir()?.resolve(GAME_MODE_LOG_NAME) ?: return null
        if (!path.isFile || !owner.holds(path.toPath())) return null
        return DiskLogFile(path.path)
    }

    private fun concede(checkCurrent: () -> Unit, leftGameplay: () -> Boolean) {
        val frames = SharedGameFrames({ openFrameSource(GameCaptureModeEnum.WGC) }, gate = GameCaptureGate)
        val deadline = System.nanoTime() + ConcedeSubmission.timeout.toNanos()
        fun checkPlaying() {
            checkCurrent()
            if (leftGameplay()) throw GameAlreadyEnded()
            check(System.nanoTime() < deadline) { "等待投降超时" }
        }

        val input = NativeDesktopInput()
        try {
            input.exclusive {
                checkPlaying()
                input.awaitResponse(::checkPlaying)
                val geometry = checkNotNull(input.geometry()) { "无法读取投降窗口" }
                ConcedeMenuFlow.submit(input, geometry, { OpenCvConcedeMenuCheck(frames = frames) }, ::checkPlaying) {
                    log.info { "切换账号：已点击认输，等待离开对局" }
                }
            }
        } catch (_: GameAlreadyEnded) {
            log.info { "切换账号：已离开对局，关闭游戏" }
        }
    }

    private class GameAlreadyEnded : RuntimeException()
}
