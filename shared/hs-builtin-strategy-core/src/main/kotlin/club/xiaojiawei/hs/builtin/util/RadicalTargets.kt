package club.xiaojiawei.hs.builtin.util

import club.xiaojiawei.hs.api.*
import club.xiaojiawei.hs.sdk.CardDefinitions
import club.xiaojiawei.hs.builtin.util.RadicalSettings.EffectEnum
import club.xiaojiawei.hs.builtin.util.RadicalSettings.TargetEnum
import club.xiaojiawei.hs.sdk.SpellTypeEnum
import kotlin.random.Random

/**
 * 在客户端目标候选中应用卡牌行为与伤害偏好。
 * @author 肖嘉威
 * @date 2026/11/6 20:42
 */
object RadicalTargets {
    private val locationMinionBuff = Regex("""^使一个(?:友方)?随从获得(?:\+(?:\d+|@)|圣盾)""")
    private val locationHandBuff = Regex("""^选择你手牌中的一张随从牌，使其获得(?:\+(?:\d+|@)|圣盾)""")

    internal fun matches(
        rule: TargetEnum,
        target: EntitySnapshot?,
        player: Int,
        effect: EffectEnum,
        power: Boolean
    ): Boolean {
        if (target == null) return rule == TargetEnum.NO_POINT
        val mine = target.controllerId == player
        val hero = target.cardType == CardTypeEnum.HERO
        val minion = target.cardType == CardTypeEnum.MINION
        val side = power || mine == (effect == EffectEnum.BUFF)
        return when (rule) {
            TargetEnum.NO_POINT -> false
            TargetEnum.POINT_MY_HERO -> mine && hero
            TargetEnum.POINT_RIVAL_HERO -> !mine && hero
            TargetEnum.POINT_MY_MINION -> mine && minion
            TargetEnum.POINT_RIVAL_MINION -> !mine && minion
            TargetEnum.POINT_MY -> mine
            TargetEnum.POINT_RIVAL -> !mine
            TargetEnum.POINT_MINION -> minion && side
            TargetEnum.POINT_HERO -> hero && side
            TargetEnum.POINT_WHATEVER -> side
        }
    }

    internal fun select(
        entries: List<TurnActions.Entry>, settings: RadicalSettings, cards: CardDefinitions, random: Random,
        classifySpell: (String) -> SpellTypeEnum
    ): GameAction? {
        val source = entries.firstOrNull()?.source ?: return null
        val configured = settings.find(source.cardId)
        val power = entries.first().action is GameAction.UsePower
        val rules = if (power) configured?.power.orEmpty() else configured?.play.orEmpty()
        val definition = source.cardId.takeIf(String::isNotBlank)?.let { cards.byCardId(it).firstOrNull() }
        val text = definition?.text.orEmpty().replace(Regex("<[^>]+>"), "").replace("\n", "")
        var effect = configured?.effect ?: EffectEnum.UNKNOWN
        if (!power && source.cardType == CardTypeEnum.SPELL && source.cardId.isNotBlank() && effect == EffectEnum.UNKNOWN &&
            entries.any { it.target != null } && (rules.isEmpty() || rules.any {
                it == TargetEnum.POINT_MINION || it == TargetEnum.POINT_HERO || it == TargetEnum.POINT_WHATEVER
            })
        ) {
            effect = when (classifySpell(source.cardId)) {
                SpellTypeEnum.BUFF -> EffectEnum.BUFF
                SpellTypeEnum.DAMAGE -> EffectEnum.DAMAGE
                SpellTypeEnum.BUFF_AND_DAMAGE, SpellTypeEnum.OTHER, SpellTypeEnum.UNKNOWN, SpellTypeEnum.NOT_SPELL -> EffectEnum.UNKNOWN
            }
        }
        val locationBuffZone = if (power && source.cardType == CardTypeEnum.LOCATION && entries.any { it.target != null }) when {
            locationHandBuff.containsMatchIn(text) -> ZoneEnum.HAND
            locationMinionBuff.containsMatchIn(text) -> ZoneEnum.PLAY
            else -> null
        } else null
        val inferred = if (rules.isEmpty() && !power && entries.all { it.target != null }) infer(text) else null
        val allowed = if (rules.isNotEmpty()) entries.filter { entry ->
            rules.any { matches(it, entry.target, source.controllerId, effect, power) }
        } else if (locationBuffZone != null) entries.filter { entry ->
            entry.target?.let { it.controllerId == source.controllerId && it.cardType == CardTypeEnum.MINION && it.zone == locationBuffZone } == true
        } else if (!power && effect != EffectEnum.UNKNOWN) entries.filter { entry ->
            entry.target?.let { (it.controllerId == source.controllerId) == (effect == EffectEnum.BUFF) } != false
        } else if (inferred != null) entries.filter { matches(inferred, it.target, source.controllerId, effect, false) }
        else entries
        if (allowed.isEmpty()) return null
        val damage =
            if (!power) Regex("造成[$#]?(\\d+)点?伤害").find(text)?.groupValues?.get(1)?.toIntOrNull() else null
        if (damage != null && allowed.any { it.target?.let { target -> target.controllerId != source.controllerId } == true }) {
            return allowed.filter {
                it.target?.let { target ->
                    target.controllerId != source.controllerId && target.health + target.armor <= damage &&
                            !target.isImmune && !target.isDivineShield
                } == true
            }.maxByOrNull { entry ->
                val target = entry.target!!
                if (target.cardType == CardTypeEnum.HERO) Int.MAX_VALUE else target.health.coerceAtLeast(0) + target.armor + target.attack
            }?.action
        }
        return allowed.random(random).action
    }

    /**
     * 从卡牌描述推断适合用于预填设置的目标条件。
     */
    fun infer(text: String): TargetEnum? {
        val clause = text.replace(Regex("<[^>]+>"), "").substringAfter("战吼：").substringAfter("连击：")
        if (listOf(
                "随机",
                "亡语",
                "召唤",
                "变形",
                "发现",
                "每当",
                "回合结束",
                "回合开始",
                "所有"
            ).any(clause::contains)
        ) return null
        val friendly = when {
            "友方" in clause || "你的英雄" in clause || "我方" in clause -> true
            "敌方" in clause || "敌人" in clause -> false
            "恢复" in clause || "获得" in clause -> true
            "造成" in clause || "冻结" in clause -> false
            else -> return null
        }
        return when {
            "英雄" in clause -> if (friendly) TargetEnum.POINT_MY_HERO else TargetEnum.POINT_RIVAL_HERO
            "随从" in clause -> if (friendly) TargetEnum.POINT_MY_MINION else TargetEnum.POINT_RIVAL_MINION
            else -> if (friendly) TargetEnum.POINT_MY else TargetEnum.POINT_RIVAL
        }
    }
}
