package club.xiaojiawei.hs.api

/**
 * 选择标识仅在同一对局纪元内按玩家区分，并非全局唯一。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class ChoiceKey(
    playerId: PlayerId,
    choiceId: ChoiceId
) {
    /**
     * 选择请求所属玩家的协议编号。
     */
    val playerId: PlayerId = playerId
    /**
     * 玩家范围内的选择请求编号。
     */
    val choiceId: ChoiceId = choiceId

    init {
        ApiChecks.positive(playerId, "playerId")
        ApiChecks.nonNegative(choiceId, "choiceId")
    }

    override fun equals(other: Any?): Boolean = other is ChoiceKey &&
            java.util.Objects.equals(playerId, other.playerId) &&
            java.util.Objects.equals(choiceId, other.choiceId)

    override fun hashCode(): Int {
        var result = 0
        result = 31 * result + java.util.Objects.hashCode(playerId)
        result = 31 * result + java.util.Objects.hashCode(choiceId)
        return result
    }

    override fun toString(): String = "ChoiceKey[playerId=$playerId, choiceId=$choiceId]"
}
