package club.xiaojiawei.hs.app.listener.log

import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.consts.GAME_MODE_LOG_NAME
import club.xiaojiawei.hs.app.consts.GAME_NET_LOG_NAME
import club.xiaojiawei.hs.app.consts.GAME_WAR_LOG_NAME
import club.xiaojiawei.hs.app.core.Core
import club.xiaojiawei.hs.app.listener.WorkRuleListener
import club.xiaojiawei.hs.app.status.Mode
import club.xiaojiawei.hs.app.utils.GameUtil
import club.xiaojiawei.hs.automation.GameLogReader
import club.xiaojiawei.hs.automation.ScreenLogHistory
import club.xiaojiawei.hs.core.ChannelSource
import club.xiaojiawei.hs.host.logging.MemoryLogWait
import club.xiaojiawei.hs.runtime.ScreenModeFields
import java.io.IOException
import java.nio.file.Path

/**
 * 为当前炉石进程提供内存或磁盘日志通道。
 * @author 肖嘉威
 * @date 2026/10/24
 */
internal class GameObservationReader(private val memory: Boolean) : AutoCloseable {
    private var directory: Path? = null
    private val screenWait = MemoryLogWait()
    private val powerWait = MemoryLogWait()
    private val logs = GameLogReader(
        source(GAME_MODE_LOG_NAME).invoke(),
        source(GAME_NET_LOG_NAME).invoke(),
        powerSource = source(GAME_WAR_LOG_NAME),
        diskLog = !memory,
        screen = ScreenLogHistory(Mode.screenLog),
        screenHistory = if (memory) ::readDiskHistory else null,
        powerIdle = Core.powerIdle,
        onScreen = Mode::observe,
    )

    val powerPath: Path? get() = if (memory) null else directory?.resolve(GAME_WAR_LOG_NAME)
    var latest: GameLogReader.Observation? = null
        private set

    private fun source(name: String): () -> ChannelSource {
        if (memory) return { NativeMemoryChannelSource(name) }
        return DiskLogChannelSource({ directory?.resolve(name) }, verifyOwner = name == GAME_NET_LOG_NAME)::open
    }

    fun poll(): GameLogReader.Observation {
        latest = null
        if (!memory) directory = GameUtil.getLatestLogDir()?.toPath()?.toAbsolutePath()?.normalize()
        val observation = logs.poll()
        if (memory) {
            screenWait.observe(
                GAME_MODE_LOG_NAME,
                observation.screenProducer != null
            ) { message -> log.warn { message } }
            powerWait.observe(
                GAME_WAR_LOG_NAME,
                observation.result?.available != false
            ) { message -> log.warn { message } }
        } else {
            val path = powerPath
            if (path != null && logs.exhaustedDiskSource?.session == DiskLogChannelSource.producerId(path.parent)) {
                GameLogCapacity.disk.markExhausted(path)
            }
        }
        if (observation.result != null) latest = observation
        return observation
    }

    private fun readDiskHistory(session: String): List<String> {
        val owner = GameLogOwner.fromSession(session) ?: return emptyList()
        val path = GameUtil.getLatestLogDir()?.toPath()?.resolve(GAME_MODE_LOG_NAME) ?: return emptyList()
        if (!path.toFile().isFile) return emptyList()
        return try {
            DiskLogFile(path.toString()).use { file ->
                if (!owner.holds(path)) return emptyList()
                generateSequence {
                    if (!WorkRuleListener.working || Thread.currentThread().isInterrupted) null else file.readLine()
                }.filter { ScreenModeFields.parse(it).isNotEmpty() }.toList()
            }
        } catch (failure: IOException) {
            log.warn(failure) { "无法补读界面日志：$path" }
            emptyList()
        } catch (failure: IllegalArgumentException) {
            log.warn(failure) { "磁盘界面日志记录无效：$path" }
            emptyList()
        }
    }

    fun pause() {
        latest = null
        logs.pause()
    }

    override fun close() {
        latest = null
        logs.close()
    }
}
