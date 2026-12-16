package club.xiaojiawei.hs.builtin.util

import club.xiaojiawei.hs.api.EntitySnapshot
import java.util.Locale

/**
 * 激进策略的卡牌组、权重和目标偏好。
 * @author 肖嘉威
 * @date 2026/11/6 20:39
 */
data class RadicalSettings(val changeWeightEnabled: Boolean = false, val groups: List<CardGroup> = emptyList()) {
    data class CardGroup(val name: String, val enabled: Boolean = true, val cards: List<CardWeight> = emptyList())
    data class CardWeight(
        val cardId: String,
        val name: String = "",
        val weight: Double = 1.0,
        val powerWeight: Double = 1.0,
        val changeWeight: Double = 0.0,
        val effect: EffectEnum = EffectEnum.UNKNOWN,
        val play: List<TargetEnum> = emptyList(),
        val power: List<TargetEnum> = emptyList(),
    )
    enum class EffectEnum(private val text: String) {
        UNKNOWN("未知"), BUFF("增益"), DAMAGE("伤害");
        override fun toString() = text
    }
    enum class TargetEnum(private val text: String) {
        NO_POINT("无指向"), POINT_MY_HERO("我方英雄"), POINT_RIVAL_HERO("敌方英雄"),
        POINT_MY_MINION("我方随从"), POINT_RIVAL_MINION("敌方随从"), POINT_MY("我方角色"),
        POINT_RIVAL("敌方角色"), POINT_MINION("随从"), POINT_HERO("英雄"), POINT_WHATEVER("任意角色");
        override fun toString() = text
    }

    private val exact = linkedMapOf<String, CardWeight>()
    private val patterns = mutableListOf<Pair<Regex, CardWeight>>()

    init {
        val wildcards = mutableListOf<CardWeight>()
        for (group in groups.filter { it.enabled }) for (card in group.cards) {
            if ('%' in card.cardId) wildcards += card
            else exact[card.cardId.lowercase(Locale.ROOT)] = card
        }
        for (card in wildcards.sortedByDescending { it.cardId.indexOf('%') }) {
            patterns += Regex(card.cardId.split('%').joinToString(".*") { Regex.escape(it) }, RegexOption.IGNORE_CASE) to card
        }
    }

    fun find(cardId: String): CardWeight? {
        if (cardId.isEmpty()) return null
        return exact[cardId.lowercase(Locale.ROOT)] ?: patterns.firstOrNull { it.first.matches(cardId) }?.second
    }

    fun weight(card: EntitySnapshot): Double = find(card.cardId)?.weight ?: 1.0
    fun powerWeight(card: EntitySnapshot): Double = find(card.cardId)?.powerWeight ?: 1.0
    fun replace(card: EntitySnapshot): Boolean = !card.isCoin &&
        if (changeWeightEnabled) (find(card.cardId)?.changeWeight ?: if (card.cost > 2) -1.0 else 0.0) < 0
        else card.cost > 2

    fun values(): Map<String, String> = buildMap {
        put("radical.changeWeightEnabled", changeWeightEnabled.toString())
        put("radical.groups", groups.size.toString())
        groups.forEachIndexed { g, group ->
            val prefix = "radical.group.$g."
            put(prefix + "name", group.name)
            put(prefix + "enabled", group.enabled.toString())
            put(prefix + "cards", group.cards.size.toString())
            group.cards.forEachIndexed { c, card ->
                val key = prefix + "card.$c."
                put(key + "id", card.cardId); put(key + "name", card.name)
                put(key + "weight", card.weight.toString()); put(key + "powerWeight", card.powerWeight.toString())
                put(key + "changeWeight", card.changeWeight.toString()); put(key + "effect", card.effect.name)
                put(key + "play", card.play.joinToString(",") { it.name })
                put(key + "power", card.power.joinToString(",") { it.name })
            }
        }
    }

    companion object {
        fun parse(values: Map<String, String>): Result<RadicalSettings> = runCatching {
            fun boolean(key: String, default: Boolean): Boolean = values[key]?.toBooleanStrictOrNull()
                ?: if (key !in values) default else throw IllegalArgumentException("$key 必须为 true 或 false")
            fun count(key: String): Int {
                val value = values[key] ?: return 0
                return value.toIntOrNull()?.takeIf { it >= 0 }
                    ?: throw IllegalArgumentException("$key 必须为非负整数")
            }
            fun number(key: String, default: Double): Double {
                val value = values[key] ?: return default
                return value.toDoubleOrNull()?.takeIf { it.isFinite() }
                    ?: throw IllegalArgumentException("$key 必须为有限数值")
            }
            fun targets(key: String): List<TargetEnum> = values[key].orEmpty().takeIf { it.isNotBlank() }
                ?.split(',')?.map { TargetEnum.valueOf(it) } ?: emptyList()
            val groups = List(count("radical.groups")) { g ->
                val prefix = "radical.group.$g."
                val name = values[prefix + "name"]?.takeIf { it.isNotBlank() }
                    ?: throw IllegalArgumentException("卡牌组名称不能为空")
                CardGroup(name, boolean(prefix + "enabled", true), List(count(prefix + "cards")) { c ->
                    val key = prefix + "card.$c."
                    val id = values[key + "id"].orEmpty()
                    if (!Regex("[A-Za-z0-9_%]+").matches(id)) throw IllegalArgumentException("卡牌 ID 只能包含字母、数字、下划线和 %")
                    CardWeight(id, values[key + "name"].orEmpty(), number(key + "weight", 1.0),
                        number(key + "powerWeight", 1.0), number(key + "changeWeight", 0.0),
                        values[key + "effect"]?.let(EffectEnum::valueOf) ?: EffectEnum.UNKNOWN, targets(key + "play"), targets(key + "power"))
                })
            }
            if (groups.map { it.name }.distinct().size != groups.size) throw IllegalArgumentException("卡牌组名称不能重复")
            RadicalSettings(boolean("radical.changeWeightEnabled", false), groups)
        }
    }
}
