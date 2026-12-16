package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.api.CardRaceEnum
import club.xiaojiawei.hs.sdk.cards.*

/**
 * 凶饿的觅食者在战斗空位中召唤手牌鱼人
 * @author 肖嘉威
 * @date 2026/12/2 18:47
 */
internal object TavernForager {
    const val summonedFromHand = "BACON_SUMMONED_FROM_HAND_THIS_COMBAT"
    private const val tracker = "BG27_556pe"
    private const val remaining = "TAG_SCRIPT_DATA_NUM_1"

    fun waiting(effect: SimEntity) = effect.cardId == tracker && effect.zone == "SETASIDE" &&
            (effect.number(remaining) ?: 0) > 0

    fun start(machine: ResolutionMachine, ctx: AbilityContext, count: Int) {
        val work = machine.work
        if (work.recruit != null || !work.isTavernPlayer(ctx.controllerId) || work.step != "MAIN_ACTION") return
        val ref = work.newReference()
        work.hasWaitingForager = true
        work.replace(
            SimEntity(
                ref, tracker, mapOf(
                    "ZONE" to "SETASIDE", "CARDTYPE" to "ENCHANTMENT",
                    "CONTROLLER" to ctx.controllerId.toString(), remaining to count.toString()
                )
            )
        )
    }

    fun summonWhenSpace(machine: ResolutionMachine) {
        val work = machine.work
        if (!work.hasWaitingForager || work.recruit != null || work.step != "MAIN_ACTION") return
        for (effect in work.entities.values.filter(::waiting)) {
            val player = requireNotNull(effect.controllerId)
            val state = work.freeze()
            val room = 7 - state.boardSize(player)
            if (room <= 0) continue
            val ctx = AbilityContext(state, effect.ref, player)
            val query = machine.query(ctx)
            val eligible = work.zone(player, "HAND").filter { card ->
                if (card.number(summonedFromHand) == 1) return@filter false
                when (query.text(card.ref, "CARDTYPE")) {
                    "MINION" -> query.matches(RuleCondition.HasRace(EntitySelector.Ref(card.ref), CardRaceEnum.MURLOC))
                    "INVALID", "UNKNOWN", "BLANK" -> throw RequiredInformation(
                        ResolutionQuery.attributeKey(card.ref, "CARDTYPE"), "需要确认觅食者候选手牌的类型"
                    )

                    else -> false
                }
            }.toMutableList()
            val count = minOf(machine.number(effect.ref, remaining), eligible.size)
            val number = minOf(room, count)
            val waiting = if (number == count) 0 else {
                val actual = machine.currentEffectInformation(
                    "tavern:forager-pending:${effect.ref}",
                    "金色觅食者只有一个空位，需要确认玩家附加效果仍待召唤的鱼人数（0或1）"
                ).toIntOrNull()
                actual?.takeIf { it in 0..count - number }
                    ?: throw UnsupportedMechanic("等待召唤的鱼人数量超出剩余数量")
            }
            work.set(effect.ref, remaining, waiting)
            repeat(number) {
                val attacks = eligible.associateWith { query.number(it.ref, "ATK") }
                val highest = attacks.values.max()
                val tied = eligible.filter { attacks.getValue(it) == highest }
                val source = if (tied.size == 1) tied.single()
                else tied[machine.randomOutcome(List(tied.size) { 1.0 }, "攻击力相同的手牌鱼人")]
                eligible.remove(source)
                val executor = EffectExecutor(machine)
                val copy = executor.copyCurrentCard(source, player)
                work.set(source.ref, summonedFromHand, 1)
                work.replace(copy)
                executor.place(copy, player, null, true)
            }
        }
        work.hasWaitingForager = work.entities.values.any(::waiting)
    }
}
