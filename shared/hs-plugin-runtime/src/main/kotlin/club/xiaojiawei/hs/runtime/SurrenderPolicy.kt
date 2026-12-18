package club.xiaojiawei.hs.runtime

import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.api.StateVersion
import club.xiaojiawei.hs.sdk.RequestKindEnum
import club.xiaojiawei.hs.sdk.RunModeEnum
import java.time.Duration

/**
 * 传统对战的自动投降条件。
 * @author 肖嘉威
 * @date 2026/12/18 16:09
 */
data class SurrenderSettings(
    val turnLimit: Int = -1,
    val lethal: Boolean = false,
    val timeoutSeconds: Int = -1,
    val winRateLimit: Int = 100,
    val winStreakLimit: Int = -1,
) {
    init {
        require(turnLimit in LIMIT_RANGE && timeoutSeconds in LIMIT_RANGE && winStreakLimit in LIMIT_RANGE)
        require(winRateLimit in RATE_RANGE)
    }

    companion object {
        val LIMIT_RANGE = -1..99999
        val RATE_RANGE = -1..100
    }
}

/**
 * 仅累计本次运行已结算的传统对局。
 */
data class SurrenderStatistics(val games: Long = 0, val wins: Long = 0, val streak: Int = 0) {
    fun completed(won: Boolean) = SurrenderStatistics(games + 1, wins + if (won) 1 else 0, if (won) streak + 1 else 0)
}

internal enum class SurrenderReasonEnum(val title: String) {
    TURN("超回合投降"),
    LETHAL("被斩杀投降"),
    TIMEOUT("对局超时投降"),
    WIN_RATE("最大胜率"),
    WIN_STREAK("最大连胜")
}

internal data class SurrenderTrigger(val reason: SurrenderReasonEnum, val actual: Number, val limit: Int)

/**
 * 跟踪当前对局，按宿主实时设置判断投降。暂停和策略重建不重置同局的计时与提交记录。
 */
class SurrenderPolicy(
    private val settings: () -> SurrenderSettings,
    private val statistics: () -> SurrenderStatistics,
    private val mode: () -> RunModeEnum?,
    private val nanoTime: () -> Long = System::nanoTime,
) {
    private var game: StateVersion? = null
    private var started = 0L
    private var submitted = false

    internal fun supports(state: GameSnapshot) =
        mode() != RunModeEnum.BACON && !state.gameType.startsWith("GT_BATTLEGROUNDS")

    @Synchronized
    internal fun observe(version: StateVersion): Boolean {
        if (game?.sessionId != version.sessionId || game?.epoch != version.epoch) {
            game = version
            started = nanoTime()
            submitted = false
        }
        return submitted
    }

    @Synchronized
    internal fun claim(version: StateVersion): Boolean {
        if (game?.sessionId != version.sessionId || game?.epoch != version.epoch || submitted) return false
        submitted = true
        return true
    }

    @Synchronized
    internal fun evaluate(state: GameSnapshot, playerId: Int, request: RequestKindEnum?): SurrenderTrigger? {
        if (!supports(state) || observe(state.version)) return null
        val limits = settings()
        if (limits.timeoutSeconds > 0) {
            val elapsed = Duration.ofNanos(nanoTime() - started)
            if (elapsed > Duration.ofSeconds(limits.timeoutSeconds.toLong())) {
                return SurrenderTrigger(SurrenderReasonEnum.TIMEOUT, elapsed.toMillis() / 1000.0, limits.timeoutSeconds)
            }
        }
        if (request == RequestKindEnum.MULLIGAN) {
            val stats = statistics()
            if (limits.winRateLimit >= 0 && stats.games > 0 && stats.wins * 100 > stats.games * limits.winRateLimit) {
                return SurrenderTrigger(
                    SurrenderReasonEnum.WIN_RATE,
                    stats.wins * 100.0 / stats.games,
                    limits.winRateLimit
                )
            }
            if (limits.winStreakLimit >= 0 && stats.streak > limits.winStreakLimit) {
                return SurrenderTrigger(SurrenderReasonEnum.WIN_STREAK, stats.streak, limits.winStreakLimit)
            }
        }
        if (state.step != "MAIN_ACTION") return null
        val me = state.player(playerId)
        if (state.currentPlayerId == playerId && limits.turnLimit >= 0 && me.turn >= limits.turnLimit) {
            return SurrenderTrigger(SurrenderReasonEnum.TURN, me.turn, limits.turnLimit)
        }
        if (limits.lethal && state.currentPlayerId != null && state.currentPlayerId != playerId) {
            return LethalEvaluator.evaluate(me)
        }
        return null
    }
}
