package club.xiaojiawei.hs.runtime

import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.api.SyncStatusEnum
import club.xiaojiawei.hs.core.LocalPlayerResolver
import club.xiaojiawei.hs.core.MemoryPowerLogReader
import club.xiaojiawei.hs.core.MemoryPowerLogReader.Companion.CHANNEL_HISTORY_MISSING
import club.xiaojiawei.hs.core.PowerLogActivityEnum
import club.xiaojiawei.hs.core.PowerLogPollResult

/**
 * 按当前界面、客户端参赛记录及对局进度决定是否接管或进入恢复。
 * @author 肖嘉威
 * @date 2026/11/26 16:35
 */
class GameplayTakeover(
    private val screen: () -> Long?,
    private val automatic: () -> Boolean = { false },
    private val recoveryActive: () -> Boolean = { false },
    private val cancelBeforeConcede: () -> Boolean = { false },
    private val cancelRecovery: () -> Unit = {},
) {
    /**
     * 本轮对局观测。sourceId 使用宿主原有的日志源标识比较同一来源。
     */
    data class Observation(
        val snapshot: GameSnapshot,
        val identity: LocalPlayerResolver.Resolution,
        val caughtUp: Boolean,
        val decisionReady: Boolean,
        val available: Boolean,
        val liveActivity: PowerLogActivityEnum?,
        val historyBoundaryMissing: Boolean,
        val historyTruncated: Boolean,
        val channelHistoryMissing: Boolean,
        val producerSession: String?,
        val sourceId: Any? = null,
    ) {
        companion object {
            fun from(result: MemoryPowerLogReader.PollResult) =
                from(result, result.logIdentity, result.producerSession, result.historyTruncated)

            fun from(
                result: PowerLogPollResult, identity: LocalPlayerResolver.Resolution, producerSession: String?,
                historyTruncated: Boolean, sourceId: Any? = null,
            ) = Observation(
                snapshot = result.frame.snapshot,
                identity = identity,
                caughtUp = result.caughtUp,
                decisionReady = result.frame.decisionReady,
                available = result.available,
                liveActivity = result.liveActivity,
                historyBoundaryMissing = result.historyBoundaryMissing,
                historyTruncated = historyTruncated,
                channelHistoryMissing = result.sourceDiagnostics.any { it.code == CHANNEL_HISTORY_MISSING },
                producerSession = producerSession,
                sourceId = sourceId,
            )
        }
    }

    enum class RecoveryEnum { CONCEDE, SETTLEMENT }

    data class Result(val admitted: Boolean, val recovery: RecoveryEnum? = null, val restored: Boolean = false)

    private data class PowerGame(
        val session: String,
        val epoch: Long,
        val producer: String?,
        val sourceId: Any?,
    )

    private data class Game(val screen: Long, val power: PowerGame)
    private data class Participation(val producer: String?, val sourceId: Any?, val start: Long)

    private fun Observation.powerGame() =
        PowerGame(snapshot.version.sessionId, snapshot.version.epoch, producerSession, sourceId)

    private var game: Game? = null
    private var departed: PowerGame? = null
    private var outsideMatch: PowerGame? = null
    private var networkStart = -1L
    private var live = false
    private var rebuildingScreen: Long? = null
    private var admitted = false
    private var concession: Participation? = null
    private var lastSubmitted: Participation? = null

    @Volatile
    var ended = false
        private set

    @Synchronized
    fun beginObservation() {
        rebuildingScreen = screen()
    }

    fun unavailable() {
        update(null, screen(), ClientMatchTracker.Match())
    }

    @Synchronized
    fun update(
        observation: Observation?, revision: Long?, sources: GameLogSources, isCurrent: () -> Boolean = { true },
    ): Result {
        if (!sources.screenCaughtUp && revision != null && game?.screen == revision &&
            screen() == revision && isCurrent()
        ) return Result(false)
        val associated =
            observation?.takeIf { sources.screenCaughtUp && sources.powerFromScreen && !sources.conflictingMatch }
        return update(associated, revision, sources.match, isCurrent)
    }

    @Synchronized
    fun update(
        observation: Observation?,
        revision: Long?,
        match: ClientMatchTracker.Match,
        isCurrent: () -> Boolean = { true },
    ): Result {
        val actualScreen = screen()
        if (actualScreen != rebuildingScreen) rebuildingScreen = null
        if (revision == null || observation == null || actualScreen != revision || !isCurrent() || !observation.available) {
            resetGame()
            return Result(false)
        }
        if (observation.channelHistoryMissing) rebuildingScreen = revision
        val snapshot = observation.snapshot
        val identity = observation.identity
        val power = observation.powerGame()
        val participant = match.state == ClientMatchTracker.StateEnum.PLAYING
        val identified = identity.observationPlayerId != null && observation.caughtUp &&
                snapshot.syncStatus == SyncStatusEnum.SYNCHRONIZED
        if (match.state == ClientMatchTracker.StateEnum.OUTSIDE || match.state == ClientMatchTracker.StateEnum.ENDED) {
            outsideMatch = power
        }
        if (power == departed) return Result(false)
        val current = Game(revision, power)
        if (game == current && match.start >= 0 && networkStart >= 0 && networkStart != match.start) {
            departed = power
            rebuildingScreen = null
            resetGame()
            return Result(false)
        }
        if (game != current) {
            resetGame()
            game = current
        }
        if (match.start >= 0) networkStart = match.start
        if (identity.spectating || match.state == ClientMatchTracker.StateEnum.OUTSIDE) {
            rebuildingScreen = null
            resetGame()
            return Result(false)
        }
        if (observation.liveActivity != null && observation.liveActivity != PowerLogActivityEnum.ENDED) live = true
        if (observation.liveActivity == PowerLogActivityEnum.IN_PROGRESS && outsideMatch == power) outsideMatch = null

        val terminalPlayer = identity.hasEnded(snapshot)
        if (match.state == ClientMatchTracker.StateEnum.ENDED || observation.liveActivity == PowerLogActivityEnum.ENDED ||
            snapshot.syncStatus == SyncStatusEnum.ENDED || terminalPlayer
        ) {
            // 补读到旧局结束时只关闭许可，直到真实结算或客户端主动退出得到确认。
            ended = true
        }
        if (ended) {
            rebuildingScreen = null
            val finalFrame = admitted && (terminalPlayer || snapshot.syncStatus == SyncStatusEnum.ENDED)
            val regularCompletion = admitted && snapshot.syncStatus == SyncStatusEnum.ENDED
            val needsSettlement = !regularCompletion && !recoveryActive() && automatic() &&
                    (match.state == ClientMatchTracker.StateEnum.ENDED ||
                            observation.liveActivity == PowerLogActivityEnum.ENDED || live && terminalPlayer)
            return Result(finalFrame, RecoveryEnum.SETTLEMENT.takeIf { needsSettlement })
        }
        val missingIdentity = identity.observationPlayerId == null && identity.playerEntityId() == null &&
                snapshot.step.startsWith("MAIN_") && observation.caughtUp && observation.decisionReady
        val cannotRestore = observation.historyBoundaryMissing || missingIdentity ||
                observation.caughtUp && snapshot.syncStatus == SyncStatusEnum.DESYNCHRONIZED
        if ((!participant || !cannotRestore || identified) && concession != null) cancelUnsent()
        if (match.state == ClientMatchTracker.StateEnum.READING ||
            !participant && (networkStart >= 0 || observation.historyTruncated)
        ) return Result(false)
        val claim = Participation(power.producer, power.sourceId, match.start)
        if (recoveryActive() || claim == lastSubmitted) return Result(false)
        val currentMatch = participant && outsideMatch != power
        if (currentMatch && !identified && cannotRestore && automatic()) {
            concession = claim
            return Result(false, RecoveryEnum.CONCEDE)
        }
        if (!identified || !live && !currentMatch) return Result(admitted)
        val restored = rebuildingScreen == revision || !admitted && !live
        if (restored) {
            rebuildingScreen = null
            PowerLogDiagnostics.gameRestored()
        }
        admitted = true
        return Result(admitted, restored = restored)
    }

    @Synchronized
    fun canResumeSuspended(): Boolean = !recoveryActive() && admitted && !ended

    private fun cancelUnsent() {
        if (!recoveryActive()) return
        if (cancelBeforeConcede()) concession = null else lastSubmitted = concession
    }

    private fun resetGame() {
        if (concession != null) cancelUnsent()
        concession = null
        cancelRecovery()
        game = null
        networkStart = -1
        ended = false
        live = false
        admitted = false
    }

    @Synchronized
    fun close() {
        resetGame()
        departed = null
        rebuildingScreen = null
        outsideMatch = null
    }
}

/**
 * 当前版本中本方玩家是否收到终局状态。
 */
fun LocalPlayerResolver.Resolution.hasEnded(snapshot: GameSnapshot): Boolean {
    if (version != snapshot.version || observationPlayerId == null) return false
    val player = snapshot.entities[playerEntityId()] ?: return false
    return when (player.tags["PLAYSTATE"]) {
        "CONCEDED", "WON", "LOST", "TIED" -> true
        else -> false
    }
}
