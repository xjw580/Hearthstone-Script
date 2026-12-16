package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.api.CardRaceEnum
import club.xiaojiawei.hs.sdk.cards.*

/**
 * 时空扭曲随从的发现候选与奖励实体
 * @author 肖嘉威
 * @date 2026/12/2 18:00
 */
internal object TavernTimewarpedDiscover {
    data class Reward(
        val id: String, val poolTier: Int? = null, val observed: SimEntity? = null,
        val gift: EnchantmentDefinition? = null, val poolCardId: String = id
    )

    fun choose(machine: ResolutionMachine, context: AbilityContext, effect: TavernMinionDiscoveryEnum): Reward? {
        val recruit = machine.work.recruit
        if (recruit == null || recruit.playerId != context.controllerId) throw UnsupportedMechanic("随从发现需要己方招募阶段")
        val query = machine.query(context)
        if (effect == TavernMinionDiscoveryEnum.SAME_TYPE) {
            val selected = context.selections["target"].orEmpty().singleOrNull() ?: return null
            val races = query.tavernMinionRaces(selected)
            if (races.isEmpty()) return null
            val tier = query.value(IntValue.CurrentTavernTier)
            val reward = TavernDiscover.choose(
                machine,
                context,
                Effect.DiscoverTavernMinion(null, upToTier = true),
                tier
            ) { rule ->
                val candidate =
                    rule.baseRaces ?: throw RequiredInformation("races:${rule.cardId}", "发现候选需要完整随从类型")
                sameType(races, candidate)
            } ?: return null
            return Reward(reward.cardId, reward.tier)
        }
        if (effect == TavernMinionDiscoveryEnum.MINOR_TIMEWARP_TWO_CHRONUM || effect == TavernMinionDiscoveryEnum.MAJOR_TIMEWARP_TWO_CHRONUM) {
            val major = effect == TavernMinionDiscoveryEnum.MAJOR_TIMEWARP_TWO_CHRONUM
            val expected = if (major) "大型时空扭曲的两枚标记卡牌" else "小型时空扭曲的两枚标记随从"
            val offered = offers(machine, context, expected, "卡号")
            for (id in offered) {
                val tags = machine.rules[id]?.baseTags ?: throw UnsupportedMechanic("发现候选缺少定义：$id")
                if (tags[if (major) "4467" else "4466"] != "1" || tags["COST"] != "2" ||
                    tags["PREMIUM"] == "1" || tags["CARDTYPE"] != "MINION" && !(major && tags["CARDTYPE"] == "BATTLEGROUND_SPELL")
                )
                    throw UnsupportedMechanic("发现候选不属于${expected}：$id")
            }
            return if (offered.isEmpty()) null else Reward(machine.chooseDiscovery(expected, offered, context))
        }

        if (effect == TavernMinionDiscoveryEnum.DARK_GIFT_PLAIN_COPY) return chooseGiftForCopy(machine, context)
        val majority = effect == TavernMinionDiscoveryEnum.DARK_GIFT_MAJORITY_TYPE ||
                effect == TavernMinionDiscoveryEnum.DARK_GIFT_MAJORITY_ANY_TIER
        val tier = when (effect) {
            TavernMinionDiscoveryEnum.DARK_GIFT_TIER_SIX -> 6
            TavernMinionDiscoveryEnum.DARK_GIFT_MAJORITY_ANY_TIER -> 1
            else -> machine.number(context.source, if (majority) "TAG_SCRIPT_DATA_NUM_2" else "TAG_SCRIPT_DATA_NUM_1")
        }
        val mostCommon = if (majority) query.mostCommonTavernRaces() else emptySet()
        val description = "具有黑暗之赐的随从"
        val offered = offers(machine, context, description, "候选随从卡号/礼物卡号或已获赐的候选实体编号")
        if (offered.isEmpty()) return null
        val choice = machine.chooseDiscovery(description, offered, context)
        val rawId = choice.toIntOrNull()
        val observed = rawId?.let { machine.work.entities[SimEntityRef.Observed(it)] }
        val parts = choice.split('/')
        if (rawId == null && parts.size != 2 || rawId != null && (observed?.zone != "SETASIDE" || observed.cardId == null))
            throw UnsupportedMechanic("黑暗之赐候选需要卡号/礼物卡号，或快照中已观测到的候选实体编号")
        val card = observed?.cardId ?: parts.first()
        val rule = machine.rules[card] ?: throw UnsupportedMechanic("缺少黑暗之赐候选卡牌定义：$card")
        val gift = if (observed == null) parts.last() else {
            val linked = observed.number("DARK_GIFT_ENTITY")?.takeIf { it > 0 }
                ?.let { machine.work.entities[SimEntityRef.Observed(it)]?.cardId }
            linked ?: observed.enchantments.singleOrNull {
                machine.rules[it.definition.id]?.baseTags?.get("4855") == "1"
            }?.definition?.id ?: throw UnsupportedMechanic("候选实体缺少赐予的礼物身份：$rawId")
        }
        if (machine.rules[gift]?.baseTags?.get("4855") != "1")
            throw UnsupportedMechanic("所选候选的礼物不属于黑暗之赐：$gift")
        val level = observed?.let { machine.number(it.ref, "TECH_LEVEL") } ?: rule.baseTags["TECH_LEVEL"]?.toIntOrNull()
        ?: throw UnsupportedMechanic("候选随从缺少酒馆等级：$card")
        val races = observed?.let { query.tavernMinionRaces(it.ref) } ?: rule.baseRaces
        if (rule.baseTags["CARDTYPE"] != "MINION" || level < tier || !majority && level != tier ||
            mostCommon.isNotEmpty() && (races == null || !sameType(mostCommon, races))
        )
            throw UnsupportedMechanic("黑暗之赐候选不符合发现条件：$card")
        val pool = recruit.pool
        val poolCard = if (pool != null && rule.baseTags["PREMIUM"] == "1" && gift.endsWith("t14")) {
            pool.cards.keys.singleOrNull { machine.rules[it]?.tavernGoldenCardId == card }
                ?: throw UnsupportedMechanic("金色黑暗之赐候选缺少对应的卡池副本")
        } else card
        if (pool != null && pool.available.getOrDefault(poolCard, 0) == 0 &&
            (observed == null || poolCard !in pool.reservations[observed.ref].orEmpty())
        )
            throw UnsupportedMechanic("黑暗之赐候选没有可用的卡池副本：$poolCard")
        if (observed?.number("HAS_DARK_GIFT") == 1 && observed.enchantments.any { it.definition.id == gift })
            return Reward(card, level, observed, poolCardId = poolCard)
        val enchantment = giftEnchantment(machine, gift)
            ?: throw UnsupportedMechanic("此黑暗之赐需要带有有效附魔与能力的候选实体：$gift")
        return Reward(card, level, gift = enchantment, poolCardId = poolCard)
    }

    private fun sameType(first: Set<CardRaceEnum>, second: Set<CardRaceEnum>) =
        first.isNotEmpty() && second.isNotEmpty() &&
                (CardRaceEnum.ALL in first || CardRaceEnum.ALL in second || first.any(second::contains))

    private fun chooseGiftForCopy(machine: ResolutionMachine, context: AbilityContext): Reward? {
        val selected = context.selections["target"].orEmpty().singleOrNull() ?: return null
        val copyId = machine.work.entity(selected).cardId ?: throw RequiredInformation(
            "card:$selected",
            "原始复制需要所选随从的身份"
        )
        val gifts = offers(machine, context, "可供选择的黑暗之赐", "礼物卡号")
        if (gifts.isEmpty()) return Reward(copyId)
        if (gifts.any { machine.rules[it]?.baseTags?.get("4855") != "1" })
            throw UnsupportedMechanic("候选不属于黑暗之赐")
        val gift = machine.chooseOption("为原始复制选择黑暗之赐", gifts, context)
        giftEnchantment(machine, gift)?.let { return Reward(copyId, gift = it) }
        val id = machine.currentEffectInformation(
            "tavern:gift-copy:${context.source}:$gift",
            "需要复制获得所选黑暗之赐后的实体编号及该礼物授予的能力"
        ).toIntOrNull()?.takeIf { it > 0 }
            ?: throw UnsupportedMechanic("获赐复制需要正整数实体编号")
        val result = machine.work.entities[SimEntityRef.Observed(id)] ?: throw RequiredInformation(
            "dark-gift:$id",
            "缺少带黑暗之赐的复制"
        )
        val linked = result.number("DARK_GIFT_ENTITY")?.takeIf { it > 0 }
            ?.let { machine.work.entities[SimEntityRef.Observed(it)] }
        val copyRule = machine.rules[copyId]
        if (result.zone != "SETASIDE" || result.tags["CARDTYPE"] != "MINION" ||
            result.cardId != copyId && !(gift.endsWith("t14") && result.cardId == copyRule?.tavernGoldenCardId) ||
            linked?.cardId != gift || result.number("HAS_DARK_GIFT") != 1
        )
            throw UnsupportedMechanic("获赐复制的随从或礼物与所选项不符")
        if (result.enchantments.none { it.definition.id == gift })
            throw UnsupportedMechanic("获赐复制尚未恢复所选黑暗之赐的附魔与能力：$gift")
        return Reward(requireNotNull(result.cardId), observed = result)
    }

    private fun giftEnchantment(machine: ResolutionMachine, gift: String): EnchantmentDefinition? {
        val definition = machine.rules[gift] ?: return null
        if (definition.baseTags["IS_NIGHTMARE_BONUS"] != "1" || definition.unsupportedFeatures.isNotEmpty()) return null
        val grantable = ResolutionQuery.bonusKeywordTags + setOf(
            "ATK", "HEALTH", "STEALTH", "IMMUNE_WHILE_ATTACKING", "DEATHRATTLE", "TRIGGER_VISUAL", "AURA"
        )
        val modifiers =
            definition.baseTags.filterKeys(grantable::contains).mapValues { it.value.toInt() }.filterValues { it != 0 }
        return EnchantmentDefinition(gift, modifiers, definition.abilities)
    }

    private fun offers(
        machine: ResolutionMachine,
        context: AbilityContext,
        description: String,
        valueType: String
    ): List<String> {
        val answer = machine.currentEffectInformation(
            "tavern:discovery:${context.source}",
            "需要${description}的实际$valueType，按展示顺序用逗号分隔；没有候选时留空"
        )
        if (answer.isBlank()) return emptyList()
        val values = answer.split(',').map(String::trim)
        if (values.size > 3 || values.any(String::isEmpty) || values.distinct().size != values.size)
            throw UnsupportedMechanic("发现候选须为至多三项不同的选项")
        return values
    }
}
