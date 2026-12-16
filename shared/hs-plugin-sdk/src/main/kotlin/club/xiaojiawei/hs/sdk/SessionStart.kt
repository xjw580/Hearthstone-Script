package club.xiaojiawei.hs.sdk

import club.xiaojiawei.hs.api.PlayerId
import club.xiaojiawei.hs.api.StateVersion

/**
 * 策略实例的首次决策观测，不是稳定的服务器对局标识。
 * 暂停、配置变化、身份变化和重建均可能让同一局创建多个实例。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class SessionStart(
    initialVersion: StateVersion?,
    playerId: PlayerId
) {
    /**
     * 实例首次决策使用的观测版本。
     */
    val initialVersion: StateVersion = java.util.Objects.requireNonNull(initialVersion, "initialVersion")!!
    /**
     * 该策略实例负责的协议玩家 ID。
     */
    val playerId: PlayerId = playerId

    init {
        require(playerId > 0) { "playerId must be positive" }
    }

    /**
     * 实例首次决策使用的观测版本，不是服务器对局 ID。
     */
    fun initialVersion(): StateVersion = initialVersion

    /**
     * 该策略实例负责的协议玩家 ID。
     */
    fun playerId(): PlayerId = playerId

    override fun equals(other: Any?): Boolean = other is SessionStart &&
            java.util.Objects.equals(initialVersion, other.initialVersion) &&
            java.util.Objects.equals(playerId, other.playerId)

    override fun hashCode(): Int {
        var result = 0
        result = 31 * result + java.util.Objects.hashCode(initialVersion)
        result = 31 * result + java.util.Objects.hashCode(playerId)
        return result
    }

    override fun toString(): String = "SessionStart[initialVersion=$initialVersion, playerId=$playerId]"
}
