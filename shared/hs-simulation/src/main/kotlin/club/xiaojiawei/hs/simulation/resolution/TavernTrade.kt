package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.api.CardRaceEnum
import club.xiaojiawei.hs.sdk.cards.*

/**
 * 酒馆招募商品减价、购买发现及锁牌进度
 * @author 肖嘉威
 * @date 2026/12/2 17:54
 */
internal object TavernTrade {
    private const val DISPLAY = "TAG_SCRIPT_DATA_NUM_1"
    private const val GOLDEN_PLAYS = "BACON_GOLDEN_MINIONS_PLAYED"
    private const val OBSERVED_GOLDEN_PLAYS = "BACON_OBSERVED_GOLDEN_PLAYS"
    val printedParameters = setOf(
        "BG37_031", "BG37_033", "BG37_231", "BG37_Giant_230", "BG37_Giant_231",
        "BG37_Giant_232", "BG33_811", "BG33_812", "BG33_813", "BG33_826", "BG25_032", "BG32_235"
    )
    private val bounties = listOf("BG33_811", "BG33_812", "BG33_813", "BG33_814", "BG33_815")

    fun isBounty(cardId: String) = cardId in bounties

    fun bounty(machine: ResolutionMachine, cost: Int? = null): TavernOffer {
        val id = bounties[machine.randomOutcome(List(bounties.size) { 1.0 }, "随机悬赏令")]
        val price = cost ?: machine.rules[id]?.baseTags?.get("COST")?.toInt()
        ?: throw UnsupportedMechanic("悬赏令缺少印刷购买费用：$id")
        return TavernOffer(id, price, emptyMap())
    }

    fun bountyTier(machine: ResolutionMachine, player: Int) = machine.work.zone(player, "PLAY").asSequence()
        .filter { it.tags["CARDTYPE"] == "MINION" && it.number("SILENCED") != 1 && it.number("DORMANT") != 1 }
        .mapNotNull { machine.rules.find(it.cardId)?.baseTags?.get("BACON_BOUNTY_REPLACE_TIER")?.toInt() }
        .maxOrNull() ?: 0

    fun goldenPlay(machine: ResolutionMachine, card: SimEntity) {
        if (card.tags["CARDTYPE"] != "MINION" || machine.work.recruit?.playerId != card.controllerId ||
            (card.number("PREMIUM") ?: machine.rules.find(card.cardId)?.baseTags?.get("PREMIUM")?.toIntOrNull()) != 1
        ) return
        val owner = requireNotNull(machine.work.freeze().player(requireNotNull(card.controllerId)))
        val tag = if (owner.number(GOLDEN_PLAYS) == null) OBSERVED_GOLDEN_PLAYS else GOLDEN_PLAYS
        machine.work.set(owner.ref, tag, Math.incrementExact(owner.number(tag) ?: 0))
    }

    fun buffOtherPirates(machine: ResolutionMachine, context: AbilityContext) {
        val work = machine.work
        val pirates = EntitySelector.Except(
            EntitySelector.Filtered(
                EntitySelector.Minions(SideEnum.FRIENDLY),
                RuleCondition.HasRace(EntitySelector.Self, CardRaceEnum.PIRATE)
            ), EntitySelector.Self
        )
        if (machine.query(context).select(pirates).isEmpty()) return
        val card = work.entity(context.source)
        val owner = requireNotNull(work.freeze().player(context.controllerId))
        val total = owner.number(GOLDEN_PLAYS)
        val plays = total ?: owner.number(OBSERVED_GOLDEN_PLAYS) ?: 0
        val cached = card.number("BACON_HOOKTUSK_AT_PLAY_COUNT")
        val rule = requireNotNull(machine.rules.find(card.cardId))
        val slots = listOf(DISPLAY, "TAG_SCRIPT_DATA_NUM_2")
        val amounts = when {
            cached == plays || cached == null && card.ref is SimEntityRef.Observed && plays == 0 &&
                    slots.all { card.number(it) != null } -> slots.map { machine.number(card.ref, it) }

            total == 0 -> slots.map { rule.baseTags.getValue(it).toInt() }
            else -> {
                val actual = machine.currentEffectInformation(
                    "tavern:hooktusk:${card.ref}:$plays",
                    "提供钩牙在当前金色随从使用记录下显示的攻击力/生命值加成"
                )
                val values = actual.split('/').map { it.trim().toIntOrNull() }
                if (values.size != 2 || values.indices.any {
                        (values[it] ?: -1) < rule.baseTags.getValue(slots[it]).toInt()
                    })
                    throw UnsupportedMechanic("钩牙的两项加成须不低于印刷值")
                values.map(::requireNotNull)
            }
        }
        for ((index, tag) in slots.withIndex()) {
            work.set(card.ref, tag, amounts[index])
            val id = (index + 2).toString()
            if (id in card.tags) work.set(card.ref, id, amounts[index])
        }
        work.set(card.ref, "BACON_HOOKTUSK_AT_PLAY_COUNT", plays)
        machine.pushProgram(
            EffectProgram(
                listOf(
                    Effect.ModifyStats(
                        pirates,
                        IntValue.Constant(amounts[0]), IntValue.Constant(amounts[1])
                    )
                )
            ), context
        )
    }

    private fun setDisplay(work: ResolutionState, card: SimEntity, value: Int) {
        work.set(card.ref, DISPLAY, value)
        if ("2" in card.tags) work.set(card.ref, "2", value)
    }

    fun updateDiscoverTier(machine: ResolutionMachine, context: AbilityContext) {
        val power = machine.work.entity(context.source)
        val event = requireNotNull(context.event)
        val owner = machine.work.freeze().player(context.controllerId) ?: throw UnsupportedMechanic("缺少招募玩家")
        if (event.source != owner.ref) return
        val tier = when (event.kind) {
            EventKindEnum.TURN_STARTED -> machine.rules.find(power.cardId)?.baseTags?.get(DISPLAY)?.toInt()
                ?: throw UnsupportedMechanic("技能缺少起始发现等级")

            EventKindEnum.TAVERN_CARD_BOUGHT -> minOf(
                machine.number(owner.ref, "BACON_MAX_PLAYER_TECH_LEVEL"),
                machine.number(power.ref, DISPLAY) + 1
            )

            else -> throw UnsupportedMechanic("技能升级需要购买随从或回合开始事件")
        }
        setDisplay(machine.work, power, tier)
    }

    fun discount(machine: ResolutionMachine, context: AbilityContext, amount: Int, count: Int?) {
        require(amount >= 0)
        val work = machine.work
        val recruit = work.recruit?.takeIf { it.playerId == context.controllerId }
            ?: throw UnsupportedMechanic("商品减价需要己方招募阶段")
        val goods = TavernShop.goods(work.freeze(), recruit).toMutableList()
        val affected = if (count == null || count >= goods.size) goods else List(count) {
            goods.removeAt(machine.randomOutcome(List(goods.size) { 1.0 }, "酒馆减价商品"))
        }
        for (item in affected) {
            val button = recruit.buyButtons[recruit.actionId(item.ref)]?.let(recruit::reference)
                ?: throw RequiredInformation("tavern:price:${item.ref}", "需要商品对应的购买按钮")
            val aura = work.auraContributions.filter { it.target == button }.sumOf { it.modifiers["COST"] ?: 0 }
            val price = Math.subtractExact(machine.rawNumber(button, "COST"), aura)
            work.set(button, "COST", Math.addExact((price - amount).coerceAtLeast(0), aura))
        }
    }

    fun spendForTimewarp(machine: ResolutionMachine, player: SimEntity, cost: Int) {
        if (cost == 0) return
        val work = machine.work
        val recruit = work.recruit ?: return
        val power = work.zone(recruit.playerId, "PLAY").singleOrNull {
            machine.rules.find(it.cardId)?.baseTags?.get("BACON_FIRST_TURN_TIMEWARP") == "1"
        } ?: return
        val remaining = power.number(DISPLAY) ?: power.number("2")
        ?: throw RequiredInformation("tavern:timewarp:lock:${power.ref}", "需要永恒黎明剩余的铸币数")
        if (remaining <= 0) return
        val next = (remaining - cost).coerceAtLeast(0)
        setDisplay(work, power, next)
        if (next > 0) return
        val (known, other) = work.zone(recruit.playerId, "HAND")
            .filter { recruit.actionId(it.ref) in recruit.blockedHandCards }
            .partition { it.number("BACON_TIMEWARP_LOCKED") == 1 }
        val ids = other.filter { machine.rules.find(it.cardId)?.baseTags?.get("LITERALLY_UNPLAYABLE") != "1" }
            .map { recruit.actionId(it.ref) }
        val selected = if (ids.isEmpty()) emptyList() else {
            val value = machine.currentEffectInformation(
                "tavern:timewarp:unlock:${player.ref}",
                "提供此次永恒黎明解锁的手牌实体编号，以逗号分隔，无锁牌时留空。当前不可用手牌：${ids.joinToString()}"
            )
            if (value.isBlank()) emptyList() else value.split(',').map {
                it.trim().toIntOrNull() ?: throw UnsupportedMechanic("解锁手牌编号无效")
            }.also { choices ->
                if (choices.distinct().size != choices.size || choices.any { it !in ids })
                    throw UnsupportedMechanic("解锁手牌必须属于当前不可用的手牌")
            }.map(recruit::reference)
        }
        val unlocked = known.map { it.ref } + selected
        for (ref in unlocked) {
            work.set(ref, "BACON_TIMEWARP_LOCKED", 0)
            work.set(ref, "BACON_TIMEWARP_UNLOCKED", 1)
        }
        machine.checkUnlockedMinions(unlocked.filter { work.entity(it).tags["CARDTYPE"] == "MINION" })
    }
}
