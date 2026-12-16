package club.xiaojiawei.hs.sdk

import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.api.SyncStatusEnum

/**
 * 释放策略实例的原因。finalSnapshot 可为空，或属于更新的观测边界。
 * 仅 GAME_ENDED 表示已观测到终局；清理和连接丢失不证明游戏结果。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class SessionEnd(
    reason: ReasonEnum?,
    finalSnapshot: GameSnapshot?
) {
    /**
     * 策略实例结束的原因。
     */
    val reason: ReasonEnum = java.util.Objects.requireNonNull(reason, "reason")!!
    /**
     * 结束时可用的观测快照；可能缺失。
     */
    val finalSnapshot: GameSnapshot? = finalSnapshot


    /**
     * 策略实例结束的原因。
     */
    enum class ReasonEnum {
        HOST_CLOSED, PAUSED, CONFIGURATION_CHANGED, OBSERVATION_REPLACED, STATE_REBUILT,
        IDENTITY_CHANGED, STATE_UNAVAILABLE, GAME_ENDED, DECISION_FAILED, CALLBACK_FAILED
    }

    init {
        require(reason != ReasonEnum.GAME_ENDED || finalSnapshot?.syncStatus == SyncStatusEnum.ENDED) {
            "GAME_ENDED requires an observed ENDED snapshot"
        }
    }

    /**
     * 策略实例结束的原因；只有 GAME_ENDED 表示观测到对局结束。
     */
    fun reason(): ReasonEnum = reason

    /**
     * 结束时可用的观测快照；可能缺失，也可能属于更新后的观测边界。
     */
    fun finalSnapshot(): GameSnapshot? = finalSnapshot

    override fun equals(other: Any?): Boolean = other is SessionEnd &&
            java.util.Objects.equals(reason, other.reason) &&
            java.util.Objects.equals(finalSnapshot, other.finalSnapshot)

    override fun hashCode(): Int {
        var result = 0
        result = 31 * result + java.util.Objects.hashCode(reason)
        result = 31 * result + java.util.Objects.hashCode(finalSnapshot)
        return result
    }

    override fun toString(): String = "SessionEnd[reason=$reason, finalSnapshot=$finalSnapshot]"
}
