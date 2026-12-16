package club.xiaojiawei.hs.sdk

import club.xiaojiawei.hs.api.CardId
import club.xiaojiawei.hs.api.DbfId

/**
 * 不可变静态卡库记录；可空字段保持未知。
 * 不得用卡库数值补齐缺失的实时 EntitySnapshot 观测。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class CardDefinition(
    cardId: CardId?,
    dbfId: DbfId?,
    name: String?,
    attack: Int?,
    health: Int?,
    cost: Int?,
    text: String?,
    type: String?,
    cardSet: String?
) {
    /**
     * 静态卡库中的卡牌编号，不是对局实体 ID。
     */
    val cardId: CardId = SdkChecks.nonBlank(cardId, "cardId")
    /**
     * 静态卡库中的数据库编号；未知时为 null。
     */
    val dbfId: DbfId? = dbfId
    /**
     * 卡牌名称；未知时为 null。
     */
    val name: String? = name
    /**
     * 静态基础攻击力；未知时为 null。
     */
    val attack: Int? = attack
    /**
     * 静态基础生命值；未知时为 null。
     */
    val health: Int? = health
    /**
     * 静态基础费用；未知时为 null。
     */
    val cost: Int? = cost
    /**
     * 卡牌描述文本；未知时为 null。
     */
    val text: String? = text
    /**
     * 卡牌类型名称；未知时为 null。
     */
    val type: String? = type
    /**
     * 所属系列；未知时为 null。
     */
    val cardSet: String? = cardSet


    /**
     * 静态卡库中的卡牌编号，不是对局实体 ID。
     */
    fun cardId(): CardId = cardId

    /**
     * 静态卡库中的数据库编号；未知时返回 null。
     */
    fun dbfId(): DbfId? = dbfId

    /**
     * 卡库中的卡牌名称；未知时返回 null。
     */
    fun name(): String? = name

    /**
     * 静态基础攻击力；未知时返回 null，不代表对局中的当前攻击力。
     */
    fun attack(): Int? = attack

    /**
     * 静态基础生命值；未知时返回 null，不代表对局中的剩余生命。
     */
    fun health(): Int? = health

    /**
     * 静态基础费用；未知时返回 null，不能替代当前手牌费用。
     */
    fun cost(): Int? = cost

    /**
     * 卡库记录的卡牌描述文本；未知时返回 null。
     */
    fun text(): String? = text

    /**
     * 卡库记录的卡牌类型名称；未知时返回 null。
     */
    fun type(): String? = type

    /**
     * 卡库记录的所属系列；未知时返回 null。
     */
    fun cardSet(): String? = cardSet

    override fun equals(other: Any?): Boolean = other is CardDefinition &&
            java.util.Objects.equals(cardId, other.cardId) &&
            java.util.Objects.equals(dbfId, other.dbfId) &&
            java.util.Objects.equals(name, other.name) &&
            java.util.Objects.equals(attack, other.attack) &&
            java.util.Objects.equals(health, other.health) &&
            java.util.Objects.equals(cost, other.cost) &&
            java.util.Objects.equals(text, other.text) &&
            java.util.Objects.equals(type, other.type) &&
            java.util.Objects.equals(cardSet, other.cardSet)

    override fun hashCode(): Int {
        var result = 0
        result = 31 * result + java.util.Objects.hashCode(cardId)
        result = 31 * result + java.util.Objects.hashCode(dbfId)
        result = 31 * result + java.util.Objects.hashCode(name)
        result = 31 * result + java.util.Objects.hashCode(attack)
        result = 31 * result + java.util.Objects.hashCode(health)
        result = 31 * result + java.util.Objects.hashCode(cost)
        result = 31 * result + java.util.Objects.hashCode(text)
        result = 31 * result + java.util.Objects.hashCode(type)
        result = 31 * result + java.util.Objects.hashCode(cardSet)
        return result
    }

    override fun toString(): String =
        "CardDefinition[cardId=$cardId, dbfId=$dbfId, name=$name, attack=$attack, health=$health, cost=$cost, text=$text, type=$type, cardSet=$cardSet]"
}
