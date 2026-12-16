package club.xiaojiawei.hs.api

/**
 * 标识一次观测。重建或回退会递增纪元；修订号仅在同一纪元内有序。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class StateVersion(
    sessionId: SessionId?,
    epoch: Long,
    revision: Long
) {
    /**
     * 游戏会话标识。
     */
    val sessionId: SessionId = java.util.Objects.requireNonNull(sessionId, "sessionId")!!
    /**
     * 状态重建或回退时递增的纪元。
     */
    val epoch: Long = epoch
    /**
     * 当前纪元内的观测修订号。
     */
    val revision: Long = revision

    init {
        require(!ApiChecks.isBlank(this.sessionId)) { "sessionId must not be blank" }
        ApiChecks.nonNegative(epoch, "epoch")
        ApiChecks.nonNegative(revision, "revision")
    }

    override fun equals(other: Any?): Boolean = other is StateVersion &&
            java.util.Objects.equals(sessionId, other.sessionId) &&
            java.util.Objects.equals(epoch, other.epoch) &&
            java.util.Objects.equals(revision, other.revision)

    override fun hashCode(): Int {
        var result = 0
        result = 31 * result + java.util.Objects.hashCode(sessionId)
        result = 31 * result + java.util.Objects.hashCode(epoch)
        result = 31 * result + java.util.Objects.hashCode(revision)
        return result
    }

    override fun toString(): String = "StateVersion[sessionId=$sessionId, epoch=$epoch, revision=$revision]"
}
