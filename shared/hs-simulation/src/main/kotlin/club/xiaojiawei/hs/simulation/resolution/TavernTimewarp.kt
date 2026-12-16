package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.api.BattlegroundsActions
import club.xiaojiawei.hs.api.ChoiceSnapshot
import club.xiaojiawei.hs.api.ChoiceMetadata
import club.xiaojiawei.hs.api.ChoiceStatusEnum
import club.xiaojiawei.hs.api.ChoiceView
import club.xiaojiawei.hs.api.ChoiceVisibilityEnum
import club.xiaojiawei.hs.api.GameAction
import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.sdk.cards.AbilityContext
import club.xiaojiawei.hs.sdk.cards.AbilityKindEnum
import club.xiaojiawei.hs.sdk.cards.SimEntityRef
import club.xiaojiawei.hs.sdk.cards.SimEntity
import club.xiaojiawei.hs.sdk.cards.RecruitState
import club.xiaojiawei.hs.sdk.cards.SimulationState

/**
 * 时空扭曲酒馆的商品选择与时光标记支付
 * @author 肖嘉威
 * @date 2026/12/2 17:32
 */
internal object TavernTimewarp {
    const val majorOfferPrefix = "tavern:timewarp:major:"

    fun openFirstTurn(machine: ResolutionMachine, recruit: RecruitState, owner: SimEntity): Boolean {
        val power = machine.work.zone(recruit.playerId, "PLAY").singleOrNull {
            machine.rules.find(it.cardId)?.baseTags?.get("BACON_FIRST_TURN_TIMEWARP") == "1"
        } ?: return false
        openMajor(machine, recruit, owner, power)
        return true
    }

    fun openMajor(machine: ResolutionMachine, recruit: RecruitState, owner: SimEntity, power: SimEntity) {
        val fields = machine.offerFields(machine.currentOfferKey(power.ref, majorOfferPrefix),
            "提供大型时空扭曲的时光标记数 chronum，以及除离开外按货架顺序用逗号分隔的商品卡号 cards。" +
                    "售价与印刷值不同时，以 costs 按同一顺序提供各商品的实际售价。")
        val chronum = fields["chronum"]?.toIntOrNull()?.takeIf { it >= 0 }
            ?: throw UnsupportedMechanic("时光标记数必须为非负整数")
        val cards = fields["cards"]?.split(',')?.map(String::trim)
            ?: throw UnsupportedMechanic("需要大型时空扭曲的商品卡号")
        if (cards.any { it.isEmpty() || it == BattlegroundsActions.LEAVE_TIMEWARP })
            throw UnsupportedMechanic("时空商品卡号须非空且不能包含离开选项")
        val prices = fields["costs"]?.split(',')?.map {
            it.trim().toIntOrNull()?.takeIf { cost -> cost >= 0 } ?: throw UnsupportedMechanic("时空商品售价须为非负整数")
        }
        if (prices != null && prices.size != cards.size) throw UnsupportedMechanic("每张时空商品须对应一个实际售价")
        val displays = (cards + BattlegroundsActions.LEAVE_TIMEWARP).mapIndexed { index, id ->
            val rule = machine.rules[id] ?: throw UnsupportedMechanic("时空候选缺少卡牌定义：$id")
            val price = if (id == BattlegroundsActions.LEAVE_TIMEWARP) 0 else {
                if (rule.baseTags["4467"] != "1" || rule.baseTags["PREMIUM"] == "1")
                    throw UnsupportedMechanic("候选不属于大型时空扭曲：$id")
                prices?.get(index) ?: rule.baseTags["COST"]?.toIntOrNull()?.takeIf { it >= 0 }
                    ?: throw UnsupportedMechanic("大型时空商品缺少售价：$id")
            }
            val ref = machine.work.newReference()
            val tags = rule.baseTags + mapOf("CONTROLLER" to recruit.shopkeeperId.toString(), "ZONE" to "SETASIDE",
                "ZONE_POSITION" to "0", "BACON_OVERRIDE_BG_COST" to price.toString())
            machine.work.replace(SimEntity(ref, id, tags, races = rule.baseRaces))
            recruit.actionId(ref)
        }
        machine.work.set(owner.ref, "BACON_ALT_TAVERN_COIN", chronum)
        machine.work.set(owner.ref, "BACON_ALT_TAVERN_COIN_USED", 0)
        if ("BACON_BLACK_MARKET_EXTRA_CHRONUM" in owner.tags) machine.work.set(owner.ref, "BACON_BLACK_MARKET_EXTRA_CHRONUM", 0)
        if ("4542" in owner.tags) machine.work.set(owner.ref, "4542", 0)
        val offer = ChoiceSnapshot(displays.last(), recruit.playerId, recruit.actionId(power.ref), displays,
            emptyList(), 1, 1, ChoiceStatusEnum.OFFERED, ChoiceMetadata("GENERAL", null, null, ChoiceVisibilityEnum.SHOWN))
        machine.work.recruit = recruit.copy(timewarpOffer = offer)
    }

    /**
     * 更新独立模拟的剩余商品，伊特努丝离开首轮商店时返回 true 以结束招募。
     */
    fun advanceOffer(machine: ResolutionMachine, offer: ChoiceSnapshot, selected: Int): Boolean {
        val recruit = requireNotNull(machine.work.recruit)
        val selectedRef = recruit.reference(selected)
        if (selectedRef !is SimEntityRef.Generated) return false
        val remaining = offer.offeredEntityIds - selected
        val next = if (remaining.isNotEmpty() && machine.work.entity(selectedRef).cardId != BattlegroundsActions.LEAVE_TIMEWARP) {
            ChoiceSnapshot(Math.incrementExact(offer.id), offer.playerId, offer.sourceEntityId, remaining, emptyList(),
                1, 1, ChoiceStatusEnum.OFFERED, offer.metadata)
        } else null
        if (next != null && candidates(machine.work.freeze(), next).any { action ->
                machine.work.entity(recruit.reference(action.entityIds.single())).cardId != BattlegroundsActions.LEAVE_TIMEWARP
            }) {
            machine.work.recruit = recruit.copy(timewarpOffer = next)
            return false
        }
        machine.work.recruit = recruit.copy(timewarpOffer = null)
        val source = offer.sourceEntityId?.let { machine.work.entity(recruit.reference(it)) }
        return machine.work.turn == 1 && machine.rules.find(source?.cardId)?.baseTags?.get("BACON_FIRST_TURN_TIMEWARP") == "1"
    }

    fun offer(snapshot: GameSnapshot, player: Int): ChoiceSnapshot? {
        val request = snapshot.choices.values.singleOrNull {
            it.playerId == player && it.status == ChoiceStatusEnum.OFFERED
        } ?: return null
        val view = ChoiceView.choice(snapshot, player, request.id)
        if (!view.isTimewarpedTavern) return null
        if (view.prepare() !is ChoiceView.Preparation.Ready)
            throw RequiredInformation("tavern:timewarp:${request.id}", "需要当前时空扭曲商店已展示的完整候选")
        return request
    }

    fun displays(offer: ChoiceSnapshot?, id: Int?): Boolean =
        id != null && offer != null && (id == offer.sourceEntityId || id in offer.offeredEntityIds)

    fun candidates(state: SimulationState, offer: ChoiceSnapshot): List<GameAction.Choose> {
        if (offer.status == ChoiceStatusEnum.COMPLETED) nextObservation(offer)
        val player =
            state.player(offer.playerId) ?: throw RequiredInformation("player:${offer.playerId}", "缺少购买玩家")
        val balance = BattlegroundsActions.chronum(player.tags)
        return offer.offeredEntityIds.mapNotNull { id ->
            val item = state.entity(requireNotNull(state.recruit).reference(id))
                ?: throw RequiredInformation("card:$id", "时空扭曲候选实体缺失")
            val price = BattlegroundsActions.timewarpPrice(item.cardId, item.tags)
                ?: throw RequiredInformation("tavern:timewarp:price:$id", "需要时空扭曲商品的实际售价")
            if (price > 0 && balance == null)
                throw RequiredInformation("tavern:timewarp:balance", "需要当前时光标记余额")
            if (price == 0 || price <= requireNotNull(balance)) GameAction.Choose(offer.id, listOf(id)) else null
        }
    }

    fun choose(machine: ResolutionMachine, offer: ChoiceSnapshot, action: GameAction.Choose) {
        val state = machine.work.freeze()
        if (state.currentPlayerId != offer.playerId || action !in candidates(state, offer))
            throw UnsupportedMechanic("时空扭曲商店未提供该选择或时光标记不足")
        val item = machine.work.entity(requireNotNull(state.recruit).reference(action.entityIds.single()))
        val cost = requireNotNull(BattlegroundsActions.timewarpPrice(item.cardId, item.tags))
        if (cost > 0) {
            val player = requireNotNull(state.player(offer.playerId))
            val tag = "BACON_ALT_TAVERN_COIN_USED"
            val used = player.number(tag) ?: player.number("4444") ?: 0
            val spent = Math.addExact(used, cost)
            machine.work.set(player.ref, tag, spent)
            if ("4444" in player.tags) machine.work.set(player.ref, "4444", spent)
        }
        val completed = ChoiceSnapshot(
            offer.id, offer.playerId, offer.sourceEntityId, offer.offeredEntityIds,
            action.entityIds, offer.minChoices, offer.maxChoices, ChoiceStatusEnum.COMPLETED, offer.metadata
        )
        machine.work.recruit = requireNotNull(state.recruit).copy(actions = null, timewarpOffer = completed)
        if (item.cardId == BattlegroundsActions.LEAVE_TIMEWARP) return
        val rule = machine.rules.find(item.cardId)
            ?: throw RequiredInformation("card:${item.ref}", "需要已购时空商品的卡库定义")
        val recruit = requireNotNull(machine.work.recruit)
        val owner = requireNotNull(state.player(offer.playerId))
        val dawn = owner.number("TURN") == 1 && machine.work.zone(offer.playerId, "PLAY").any {
            machine.rules.find(it.cardId)?.baseTags?.get("BACON_FIRST_TURN_TIMEWARP") == "1"
        }
        if (dawn || rule.baseTags["CASTS_WHEN_BOUGHT"] != "1") {
            val hand = machine.work.zone(offer.playerId, "HAND")
            val type = when (rule.baseTags["CARDTYPE"]) {
                "BATTLEGROUND_SPELL", "SPELL" -> "SPELL"
                "MINION" -> "MINION"
                else -> throw UnsupportedMechanic("时空商品无法置入手牌：${item.cardId}")
            }
            val tags = EffectExecutor.generatedDefaults + rule.baseTags + item.tags + mapOf(
                "ZONE" to "HAND", "CONTROLLER" to offer.playerId.toString(), "ZONE_POSITION" to (hand.size + 1).toString(),
                "CARDTYPE" to type, "COST" to "0", "NUM_TURNS_IN_HAND" to "1")
            machine.work.replace(item.copy(tags = if (dawn) tags + ("BACON_TIMEWARP_LOCKED" to "1") else tags,
                abilities = machine.work.instantiate(item.ref, rule.abilities), races = rule.baseRaces))
            if (dawn) machine.work.recruit = recruit.copy(blockedHandCards = recruit.blockedHandCards + recruit.actionId(item.ref))
            else TavernTriples.gained(machine, item.ref)
        } else {
            if (rule.unsupportedFeatures.isNotEmpty()) throw UnsupportedMechanic(rule.unsupportedFeatures.joinToString())
            val play = rule.abilities.singleOrNull { it.kind == AbilityKindEnum.PLAY }
                ?: throw UnsupportedMechanic("时空商品缺少购买时施放的效果：${item.cardId}")
            machine.work.set(item.ref, "ZONE", "GRAVEYARD")
            machine.pushProgram(play.program, AbilityContext(machine.work.freeze(), item.ref, offer.playerId))
        }
    }

    fun nextObservation(offer: ChoiceSnapshot): Nothing =
        throw RequiredInformation("tavern:timewarp:next:${offer.id}", "需要选择结算后的下一次商店或普通招募快照")
}
