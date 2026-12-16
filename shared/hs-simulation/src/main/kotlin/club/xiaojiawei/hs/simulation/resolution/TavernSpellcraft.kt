package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.sdk.cards.*

/**
 * 招募阶段塑造法术的待发手牌和到期处理
 * @author 肖嘉威
 * @date 2026/11/22 00:20
 */
internal object TavernSpellcraft {
    fun spell(definition: CardRuleDefinition?): Effect.GainSpellcraft? =
        definition?.abilities?.filter { it.kind == AbilityKindEnum.PLAY }?.flatMap { it.program.effects }
            ?.filterIsInstance<Effect.GainSpellcraft>()?.singleOrNull()

    fun playEffects(card: CardRuleDefinition?, rules: RuleSet): List<Effect> {
        val associated = spell(card)?.let { rules.find(it.cardId) } ?: card
        return associated?.abilities?.firstOrNull { it.kind == AbilityKindEnum.PLAY }?.program?.effects.orEmpty()
    }

    fun gain(machine: ResolutionMachine, source: SimEntityRef, effect: Effect.GainSpellcraft) {
        val cardId = effect.cardId
        val recruit = machine.work.recruit ?: throw UnsupportedMechanic("塑造法术需要酒馆招募阶段")
        if (machine.controller(source) != recruit.playerId) throw UnsupportedMechanic("塑造法术来源必须属于招募方")
        if (machine.rules[cardId]?.baseTags?.get("SPELL_SCHOOL") !in spellSchools)
            throw UnsupportedMechanic("塑造法术缺少关联的法术牌：$cardId")
        val pending = pending(machine, recruit) + PendingSpellcraft(source, cardId, if (effect.copyTier) tier(machine, source) else null)
        machine.work.recruit = recruit.copy(pendingSpellcraft = pending)
    }

    private const val tierTag = "TAG_SCRIPT_DATA_NUM_1"

    fun tier(machine: ResolutionMachine, source: SimEntityRef): Int {
        val tier = machine.number(source, tierTag)
        if (tier < 1) throw UnsupportedMechanic("塑造法术的奖励等级须为正数")
        return tier
    }

    fun upgradeTier(machine: ResolutionMachine, source: SimEntityRef) {
        val recruit = machine.work.recruit ?: throw UnsupportedMechanic("提升塑造法术等级需要酒馆招募阶段")
        if (machine.controller(source) != recruit.playerId) throw UnsupportedMechanic("只能提升己方来源的塑造法术等级")
        val player = machine.work.freeze().player(recruit.playerId) ?: throw RequiredInformation("player:${recruit.playerId}", "缺少招募玩家")
        val current = tier(machine, source)
        val maximum = machine.number(player.ref, "BACON_MAX_PLAYER_TECH_LEVEL")
        if (current > maximum) throw UnsupportedMechanic("塑造法术等级超出本局最高酒馆等级")
        if (current < maximum) {
            machine.work.set(source, tierTag, current + 1)
            if ("2" in machine.work.entity(source).tags) machine.work.set(source, "2", current + 1)
        }
    }

    fun deliver(machine: ResolutionMachine) {
        val recruit = machine.work.recruit ?: return
        if (recruit.pendingSpellcraft?.isEmpty() == true) return
        val player = machine.work.freeze().player(recruit.playerId)
            ?: throw RequiredInformation("player:${recruit.playerId}", "发放塑造法术需要招募玩家实体")
        val room = machine.number(player.ref, "MAXHANDSIZE") - machine.work.zone(recruit.playerId, "HAND").size
        if (room <= 0) return
        val pending = pending(machine, recruit)
        val executor = EffectExecutor(machine)
        var delivered = 0
        for (grant in pending.take(room)) {
            if (!executor.addSpellcraftToHand(grant, recruit.playerId)) break
            delivered++
        }
        machine.work.recruit = recruit.copy(pendingSpellcraft = pending.drop(delivered))
    }

    private fun pending(machine: ResolutionMachine, recruit: RecruitState): List<PendingSpellcraft> {
        recruit.pendingSpellcraft?.let { return it }
        val value = machine.informationValue(
            "tavern:pending-spellcraft:${recruit.playerId}",
            "按发放顺序提供导入时待发塑造法术的来源实体编号，以逗号分隔。没有待发法术时提供空字符串"
        )
        if (value.isBlank()) return emptyList()
        return value.split(',').map { token ->
            val source = token.trim().toIntOrNull()?.takeIf { it in 1..recruit.lastObservedId }?.let(recruit::reference)
                ?: throw UnsupportedMechanic("待发塑造法术需要有效的来源实体编号")
            val entity = machine.work.entities[source]
            val spell = spell(machine.rules.find(entity?.cardId))
            if (entity?.controllerId != recruit.playerId || spell == null)
                throw UnsupportedMechanic("待发塑造法术缺少对应的招募方随从：$token")
            PendingSpellcraft(source, spell.cardId, if (spell.copyTier) tier(machine, source) else null)
        }
    }

    fun expire(machine: ResolutionMachine) {
        val recruit = requireNotNull(machine.work.recruit)
        val hand = machine.work.zone(recruit.playerId, "HAND")
        val expired = hand.filter { card ->
            val definition = machine.rules.find(card.cardId)
            val type = card.tags["CARDTYPE"] ?: definition?.baseTags?.get("CARDTYPE")
            val school = card.tags["SPELL_SCHOOL"] ?: definition?.baseTags?.get("SPELL_SCHOOL")
            when {
                type != null && type !in setOf("INVALID", "SPELL") -> false
                school != null -> school in spellSchools
                definition != null -> false
                card.cardId == null -> throw RequiredInformation(
                    "card:${card.ref}",
                    "招募结束时需要辨认手牌是否为塑造法术"
                )

                else -> throw RequiredInformation(
                    ResolutionQuery.attributeKey(card.ref, "SPELL_SCHOOL"),
                    "招募结束时需要手牌的法术派系"
                )
            }
        }
        for (card in expired) {
            machine.work.set(card.ref, "ZONE", "GRAVEYARD")
            machine.work.set(card.ref, "ZONE_POSITION", 0)
        }
        if (expired.isNotEmpty()) machine.work.compact(recruit.playerId, "HAND")
        machine.work.recruit = recruit.copy(pendingSpellcraft = emptyList())
    }

    private val spellSchools = setOf("10", "SPELLCRAFT")
}
