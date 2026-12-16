package club.xiaojiawei.hs.automation

import club.xiaojiawei.hs.core.AuxiliaryLogReader
import club.xiaojiawei.hs.core.ChannelSource
import club.xiaojiawei.hs.core.DiskMatchContinuity
import club.xiaojiawei.hs.core.MemoryPowerLogReader
import club.xiaojiawei.hs.runtime.ClientMatchLogReader
import club.xiaojiawei.hs.runtime.ClientMatchTracker
import club.xiaojiawei.hs.runtime.GameLogSources
import club.xiaojiawei.hs.runtime.GameScreenEnum
import club.xiaojiawei.hs.runtime.GameplayTakeover
import club.xiaojiawei.hs.runtime.PageNavigationScreen
import club.xiaojiawei.hs.runtime.ScreenModeFields
import java.util.UUID

/**
 * 按页面、参赛、对局的顺序读取当前炉石客户端的日志。
 * @author 肖嘉威
 * @date 2026/12/14 14:44
 */
class GameLogReader(
    screenSource: ChannelSource,
    matchSource: ChannelSource,
    private val powerSource: () -> ChannelSource,
    private val diskLog: Boolean,
    private val screen: ScreenLogHistory = ScreenLogHistory(),
    private val screenHistory: ((String) -> List<String>)? = null,
    val powerIdle: PowerLogIdleMonitor = PowerLogIdleMonitor(),
    private val onScreen: (PageNavigationScreen, String?, Boolean) -> Unit = { _, _, _ -> },
) : AutoCloseable {
    data class Observation(
        val screen: PageNavigationScreen,
        val screenProducer: String?,
        val screenCaughtUp: Boolean,
        val participation: ClientMatchLogReader.Observation,
        val result: MemoryPowerLogReader.PollResult?,
        val started: Boolean,
        val destroyed: Boolean,
    ) {
        val match: ClientMatchTracker.Match get() = participation.match
        val matchProducer: String? get() = participation.producer
        val matchCaughtUp: Boolean get() = participation.caughtUp
        val screenKnown = screenProducer != null && screenCaughtUp && screen.current != null
        val sources = GameLogSources(
            screenProducer.takeIf { screen.hasGameplaySource }, result?.producerSession, participation, screenKnown,
        )

        fun update(
            takeover: GameplayTakeover, revision: Long?, isCurrent: () -> Boolean = { true },
        ): GameplayTakeover.Result {
            if (started) takeover.beginObservation()
            return takeover.update(result?.let { GameplayTakeover.Observation.from(it) }, revision, sources, isCurrent)
        }
    }

    private var restoring = screenHistory?.let { mutableListOf<String>() }
    private val screenLog = AuxiliaryLogReader("LoadingScreen.log", screenSource) {
        screen.invalidate()
        releasePower(sourceChanged = true)
        restoring = screenHistory?.let { mutableListOf() }
    }
    private val matchLog = ClientMatchLogReader(matchSource)

    private class ActiveGame(val revision: Long, val reader: MemoryPowerLogReader)

    private var game: ActiveGame? = null
    private var previousGame: ChannelSource.Cursor? = null
    private var continuity: DiskMatchContinuity? = null

    val exhaustedDiskSource get() = game?.reader?.exhaustedDiskSource

    fun stillExhausted(source: ChannelSource.Identity) = game?.reader?.stillExhausted(source) == true

    @Synchronized
    fun poll(
        reportTransitions: Boolean = true, maxLines: Int = 2_000, maxBytes: Int = 256 * 1024,
    ): Observation {
        if (!reportTransitions) screen.stopReporting()
        var destroyed = false
        val read = screenLog.poll { line, _, live ->
            val history = restoring
            if (history != null) {
                if (ScreenModeFields.parse(line).isNotEmpty()) history.add(line)
            } else if (!screen.accept(line, live) && live && "OnDestroy()" in line) {
                destroyed = true
            }
        }
        val session = read.producer
        if (read.caughtUp && session != null) {
            restoring?.let {
                screen.restore(ScreenLogHistory.restore(checkNotNull(screenHistory)(session), it.asSequence()))
                restoring = null
            }
            if (reportTransitions) screen.caughtUp()
        }
        val page = screen.snapshot()
        val participation = matchLog.poll(session)
        onScreen(page, session, read.caughtUp)
        if (read.caughtUp && page.current != null) {
            if (page.current != GameScreenEnum.GAMEPLAY.name || game?.let { it.revision != page.revision } == true) {
                releasePower(sourceChanged = false)
            }
        }
        val started = game == null
        val result = if (session != null && read.caughtUp && page.inGameplay) {
            val current = game ?: openGame(session, page.revision)
            observe(current.reader.poll(maxLines, maxBytes))
        } else null
        return Observation(page, session, read.caughtUp, participation, result, started && result != null, destroyed)
    }

    private fun openGame(session: String, revision: Long): ActiveGame {
        val reader = MemoryPowerLogReader(
            powerSource(), UUID.randomUUID().toString(), diskLog = diskLog,
            currentProducer = session, previousGame = previousGame,
            onWritePosition = powerIdle::observe,
        )
        if (diskLog && continuity == null) continuity = DiskMatchContinuity()
        return ActiveGame(revision, reader).also { game = it }
    }

    private fun observe(result: MemoryPowerLogReader.PollResult): MemoryPowerLogReader.PollResult {
        val disk = continuity ?: return result
        if (!result.available) return result
        val current = disk.observe(result.frame, result.logIdentity, result.caughtUp)
        if (current?.frame === result.frame && current.identity === result.logIdentity) return result
        return MemoryPowerLogReader.PollResult(
            current?.frame ?: result.frame, result.linesRead, result.bytesRead, result.caughtUp,
            result.sourceStatus, result.sourceDiagnostics,
            current?.identity ?: result.logIdentity.copy(playerId = null, observationPlayerId = null),
            result.producerSession, result.historyTruncated, result.historyBoundaryMissing, result.liveActivity,
        )
    }

    private fun releasePower(sourceChanged: Boolean) {
        if (sourceChanged) {
            continuity?.sourceChanged()
            previousGame = null
        } else {
            continuity = null
            game?.reader?.consumedCursor?.let { previousGame = it }
        }
        val previous = game
        game = null
        previous?.reader?.close()
    }

    @Synchronized
    fun pause() {
        stopReporting()
        game?.reader?.requireFreshActivity()
    }

    @Synchronized
    fun stopReporting() {
        screen.stopReporting()
    }

    @Synchronized
    override fun close() {
        stopReporting()
        try {
            releasePower(sourceChanged = false)
        } finally {
            try {
                screenLog.close()
            } finally {
                matchLog.close()
            }
        }
    }
}
