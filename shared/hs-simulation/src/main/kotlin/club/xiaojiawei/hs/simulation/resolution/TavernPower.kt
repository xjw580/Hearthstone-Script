package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.sdk.cards.AbilityContext
import club.xiaojiawei.hs.sdk.cards.AbilityKindEnum
import club.xiaojiawei.hs.sdk.cards.Effect
import club.xiaojiawei.hs.sdk.cards.SimEntity

/**
 * 酒馆第二英雄技能的安装、冷却和商店选择
 * @author 肖嘉威
 * @date 2026/12/2 18:18
 */
internal object TavernPower {
    fun discoverPrimary(machine: ResolutionMachine, context: AbilityContext) {
        val offers = machine.currentEffectInformation("tavern:discover-power:${context.source}",
            "需要本次发现的英雄技能卡号，按展示顺序用逗号分隔")
        if (offers.isBlank()) return
        val ids = offers.split(',').map(String::trim)
        val current = machine.work.zone(context.controllerId, "PLAY").filter { it.tags["CARDTYPE"] == "HERO_POWER" }
        if (ids.size > 3 || ids.distinct().size != ids.size || ids.any { id ->
                current.any { it.cardId == id } || machine.rules[id]?.baseTags?.get("CARDTYPE") != "HERO_POWER"
            }) throw UnsupportedMechanic("候选必须是本次发现的不同新英雄技能")
        equip(machine, context, machine.chooseDiscovery("发现一个新的英雄技能", ids, context), additional = false)
    }

    fun equip(machine: ResolutionMachine, context: AbilityContext, powerId: String, additional: Boolean = true) {
        val work = machine.work
        val recruit = requireNotNull(work.recruit)
        val board = work.zone(context.controllerId, "PLAY")
        val hero = board.singleOrNull { it.tags["CARDTYPE"] == "HERO" }
            ?: throw RequiredInformation("tavern:power:hero", "需要当前玩家的英雄实体")
        val powers = board.filter { it.tags["CARDTYPE"] == "HERO_POWER" }
        val secondId = hero.number("ADDITIONAL_HERO_POWER_ENTITY_1") ?: hero.number("4029")
        val primaryId = hero.number("HERO_POWER_ENTITY") ?: hero.number("1646")
        val existing = powers.filter { it.number("ADDITIONAL_HERO_POWER_INDEX") == 1 || it.number("3919") == 1 ||
                recruit.actionId(it.ref) == secondId }
        if (existing.size > 1 || powers.size >= 2 && existing.isEmpty() && primaryId == null)
            throw RequiredInformation("tavern:power:slot", "需要区分当前主英雄技能与第二英雄技能")
        val second = existing.singleOrNull() ?: powers.singleOrNull { primaryId != null && recruit.actionId(it.ref) != primaryId }
        val previous = if (additional) second else powers.singleOrNull { it.ref != second?.ref &&
                (primaryId == null || recruit.actionId(it.ref) == primaryId) }
            ?: throw RequiredInformation("tavern:power:primary", "需要当前主英雄技能的实体编号")
        val power = EffectExecutor(machine).create(powerId, context.controllerId)
        previous?.let { work.set(it.ref, "ZONE", "REMOVEDFROMGAME") }
        work.replace(power.copy(tags = power.tags + mapOf("ZONE" to "PLAY", "ADDITIONAL_HERO_POWER_INDEX" to if (additional) "1" else "0",
            "EXHAUSTED" to "0", "HEROPOWER_ACTIVATIONS_THIS_TURN" to "0"), enteredOrder = work.nextAbilityId++))
        val id = recruit.actionId(power.ref)
        work.set(hero.ref, if (additional) "ADDITIONAL_HERO_POWER_ENTITY_1" else "HERO_POWER_ENTITY", id)
        val protocolTag = if (additional) "4029" else "1646"
        if (protocolTag in hero.tags) work.set(hero.ref, protocolTag, id)
        val active = if (power.abilities.any { it.definition.kind == AbilityKindEnum.ACTIVATED }) setOf(id) else emptySet()
        work.recruit = recruit.copy(heroPowers = recruit.heroPowers - listOfNotNull(previous?.let { recruit.actionId(it.ref) }).toSet() + active)
        if (power.tags["BACON_DOUBLES"] == "1") TavernTriples.recheck(machine)
    }

    fun roll(machine: ResolutionMachine, context: AbilityContext) {
        val owner = requireNotNull(machine.work.freeze().player(context.controllerId))
        val turn = machine.number(owner.ref, "TURN")
        val die = machine.randomOutcome(List(6) { 1.0 }, "好运当投的六面骰点数") + 1
        TavernShop.gainGold(machine, owner, die)
        changeDie(machine, context, "BG28_HERO_400p2")
        machine.work.set(context.source, "TAVERN_POWER_READY_ON_TURN", Math.addExact(turn, die))
    }

    fun restoreDie(machine: ResolutionMachine, context: AbilityContext) {
        val work = machine.work
        val recruit = work.recruit ?: return
        val power = work.entity(context.source)
        val turn = machine.number(requireNotNull(work.freeze().player(context.controllerId)).ref, "TURN")
        val ready = power.number("TAVERN_POWER_READY_ON_TURN") ?: machine.informationValue(
            "tavern:power:cooldown:${power.ref}", "需要当前好运当投冷却结束的招募回合数"
        ).toIntOrNull()?.takeIf { it > 0 } ?: throw UnsupportedMechanic("恢复技能的回合数必须为正数")
        if (turn < ready) {
            work.set(power.ref, "TAVERN_POWER_READY_ON_TURN", ready)
            return
        }
        changeDie(machine, context, "BG28_HERO_400p")
        work.set(power.ref, "EXHAUSTED", 0)
        work.recruit = recruit.copy(heroPowers = recruit.heroPowers + recruit.actionId(power.ref))
    }

    private fun changeDie(machine: ResolutionMachine, context: AbilityContext, cardId: String) {
        val power = machine.work.entity(context.source)
        val rule = machine.rules[cardId] ?: throw UnsupportedMechanic("卡库缺少好运当投形态：$cardId")
        machine.work.replace(power.copy(cardId = cardId, tags = power.tags + rule.baseTags,
            abilities = machine.work.instantiate(power.ref, rule.abilities)))
    }

    fun available(power: SimEntity, player: SimEntity, ruleTags: Map<String, String>): Boolean {
        if (ruleTags["TAVERN_POWER_ONCE_PER_GAME"] == "1" && power.number("TAVERN_POWER_SPENT") == 1) return false
        val ready = power.number("TAVERN_POWER_READY_ON_TURN") ?: return true
        return (player.number("TURN") ?: throw RequiredInformation("tavern:turn", "需要当前招募回合以确定技能冷却")) >= ready
    }

    fun openShop(machine: ResolutionMachine, context: AbilityContext, effect: Effect.OpenTavernPowerShop) {
        val recruit = machine.work.recruit ?: return
        val owner = requireNotNull(machine.work.freeze().player(context.controllerId))
        if (machine.number(owner.ref, "TURN") != effect.turn) return
        val source = machine.work.entity(context.source)
        if (effect.trinkets) TavernTrinkets.openGreater(machine, source)
        else TavernTimewarp.openMajor(machine, recruit, owner, source)
    }
}
