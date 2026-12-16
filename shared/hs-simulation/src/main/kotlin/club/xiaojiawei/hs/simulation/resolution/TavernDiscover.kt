package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.sdk.cards.AbilityContext
import club.xiaojiawei.hs.sdk.cards.CardRuleDefinition
import club.xiaojiawei.hs.sdk.cards.Effect

/**
 * 酒馆指定等级的卡牌发现
 * @author 肖嘉威
 * @date 2026/11/21 15:06
 */
internal object TavernDiscover {
    fun choose(machine: ResolutionMachine, context: AbilityContext, effect: Effect.DiscoverTavernMinion, tier: Int,
               spell: Boolean = false, golden: Boolean = false, matches: (CardRuleDefinition) -> Boolean = { true }): TavernPoolReward? {
        val recruit = machine.work.recruit
        if (recruit == null || recruit.playerId != context.controllerId || tier < 1)
            throw UnsupportedMechanic("酒馆随从发现需要有效的等级和招募玩家")
        val sourceId = machine.work.entity(context.source).cardId
        fun eligible(id: String, printedTier: Int): Boolean {
            if (printedTier < 1 || printedTier > tier || !effect.upToTier && printedTier != tier) return false
            val definition = machine.rules[id] ?: throw UnsupportedMechanic("发现候选缺少定义：$id")
            if (sourceId != null && (id == sourceId || definition.tavernGoldenCardId == sourceId)) return false
            if (effect.race?.let { !ResolutionQuery.includesRace(definition.baseRaces.orEmpty(), it) } == true) return false
            val tags = definition.baseTags
            return matches(definition) && tags["CARDTYPE"] == (if (spell) "BATTLEGROUND_SPELL" else "MINION") && (effect.requiredKeyword == null ||
                    (tags[effect.requiredKeyword]?.toIntOrNull() ?: 0) > 0)
        }

        val scope = if (effect.upToTier) "等级 $tier 及以下" else "等级 $tier"
        val description = "$scope 的${if (golden) "金色" else ""}${effect.requiredKeyword.orEmpty()}${effect.race?.name.orEmpty()}${if (spell) "酒馆法术" else "随从"}"
        val pool = recruit.pool
        val offered = if (pool == null) {
            val request = if (context.automaticBattlecry) "提供本次战吼自动发现的实际卡号（$description）；没有候选时留空"
                else "提供本次发现实际展示的卡号（$description），按展示顺序用逗号分隔；没有候选时提供空字符串"
            val value = machine.currentEffectInformation("tavern:discover:${context.source}:$tier", request)
            val ids = if (value.isBlank()) emptyList() else value.split(',').map(String::trim)
            if (context.automaticBattlecry && ids.size > 1) throw UnsupportedMechanic("自动发现需要唯一的实际结果")
            if (ids.size > 3 || ids.distinct().size != ids.size) throw UnsupportedMechanic("发现候选必须是至多三张不同的牌")
            ids.map { id ->
                val printed = machine.rules[id]?.baseTags?.get("TECH_LEVEL")?.toIntOrNull()
                    ?: if (!effect.upToTier) tier else throw UnsupportedMechanic("发现候选缺少酒馆等级：$id")
                if (!eligible(id, printed) || golden && machine.rules[id]?.baseTags?.get("PREMIUM") != "1")
                    throw UnsupportedMechanic("发现候选不符合卡牌的筛选条件：$id")
                TavernPoolReward(id, printed)
            }
        } else {
            val candidates = pool.cards.keys.sorted().mapNotNull { id ->
                val printed = pool.cards.getValue(id).tier
                if (pool.available.getValue(id) > 0 && eligible(id, printed)) TavernPoolReward(id, printed) else null
            }.toMutableList()
            if (candidates.size <= 3) candidates else List(3) {
                val weights = candidates.map {
                    pool.available.getValue(it.cardId).toDouble() * pool.cards.getValue(it.cardId).weight
                }
                val index = machine.randomOutcome(weights, "发现$description：${candidates.joinToString { it.cardId }}")
                candidates.removeAt(index)
            }
        }
        if (offered.isEmpty()) return null
        val display = offered.associateBy { card ->
            if (!golden || pool == null) card.cardId else machine.rules[card.cardId]?.tavernGoldenCardId
                ?: throw UnsupportedMechanic("发现候选缺少金色形态：${card.cardId}")
        }
        val selected = machine.chooseDiscovery("发现$description", display.keys.toList(), context)
        return display.getValue(selected)
    }
}
