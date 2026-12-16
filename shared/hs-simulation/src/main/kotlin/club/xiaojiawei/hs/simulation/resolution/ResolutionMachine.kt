package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.api.CardRaceEnum
import club.xiaojiawei.hs.api.ChoiceStatusEnum
import club.xiaojiawei.hs.api.GameAction
import club.xiaojiawei.hs.api.PlayerId
import club.xiaojiawei.hs.sdk.cards.*
import java.util.ArrayDeque

/**
 * 显式结算栈。暂停点保留事务私有状态；未完成结果不写入所属会话。
 * @author 肖嘉威
 * @date 2026/10/25
 */
internal class ResolutionMachine(
    initial: SimulationState,
    val rules: RuleSet,
    val options: SimulationOptions,
    private val commit: ((SimulationState) -> Unit)? = null,
) : ResolutionContinuation {
    internal var work = ResolutionState(initial, rules, options.skipUnsupported)
    private val tasks = ArrayDeque<Task>()
    private val events = mutableListOf<SimulationEvent>()
    private val armorLostToHeroDamage = mutableMapOf<Long, Int>()
    private val lethalSources = mutableMapOf<SimEntityRef, SimEntityRef>()
    private val deathKillers = mutableMapOf<Long, SimEntityRef>()

    internal fun rememberKiller(target: SimEntity, source: SimEntity?, damage: Int? = null, poisoned: Boolean = false) {
        if (target.abilities.none { it.enabled && Effect.CopyTavernKiller in it.definition.program.effects }) return
        if (damage != null) {
            val health = number(target.ref, "HEALTH")
            if (health <= (target.number("DAMAGE") ?: 0) || !poisoned && damage < health) return
        }
        if (source?.tags?.get("CARDTYPE") == "MINION" && source.controllerId != target.controllerId)
            lethalSources[target.ref] = source.ref
        else lethalSources.remove(target.ref)
    }

    internal fun killerCopy(death: SimulationEvent): SimEntity? = deathKillers[death.order]?.let(work.entities::get)
    private val eventSources = linkedMapOf<Long, List<SimEntity>>()
    private val retiredAbilities = linkedMapOf<Long, AbilityInstance>()
    private val tavernDeathsByAbility = mutableMapOf<Long, Int>()
    private val tavernMinionDeaths = mutableListOf<SimulationEvent>()

    internal fun firstFallenAberrations(owner: PlayerId, count: Int): List<SimEntity> =
        tavernMinionDeaths.asSequence().filter { it.lastKnown?.controllerId == owner && TavernDeity.isAberration(this, it) }
            .take(count).map { requireNotNull(it.lastKnown).entity }.toList()
    private val trace = mutableListOf<TraceEntry>()
    private val information = linkedMapOf<String, String>()
    private val offerInformation = mutableMapOf<String, Map<String, String>>()

    private val randomAnswers = linkedMapOf<String, Int>()
    private val choiceAnswers = linkedMapOf<String, String>()
    internal val destroyed = linkedSetOf<SimEntityRef>()
    private var operation = 0L
    private var eventOrder = 0L
    private var deathCount = 0
    private var resolvingDeaths = false
    private var heroPowerUserId: PlayerId? = null
    private var recruitChoice: Triple<SimEntityRef, String, Int>? = null
    private var queryIndex = 0
    private var expected: String? = null
    private var context: AbilityContext? = null
    private var pendingIdentity: PendingIdentity? = null

    private data class PendingIdentity(val ref: SimEntityRef, val cardId: String, val definition: CardRuleDefinition)

    private sealed interface Task {
        data class Start(val action: SimulationAction) : Task
        data class StartRootPlay(val source: SimEntityRef, val targets: List<Int>, val position: Int?, val magneticTarget: SimEntityRef?) : Task
        data object StartEndTurn : Task
        data class ApplyOverload(val source: SimEntityRef, val playerId: Int, val amount: Int) : Task
        data class Run(val effect: Effect, val context: AbilityContext, val remaining: Int = 1) : Task
        data class DamageRangeHit(val effect: Effect.DamageRange, val target: SimEntityRef, val context: AbilityContext) : Task
        data class RecruitNext(val effect: Effect.RecruitMinion, val context: AbilityContext, val previous: SimEntityRef) : Task
        data class SummonRandomNext(val effect: Effect.SummonRandomMinion, val context: AbilityContext, val previous: SimEntityRef) : Task
        data class PlayBloodGem(val target: SimEntityRef, val remaining: Int, val context: AbilityContext) : Task
        data object FinishDamageRange : Task
        data class Invoke(val ability: AbilityInstance, val context: AbilityContext, val extraInvocations: Int = 0) :
            Task

        data class Dispatch(val event: SimulationEvent) : Task
        data class FinishTavernDeathrattle(val source: LastKnownEntity) : Task
        data class AdvanceDeity(val sigil: SimEntityRef, val death: SimulationEvent) : Task
        data object Checkpoint : Task
        data object DeathCheckpoint : Task
        data object FinishDeaths : Task
        data class Reborn(val lastKnown: LastKnownEntity, val position: Int) : Task
        data class EchoCopy(val cardId: String, val context: AbilityContext) : Task
        data class FinishCard(val played: SimEntity, val player: SimEntityRef?, val sources: List<SimEntity>,
                              val tavernSpell: Boolean, val spellTarget: SimEntityRef?) : Task
        data object CheckDeferredHeroDeaths : Task
        data class FinishAutomaticSpell(
            val ref: SimEntityRef, val controllerId: Int, val drawReplacement: Boolean, val setSecret: Boolean,
            val castInRecruit: Boolean, val target: SimEntityRef?
        ) : Task
        data class FinishTrade(val card: SimEntity) : Task
        data class FinishSecret(val ref: SimEntityRef) : Task
        data object FinishSpellTriggers : Task
        data class FinishPower(val ref: SimEntityRef, val sources: List<SimEntity>) : Task
        data object FinishHeroPowerTriggers : Task
        data object FinishGame : Task
        data class FinishTurn(val playerId: Int) : Task
        data class ReceivePurchase(val buyer: SimEntityRef, val product: SimEntityRef, val paid: Int) : Task
        data class CheckUnlockedMinions(val cards: List<SimEntityRef>) : Task
        data object FinishRecruit : Task
        data class TavernAttack(val combat: TavernCombat) : Task
        data class TavernOpening(val sources: List<SimEntity>) : Task
        data class SwitchTurn(val outgoingPlayerId: Int) : Task
        data class ReadyTurn(val playerId: Int) : Task
        data class StartTurnTriggers(val playerId: Int) : Task
        data class DrawTurn(val playerId: Int) : Task
        data object ReachAction : Task
        data object StopTurn : Task
        data class FinishAttackPreparation(val attacker: SimEntity) : Task
        data object FinishCombatDamage : Task
        data class CombatDamage(val attacker: SimEntity, val target: SimEntity, val forced: Boolean, val passive: Boolean) : Task
        data class ForcedAttack(val context: AbilityContext, val attacker: SimEntityRef,
                                val targets: List<SimEntityRef>, val randomOrder: Boolean) : Task
        data class RepeatDamage(val context: AbilityContext, val effect: Effect.DamageUntilDeath,
                                val initialDeaths: Int) : Task
    }

    fun start(action: SimulationAction) { tasks.addLast(Task.Start(action)) }

    fun startRootPlay(source: SimEntityRef, targets: List<Int>, position: Int?, magneticTarget: SimEntityRef?) {
        tasks.addLast(Task.StartRootPlay(source, targets.toList(), position, magneticTarget))
    }

    fun startEndTurn() { tasks.addLast(Task.StartEndTurn) }

    internal fun query(context: AbilityContext, strictMembership: Boolean = false,
                       pendingCostOf: SimEntityRef? = null): ResolutionQuery {
        val retired = retiredAbilities[context.abilityInstanceId]
        val last = context.lastKnown
        val updated = if (retired != null && last != null) last.copy(
            entity = last.entity.copy(abilities = last.entity.abilities.filter { it.id != retired.id } + retired)) else last
        val state = work.freeze()
        return ResolutionQuery(state, context.forEffect(state, lastKnown = updated), information,
            strictMembership, operation, destroyed, pendingCostOf, ::selectRandom)
    }

    internal fun number(ref: SimEntityRef, tag: String): Int =
        work.entity(ref).number(tag)
            ?: throw RequiredInformation(ResolutionQuery.attributeKey(ref, tag), "缺少实体 $ref 的 $tag")

    internal fun rawNumber(ref: SimEntityRef, tag: String): Int =
        work.entity(ref).tags[tag]?.toInt()
            ?: throw RequiredInformation(ResolutionQuery.attributeKey(ref, tag), "缺少实体 $ref 的 $tag")

    internal fun controller(ref: SimEntityRef): Int = number(ref, "CONTROLLER")

    private fun tavernCardChanged(previous: SimEntity?, card: SimEntity) {
        val player = card.controllerId ?: return
        if (work.recruit?.let { player != it.playerId } == true) return
        if (card.zone == "HAND" && (previous?.zone != "HAND" || previous.controllerId != player)) {
            emit(EventKindEnum.HAND_CARD_ADDED, card.ref, card.ref, lastKnown = LastKnownEntity(card, card.position, player))
        }
        if (card.zone != "PLAY" || card.tags["CARDTYPE"] != "MINION" || previous?.zone != "PLAY" ||
            previous.cardId != card.cardId || previous.controllerId != player || previous.tags == card.tags) return
        val attack = card.number("ATK")
        if (attack != null && previous.number("ATK") != attack) {
            emit(EventKindEnum.MINION_ATTACK_CHANGED, card.ref, card.ref, attack,
                lastKnown = LastKnownEntity(previous, previous.position, player))
        }
        if (card.abilities.any { it.enabled && it.definition.trigger?.event == EventKindEnum.TAVERN_HEALTH_GAINED }) {
            val health = card.number("HEALTH")
            val before = previous.number("HEALTH")
            if (health != null && before != null && health > before)
                emit(EventKindEnum.TAVERN_HEALTH_GAINED, card.ref, card.ref, Math.subtractExact(health, before))
        }
        val gained = ResolutionQuery.bonusKeywordTags.count { tag ->
            (card.number(tag) ?: 0) > 0 && (previous.number(tag) ?: 0) <= 0
        }
        repeat(gained) { emit(EventKindEnum.BONUS_KEYWORD_GAINED, card.ref, card.ref, 1) }
    }

    internal fun endTavernCombat() {
        TurnLifecycle(this).step("MAIN_CLEANUP", "MAIN_NEXT")
        emit(EventKindEnum.TAVERN_COMBAT_ENDED, null, null)
        tasks.addFirst(Task.Checkpoint)
    }

    internal fun emit(kind: EventKindEnum, source: SimEntityRef?, target: SimEntityRef?,
                      amount: Int? = null, lastKnown: LastKnownEntity? = null, sources: List<SimEntity>? = null,
                      spellTarget: SimEntityRef? = null, tavernSpell: Boolean = false,
                      excessSummonRaces: Set<CardRaceEnum>? = null) {
        if (kind == EventKindEnum.CARD_PLAYED && source != null) TavernTrade.goldenPlay(this, work.entity(source))
        if (kind == EventKindEnum.TURN_STARTED) {
            for (entity in work.entities.values.toList()) work.replace(entity.copy(abilities = entity.abilities.map { ability ->
                val resets = ability.definition.memoryDefaults.filterKeys { ability.definition.memoryScopes[it] == MemoryScopeEnum.TURN }
                if (resets.isEmpty()) ability else ability.copy(memory = ability.memory + resets)
            }))
        }
        val event = SimulationEvent(kind, source, target, amount, lastKnown, ++eventOrder, spellTarget, tavernSpell, excessSummonRaces)
        if (kind == EventKindEnum.DIED && target != null) lethalSources.remove(target)?.let { deathKillers[event.order] = it }
        events += event
        if (kind == EventKindEnum.DIED && lastKnown?.entity?.tags?.get("CARDTYPE") == "MINION" &&
            work.recruit == null && lastKnown.controllerId?.let(work::isTavernPlayer) == true) tavernMinionDeaths += event
        eventSources[eventOrder] = sources ?: work.entities.values.toList()
    }

    internal fun record(message: String, ctx: AbilityContext? = context, abilityId: String? = null,
                        event: SimulationEvent? = null) {
        if (options.traceEnabled) trace += TraceEntry(trace.size.toLong() + 1, message, ctx?.source, abilityId, event)
    }

    internal fun pushProgram(program: EffectProgram, context: AbilityContext, settleFirst: Boolean = false) {
        for (effect in program.effects.asReversed()) {
            tasks.addFirst(Task.Checkpoint)
            tasks.addFirst(Task.Run(effect, context))
        }
        if (settleFirst) tasks.addFirst(Task.Checkpoint)
    }

    private fun deferHeroDeathsUntilBatchEnds() {
        if (Task.CheckDeferredHeroDeaths !in tasks) tasks.addFirst(Task.CheckDeferredHeroDeaths)
    }

    internal fun rememberHeroDamage(hero: SimEntity, armorLost: Int) {
        val owner = work.recruit?.playerId ?: return
        if (hero.tags["CARDTYPE"] != "HERO" || hero.controllerId != owner) return
        armorLostToHeroDamage[eventOrder] = armorLost
        val health = hero.number("HEALTH") ?: return
        if (number(hero.ref, "DAMAGE") >= health && work.entities.values.any { entity ->
                entity.controllerId == hero.controllerId && entity.abilities.any { ability ->
                    ability.enabled && entity.zone in ability.definition.activeZones &&
                        ability.definition.trigger?.event == EventKindEnum.DAMAGED &&
                        Effect.RewindHeroDamage in ability.definition.program.effects
                }
            }) deferHeroDeathsUntilBatchEnds()
    }

    internal fun rewindHeroDamage(context: AbilityContext) {
        val event = context.event
        val target = event?.target?.let(work.entities::get)
        if (work.recruit?.playerId != context.controllerId || event?.kind != EventKindEnum.DAMAGED ||
            target == null || target.tags["CARDTYPE"] != "HERO" || target.controllerId != context.controllerId)
            throw UnsupportedMechanic("伤害回溯需要己方招募英雄的受伤事件")
        val armorLost = armorLostToHeroDamage.remove(event.order) ?: return
        val healthLost = requireNotNull(event.amount) - armorLost
        if (armorLost > 0) work.set(target.ref, "ARMOR", Math.addExact(number(target.ref, "ARMOR"), armorLost))
        if (healthLost > 0) work.set(target.ref, "DAMAGE", (number(target.ref, "DAMAGE") - healthLost).coerceAtLeast(0))
    }

    internal fun repeatBeforeHeroDeathCheck(effect: Effect, context: AbilityContext, count: Int) {
        deferHeroDeathsUntilBatchEnds()
        repeatProgram(EffectProgram(listOf(effect)), context, count)
    }

    internal fun pushProgramBeforeDeathCheck(program: EffectProgram, context: AbilityContext) {
        tasks.addFirst(Task.DeathCheckpoint)
        pushProgram(program, context)
    }

    internal fun repeatProgram(program: EffectProgram, context: AbilityContext, count: Int) {
        if (count < 0) throw UnsupportedMechanic("效果重复次数不能为负数")
        if (count == 0) return
        tasks.addFirst(Task.Checkpoint)
        tasks.addFirst(Task.Run(Effect.Sequence(program), context, count))
    }

    internal fun playBloodGems(targets: List<SimEntityRef>, count: Int, context: AbilityContext) {
        for (target in targets.sortedByDescending { work.entity(it).position }) {
            tasks.addFirst(Task.PlayBloodGem(target, count, context))
        }
    }

    internal fun summonRandomNext(effect: Effect.SummonRandomMinion, context: AbilityContext, previous: SimEntityRef) {
        tasks.addFirst(Task.SummonRandomNext(effect, context, previous))
        tasks.addFirst(Task.Checkpoint)
    }

    internal fun recruitNext(effect: Effect.RecruitMinion, context: AbilityContext, previous: SimEntityRef) {
        tasks.addFirst(Task.RecruitNext(effect, context, previous))
        tasks.addFirst(Task.Checkpoint)
    }

    internal fun destroyImmediately(ref: SimEntityRef) {
        destroyed += ref
        tasks.addFirst(Task.DeathCheckpoint)
    }

    internal fun checkUnlockedMinions(cards: List<SimEntityRef>) {
        if (cards.isNotEmpty()) tasks.addFirst(Task.CheckUnlockedMinions(cards))
    }

    internal fun purchasePaid(buyer: SimEntityRef, product: SimEntityRef, paid: Int, paidWithHealth: Boolean = false) {
        emit(EventKindEnum.TAVERN_PURCHASE_PAID, buyer, product, paid)
        tasks.addFirst(Task.ReceivePurchase(buyer, product, paid))
        if (paidWithHealth) deferHeroDeathsUntilBatchEnds()
    }

    internal fun triggerTavernBattlecry(targets: List<SimEntityRef>, ctx: AbilityContext, fromHand: Boolean = false) {
        if (!work.isTavernPlayer(ctx.controllerId) || targets.size > 1)
            throw UnsupportedMechanic("酒馆战吼需要己方玩家与单个目标")
        val source = targets.singleOrNull()?.let(work::entity) ?: return
        val requiredZone = if (fromHand) "HAND" else "PLAY"
        if (source.zone != requiredZone || source.controllerId != ctx.controllerId || source.tags["CARDTYPE"] != "MINION") return
        if (!options.skipUnsupported) unsupportedCardIssue(source.cardId, source.ref, rules)?.let { throw UnsupportedCardRule(it) }
        val abilities = source.abilities.filter {
            it.enabled && it.definition.kind == AbilityKindEnum.BATTLECRY && "PLAY" in it.definition.activeZones
        }
        if (abilities.isEmpty() && !options.skipUnsupported && number(source.ref, "BATTLECRY") > 0) {
            if (source.cardId == null) throw RequiredInformation("card:${source.ref}", "触发战吼需要随从的卡牌身份")
            throw UnsupportedMechanic("战吼缺少能力规则：${source.cardId}")
        }
        val extra = BattlecryAuras.extra(work.freeze(), source, options.skipUnsupported)
        val incoming = AbilityContext(work.freeze(), source.ref, ctx.controllerId, automaticBattlecry = true)
        for (ability in abilities.asReversed()) tasks.addFirst(Task.Invoke(ability, incoming, extra))
    }

    internal fun triggerFriendlyEndOfTurn(target: SimEntityRef, ctx: AbilityContext) {
        val source = work.entity(target)
        if (work.recruit?.playerId != ctx.controllerId || target == ctx.source || source.zone != "PLAY" ||
            source.controllerId != ctx.controllerId || source.tags["CARDTYPE"] != "MINION" || source.number("SILENCED") == 1) return
        if (!options.skipUnsupported) unsupportedCardIssue(source.cardId, target, rules)?.let { throw UnsupportedCardRule(it) }
        val abilities = source.abilities.filter { it.enabled && it.definition.trigger?.event == EventKindEnum.TURN_ENDED }
        if (abilities.isEmpty()) {
            if (!options.skipUnsupported && (source.number("END_OF_TURN_TRIGGER") ?: 0) > 0)
                throw UnsupportedMechanic("目标随从缺少回合结束时效果的结算规则")
            return
        }
        val player = work.freeze().player(ctx.controllerId) ?: throw UnsupportedMechanic("缺少招募玩家")
        val event = SimulationEvent(EventKindEnum.TURN_ENDED, player.ref)
        val origins = listOf(source.copy(abilities = abilities))
        enqueueAbilities(responders(event, origins), origins)
    }

    internal fun triggerDeathrattles(targets: List<SimEntityRef>) {
        val sources =
            targets.distinct().map(work::entity).filter { it.zone == "PLAY" && it.tags["CARDTYPE"] == "MINION" }
        val state = work.freeze()
        val abilities = sources.flatMap { source ->
            val current = source.abilities.filter {
                it.enabled && it.definition.kind == AbilityKindEnum.DEATHRATTLE && "PLAY" in it.definition.activeZones
            }
            if (current.isEmpty() && !options.skipUnsupported && number(source.ref, "DEATHRATTLE") > 0) {
                if (source.cardId == null) throw RequiredInformation("card:${source.ref}", "触发亡语需要随从的卡牌身份")
                throw UnsupportedMechanic("亡语缺少能力规则：${source.cardId}")
            }
            current.map { ability ->
                ability to AbilityContext(
                    state,
                    source.ref,
                    controller(source.ref),
                    lastKnown = LastKnownEntity(source, source.position, source.controllerId),
                    abilityInstanceId = ability.id
                )
            }
        }
        enqueueAbilities(abilities, sources)
    }

    internal fun triggerRally(target: SimEntityRef) {
        val minion = work.entity(target)
        if (minion.zone != "PLAY") return
        val event = SimulationEvent(EventKindEnum.ATTACK_DECLARED, target)
        val rallies = minion.abilities.filter { it.enabled && it.definition.trigger?.condition == RuleCondition.Rally }
        val state = work.freeze()
        for (ability in rallies.asReversed()) tasks.addFirst(Task.Invoke(ability,
            AbilityContext(state, target, controller(target), event = event, abilityInstanceId = ability.id)))
    }

    internal fun prepareCombat(attacker: SimEntity, target: SimEntity, forced: Boolean) {
        emit(EventKindEnum.ATTACK_DECLARED, attacker.ref, target.ref)
        tasks.addFirst(Task.CombatDamage(attacker, target, forced, forced && context?.event != null))
        tasks.addFirst(Task.FinishAttackPreparation(attacker))
        tasks.addFirst(Task.Checkpoint)
    }

    internal fun enqueueTavernOpeners(sources: List<SimEntity>) {
        if (sources.isNotEmpty()) tasks.addFirst(Task.TavernOpening(sources))
    }

    internal fun forceAttacks(context: AbilityContext, attacker: SimEntityRef,
                              targets: List<SimEntityRef>, randomOrder: Boolean) {
        tasks.addFirst(Task.ForcedAttack(context, attacker, targets, randomOrder))
    }

    internal fun repeatDamage(context: AbilityContext, effect: Effect.DamageUntilDeath) {
        tasks.addFirst(Task.RepeatDamage(context, effect, deathsSoFar()))
    }

    internal fun choose(effect: Effect.Choose, context: AbilityContext) {
        val branch = recruitChoice?.takeIf { it.first == context.source && it.second == effect.key }
        val selected = if (branch == null) chooseOption(effect.key, effect.options.map { it.id }, context) else {
            effect.options.getOrNull(branch.third)?.id ?: throw UnsupportedMechanic("抉择选项与规则不一致")
        }
        val option = effect.options.single { it.id == selected }
        pushProgram(option.program, context)
    }

    internal fun randomSpell(effect: Effect.CastRandomSpell, context: AbilityContext): String? {
        if (work.recruit != null) throw UnsupportedMechanic("随机施法需要构筑对局")
        val cost = effect.cost?.let(query(context)::value)
        if (cost != null && cost < 0) throw UnsupportedMechanic("随机施法需要非负印刷费用")
        if (cost != null && cost !in effect.filter.costRange) return null
        val filter = if (cost == null) effect.filter else effect.filter.copy(costRange = cost..cost)
        val slots = if (filter.secretOnly) SecretZone.slots(context.controllerId, work.entities.values) else emptyList()
        if (slots.size >= 5) return null
        fun canSet(id: String) = SecretZone.hasRoom(id, slots) {
            informationValue("card:${it.ref}", "随机挂置奥秘需要己方已有奥秘的卡牌身份")
        }
        val pool = options.randomSpellPool?.invoke(currentPoolContext(context), filter)?.let {
            if (slots.isEmpty()) it else it.filterKeys(::canSet)
        }
        return randomFromPool("random-spell:$operation:${context.source}", "随机施放法术", pool) { id ->
            val definition = rules[id] ?: throw UnsupportedMechanic("随机施法候选缺少定义：$id")
            val tags = definition.baseTags
            val printedCost = tags["COST"]?.toIntOrNull()
            if (tags["CARDTYPE"] != "SPELL" || definition.tavernSpellDbfId != null ||
                printedCost == null || printedCost !in filter.costRange || !matchesClass(tags, filter.cardClass) ||
                filter.secretOnly && (tags["SECRET"] != "1" || !canSet(id)))
                throw UnsupportedMechanic("随机施法候选不符合构筑法术的筛选条件：$id")
        }
    }

    internal fun randomTavernSpell(context: AbilityContext): String? {
        if (work.recruit?.playerId != context.controllerId) throw UnsupportedMechanic("随机施放酒馆法术需要己方招募阶段")
        val pool = options.randomSpellPool?.invoke(currentPoolContext(context), RandomSpellFilter())
        return randomFromPool("tavern:cast:$operation:${context.source}", "随机施放酒馆法术", pool) { id ->
            if (rules[id]?.tavernSpellDbfId == null) throw UnsupportedMechanic("随机施放候选不属于酒馆法术：$id")
        }
    }

    internal fun randomMinion(effect: Effect.SummonRandomMinion, context: AbilityContext): String? {
        fun validate(id: String) {
            val definition = rules[id] ?: throw UnsupportedMechanic("随机召唤候选缺少定义：$id")
            val tags = definition.baseTags
            val races = definition.baseRaces ?: setOf(CardRaceEnum.fromTag(tags["CARDRACE"]))
            val cost = tags["COST"]?.toIntOrNull()
            if (tags["CARDTYPE"] != "MINION" || effect.cost != null && cost != effect.cost ||
                effect.costRange?.let { cost == null || cost !in it } == true ||
                effect.keyword?.let { (tags[it]?.toIntOrNull() ?: 0) <= 0 } == true ||
                effect.legendary && tags["RARITY"] != "5" || effect.race?.let { !ResolutionQuery.includesRace(races, it) } == true)
                throw UnsupportedMechanic("随机召唤候选不符合限定的随从属性：$id")
        }
        val pool = options.randomMinionPool?.invoke(currentPoolContext(context), effect)
        return randomFromPool("random-minion:$operation:${context.source}", "随机召唤随从", pool, ::validate)
    }

    internal fun evolvedMinion(entity: SimEntity, change: Int, context: AbilityContext): String? {
        val original = rules.find(entity.cardId)?.baseTags?.get("COST")?.toIntOrNull()
            ?: throw UnsupportedMechanic("按费用变形需要目标的印刷费用：${entity.cardId}")
        val first = when {
            change < 0 -> (original.toLong() + change).coerceAtLeast(0).toInt()
            original > 10 -> original
            else -> (original.toLong() + change).coerceAtMost(10).toInt()
        }
        val last = if (change >= 0) original else 0
        val poolContext = currentPoolContext(context)
        for (cost in first downTo last) {
            val key = "evolve:$operation:${entity.ref}:$cost"
            val pool = options.evolutionPool?.invoke(poolContext, entity.ref, cost)
            val result = randomFromPool(key, "${cost}费变形随从", pool) { id ->
                val tags = rules[id]?.baseTags
                if (tags?.get("CARDTYPE") != "MINION" || tags["COST"]?.toIntOrNull() != cost)
                    throw UnsupportedMechanic("变形结果不是${cost}费随从：$id")
            }
            if (result != null) return result
        }
        return null
    }

    internal fun randomHandCard(effect: Effect.GainRandomCard, context: AbilityContext): String? {
        val pool = options.randomCardPool?.invoke(currentPoolContext(context), effect)
        return randomFromPool("random-hand:$operation:${context.source}", "随机获取手牌", pool) { id ->
            val definition = rules[id] ?: throw UnsupportedMechanic("随机获取候选缺少定义：$id")
            val tags = definition.baseTags
            val type = effect.cardType
            if (tags["CARDTYPE"] !in setOf("MINION", "SPELL", "WEAPON", "LOCATION", "HERO") ||
                type != null && tags["CARDTYPE"] != type.name ||
                effect.cost != null && tags["COST"]?.toIntOrNull() != effect.cost ||
                effect.legendary && (tags["CARDTYPE"] != "MINION" || tags["RARITY"] != "5") ||
                !matchesClass(tags, effect.cardClass) ||
                effect.race?.let { race ->
                    val races = definition.baseRaces ?: setOf(CardRaceEnum.fromTag(tags["CARDRACE"]))
                    tags["CARDTYPE"] != "MINION" || !ResolutionQuery.includesRace(races, race)
                } == true ||
                effect.spellSchool != null && tags["SPELL_SCHOOL"]?.toIntOrNull() != effect.spellSchool)
                throw UnsupportedMechanic("随机获取候选不符合卡牌描述的筛选条件：$id")
        }
    }

    private fun currentPoolContext(context: AbilityContext) = context.forEffect(work.freeze())

    private fun matchesClass(tags: Map<String, String>, cardClass: Int?): Boolean {
        if (cardClass == null) return true
        val mask = tags["MULTIPLE_CLASSES"]?.toIntOrNull() ?: 0
        return if (mask == 0) tags["CLASS"]?.toIntOrNull() == cardClass
        else cardClass in 1..31 && mask and (1 shl (cardClass - 1)) != 0
    }

    private fun randomFromPool(key: String, description: String, pool: Map<String, Double>?, validate: (String) -> Unit): String? {
        if (pool == null) {
            val id = informationValue(key, "提供本次${description}的实际卡号。没有候选时提供空字符串").trim()
            return id.takeIf(String::isNotEmpty)?.also(validate)
        }
        if (pool.isEmpty()) return null
        val candidates = pool.toSortedMap()
        candidates.keys.forEach(validate)
        val weights = candidates.values.toList()
        if (weights.any { !it.isFinite() || it <= 0 } || !weights.sum().isFinite()) throw UnsupportedMechanic("${description}候选权重无效")
        if (candidates.size == 1) return candidates.firstKey()
        val index = randomOutcome(weights, "$description：${candidates.keys.joinToString()}")
        return candidates.keys.elementAt(index)
    }

    internal fun discoverCard(effect: Effect.DiscoverCard, context: AbilityContext): String? {
        if (work.recruit != null && effect.fixedPool == null) throw UnsupportedMechanic("酒馆卡牌发现需要明确的候选池")
        val pool = effect.fixedPool?.associateWith { 1.0 } ?: options.discoverPool?.invoke(context, effect)?.toMap()
        val offered = if (pool == null) {
            val value = informationValue("discover:$operation:${context.source}",
                "提供本次发现实际展示的卡号，按顺序用逗号分隔；没有候选时提供空字符串")
            if (value.isBlank()) emptyList() else value.split(',').map(String::trim)
        } else pool.keys.sorted()
        if (offered.distinct().size != offered.size || pool == null && offered.size > 3 ||
            pool?.values?.any { !it.isFinite() || it <= 0 } == true) throw UnsupportedMechanic("发现候选或权重无效")
        for (id in offered) {
            val definition = rules[id] ?: throw UnsupportedMechanic("发现候选缺少定义：$id")
            val tags = definition.baseTags
            val cardClass = tags["CLASS"]?.toIntOrNull()
            val multiClass = tags["MULTIPLE_CLASSES"]?.toIntOrNull() ?: 0
            val isClassCard = multiClass != 0 || cardClass != null && cardClass > 0 && cardClass != 12
            val heroClass = if (effect.otherClass) {
                val hero = query(context).select(EntitySelector.Hero(SideEnum.FRIENDLY)).single()
                val value = query(context).number(hero, "CLASS")
                if (value <= 0) throw RequiredInformation(
                    ResolutionQuery.attributeKey(hero, "CLASS"), "需要当前英雄的职业编号")
                value
            } else null
            if (effect.cardType != null && tags["CARDTYPE"] != effect.cardType ||
                (effect.classCardsOnly || effect.otherClass) && !isClassCard ||
                heroClass != null && matchesClass(tags, heroClass) ||
                effect.cost != null && tags["COST"]?.toIntOrNull() != effect.cost ||
                effect.race?.let { !ResolutionQuery.includesRace(definition.baseRaces.orEmpty(), it) } == true ||
                effect.spellSchool != null && tags["SPELL_SCHOOL"]?.toIntOrNull() != effect.spellSchool ||
                effect.legendary && (tags["CARDTYPE"] != "MINION" || tags["RARITY"] != "5") ||
                !matchesClass(tags, effect.cardClass) ||
                effect.requiredKeywords.any { (tags[it]?.toIntOrNull() ?: 0) <= 0 }) {
                throw UnsupportedMechanic("发现候选不符合卡牌描述的筛选条件：$id")
            }
        }
        if (offered.isEmpty()) return null
        val choices = if (pool != null && offered.size > 3) {
            val remaining = offered.toMutableList()
            List(3) {
                val index = randomOutcome(remaining.map(pool::getValue), "发现候选：${remaining.joinToString()}")
                remaining.removeAt(index)
            }
        } else offered
        return chooseDiscovery("发现卡牌", choices, context)
    }

    internal fun chooseDiscovery(description: String, choices: List<String>, context: AbilityContext): String {
        val result = chooseOption(description, choices, context)
        if (work.isTavernPlayer(context.controllerId)) {
            val player = requireNotNull(work.freeze().player(context.controllerId))
            emit(EventKindEnum.TAVERN_CARD_DISCOVERED, player.ref, context.source)
        }
        return result
    }

    internal fun chooseOption(description: String, options: List<String>, context: AbilityContext): String {
        if (context.automaticBattlecry || tasks.any { it is Task.FinishAutomaticSpell && it.ref == context.source })
            return options.singleOrNull() ?: options[randomOutcome(List(options.size) { 1.0 }, description)]
        val key = "choice:$operation:$description"
        val selected = choiceAnswers[key] ?: throw ChoiceNeeded(ChoiceRequest(key, options, description))
        require(selected in options) { "所选选项不属于当前选择：$selected" }
        return selected
    }

    internal fun chooseWeighted(effect: Effect.RandomChoice, context: AbilityContext) {
        val selected = randomOutcome(effect.outcomes.map { it.weight }, "随机效果分支")
        pushProgram(effect.outcomes[selected].program, context)
    }

    internal fun damageRange(effect: Effect.DamageRange, context: AbilityContext) {
        val targets = query(context, strictMembership = true).select(effect.targets).mapNotNull(work.entities::get).filter {
            it.zone == "PLAY" && it.tags["CARDTYPE"] in setOf("MINION", "HERO") &&
                    (it.number("DORMANT") ?: 0) == 0 && (it.number("UNTOUCHABLE") ?: 0) == 0
        }
        val ordered = orderEntities(targets)
        tasks.addFirst(Task.FinishDamageRange)
        for (target in ordered.asReversed()) {
            tasks.addFirst(Task.Checkpoint)
            tasks.addFirst(Task.DamageRangeHit(effect, target.ref, context))
        }
    }

    private fun rollDamage(minimum: Int, maximum: Int): Int {
        var lower = minimum.toLong()
        var upper = maximum.toLong()
        // 大区间按包含的整数个数加权二分，避免随机请求展开过多分支。
        while (upper - lower >= 64) {
            val middle = (upper + lower) / 2
            val weights = listOf((middle - lower + 1).toDouble(), (upper - middle).toDouble())
            if (randomOutcome(weights, "伤害区间 $lower–$upper") == 0) upper = middle else lower = middle + 1
        }
        if (lower == upper) return lower.toInt()
        return lower.toInt() + randomOutcome(List((upper - lower + 1).toInt()) { 1.0 }, "伤害区间 $lower–$upper")
    }

    internal fun randomOutcome(weights: List<Double>, message: String): Int {
        require(weights.isNotEmpty() && weights.all { it.isFinite() && it > 0.0 }) { "随机分支权重必须为正数" }
        val key = "random:$operation:${queryIndex++}"
        randomAnswers[key]?.let { index ->
            require(index in weights.indices) { "随机结果不属于待选择分支" }
            return index
        }
        if (options.randomMode == RandomModeEnum.REQUEST) throw RandomNeeded(RandomRequest(key, weights, message))
        val total = weights.sum()
        val point = work.random.nextInt(Int.MAX_VALUE).toDouble() / Int.MAX_VALUE * total
        var cumulative = 0.0
        return weights.indices.firstOrNull { cumulative += weights[it]; point < cumulative } ?: weights.lastIndex
    }

    internal fun selectRandom(candidates: List<SimEntityRef>, count: Int, distinct: Boolean): List<SimEntityRef> {
        require(count >= 0)
        if (candidates.isEmpty() || count == 0) return emptyList()
        val pool = candidates.toMutableList()
        val selected = mutableListOf<SimEntityRef>()
        repeat(if (distinct) minOf(count, pool.size) else count) {
            val index = randomOutcome(List(pool.size) { 1.0 }, "随机目标")
            selected += pool[index]
            if (distinct) pool.removeAt(index)
        }
        return selected
    }

    fun run(budget: SimulationBudget): ResolutionResult {
        var consumed = 0
        val observeTavernCards = work.recruit != null || work.entities.values.any {
            it.tags["CARDTYPE"] == "GAME" && it.tags["BACON_IN_COMBAT_PHASE"] == "1"
        }
        while (tasks.isNotEmpty()) {
            if (budget.cancellation.isCancelled()) return ResolutionResult.Cancelled(history())
            if (consumed++ >= budget.maxEffects) return ResolutionResult.BudgetExhausted(history())
            pendingIdentity?.let { pending ->
                try {
                    completeIdentity(pending)
                    pendingIdentity = null
                } catch (required: RequiredInformation) {
                    expected = required.key
                    return ResolutionResult.PendingInformation(InformationRequest(required.key, required.description), this, history())
                } catch (unsupported: UnsupportedCardRule) {
                    expected = null
                    return ResolutionResult.Unsupported(unsupported.issue, history())
                } catch (unsupported: UnsupportedMechanic) {
                    expected = null
                    return ResolutionResult.Unsupported(
                        SimulationIssue("INFORMATION_UNSUPPORTED", unsupported.feature,
                            context?.source?.let { work.entities[it]?.cardId }), history())
                }
            }
            val checkpoint = forkMachine(null)
            val task = tasks.removeFirst()
            queryIndex = 0
            try {
                // 下一轮准备阶段恢复战斗中已获得的手牌和附魔，不重复触发获得事件。
                if (observeTavernCards && !(task is Task.Start && task.action is SimulationAction.NextRecruit)) {
                    work.onCardChanged = ::tavernCardChanged
                }
                execute(task)
                operation++
            } catch (pending: RequiredInformation) {
                restore(checkpoint)
                if (skipPassiveTask(task)) continue
                expected = pending.key
                return ResolutionResult.PendingInformation(InformationRequest(pending.key, pending.description), this, history())
            } catch (pending: ChoiceNeeded) {
                restore(checkpoint)
                if (skipPassiveTask(task)) continue
                expected = pending.request.key
                return ResolutionResult.PendingChoice(pending.request, this, history())
            } catch (pending: RandomNeeded) {
                restore(checkpoint)
                if (skipPassiveTask(task)) continue
                expected = pending.request.key
                return ResolutionResult.PendingRandom(pending.request, this, history())
            } catch (unsupported: UnsupportedCardRule) {
                restore(checkpoint)
                return ResolutionResult.Unsupported(unsupported.issue, history())
            } catch (unsupported: UnsupportedMechanic) {
                restore(checkpoint)
                if (skipPassiveTask(task)) continue
                return ResolutionResult.Unsupported(
                    SimulationIssue("MECHANIC_UNSUPPORTED", unsupported.feature,
                        context?.source?.let { work.entities[it]?.cardId }), history())
            } finally {
                work.onCardChanged = null
            }
        }
        val state = work.freeze()
        commit?.invoke(state)
        return ResolutionResult.Completed(state, history())
    }

    private fun skipPassiveTask(task: Task): Boolean {
        if (!options.skipUnsupported) return false
        val passive = when (task) {
            is Task.Invoke -> task.ability.definition.kind in setOf(AbilityKindEnum.TRIGGER, AbilityKindEnum.DEATHRATTLE, AbilityKindEnum.REPLACEMENT)
            is Task.Run -> task.context.event != null
            is Task.DamageRangeHit -> task.context.event != null
            is Task.RecruitNext -> task.context.event != null
            is Task.SummonRandomNext -> task.context.event != null
            is Task.PlayBloodGem -> task.context.event != null
            is Task.ForcedAttack -> task.context.event != null
            is Task.CombatDamage -> task.passive
            is Task.RepeatDamage -> task.context.event != null
            is Task.Reborn, is Task.Dispatch -> true
            else -> false
        }
        if (!passive) return false
        tasks.removeFirst()
        if (task is Task.Dispatch) eventSources.remove(task.event.order)
        operation++
        return true
    }

    override fun resume(input: ResolutionInput, budget: SimulationBudget): ResolutionResult {
        val key = when (input) {
            is ResolutionInput.Choice -> input.key
            is ResolutionInput.Random -> input.key
            is ResolutionInput.Information -> input.key
        }
        require(key == expected) { "续算输入不属于当前等待点：$key" }
        val checkpoint = forkMachine(null)
        try {
            when (input) {
                is ResolutionInput.Choice -> choiceAnswers[key] = input.optionId
                is ResolutionInput.Random -> randomAnswers[key] = input.outcomeIndex
                is ResolutionInput.Information -> applyInformation(key, input.values)
            }
        } catch (unsupported: UnsupportedCardRule) {
            restore(checkpoint)
            expected = null
            return ResolutionResult.Unsupported(unsupported.issue, history())
        } catch (unsupported: UnsupportedMechanic) {
            restore(checkpoint)
            expected = null
            return ResolutionResult.Unsupported(
                SimulationIssue("INFORMATION_UNSUPPORTED", unsupported.feature,
                    context?.source?.let { work.entities[it]?.cardId }), history())
        }
        expected = null
        return run(budget)
    }

    private fun applyInformation(key: String, values: Map<String, String>) {
        if (key.startsWith(TavernRefresh.requestPrefix) || key.startsWith(TavernRefresh.addPrefix) ||
            key.startsWith(TavernTransform.requestPrefix) || key.startsWith(TavernTimewarp.majorOfferPrefix) ||
            key.startsWith(TavernTrinkets.shopPrefix)) {
            offerInformation[key] = values.toMap()
            return
        }
        val value = values[key] ?: values["value"] ?: values.values.singleOrNull()
            ?: throw IllegalArgumentException("信息输入必须提供请求键对应的值：$key")
        val pending = pendingIdentity
        if (pending != null && (key == ResolutionQuery.attributeKey(pending.ref, "SILENCED") || key.startsWith("event-silenced:"))) {
            val silenced = value.toIntOrNull()
            if (silenced == null || silenced !in 0..1) throw UnsupportedMechanic("卡牌沉默状态必须为 0 或 1：$value")
        }
        val attribute = work.entities.values.firstNotNullOfOrNull { entity ->
            val prefix = "entity:${entity.ref}:"
            if (key.startsWith(prefix)) entity.ref to key.removePrefix(prefix) else null
        }
        if (attribute != null) {
            if (attribute.second == "COMBO_ACTIVE" && value !in setOf("0", "1"))
                throw UnsupportedMechanic("连击状态必须为 0 或 1：$value")
            val entity = work.entity(attribute.first)
            val knownAbsent = attribute.second !in entity.tags && value.toIntOrNull() == 0
            work.replace(entity.copy(tags = entity.tags + (attribute.second to value),
                unknownKeywordOrigins = if (knownAbsent) entity.unknownKeywordOrigins - attribute.second else entity.unknownKeywordOrigins),
                refreshReadiness = false)
        } else if (key.startsWith(BattlecryAuras.floorPrefix)) {
            BattlecryAuras.restoreFloor(work, key, value)
        } else if (key == "currentPlayerId") {
            val player = value.toIntOrNull()
            if (player == null || work.entities.values.none { it.tags["CARDTYPE"] == "PLAYER" && it.tags["PLAYER_ID"]?.toIntOrNull() == player })
                throw UnsupportedMechanic("当前回合玩家必须是已知玩家")
            work.currentPlayerId = player
        } else if (key.startsWith("armor-history:")) {
            val gainsOnly = key.startsWith("armor-history:gain:")
            val owner = work.entities.values.single { key == ResolutionQuery.armorHistoryKey(it.ref, gainsOnly) && it.tags["CARDTYPE"] == "PLAYER" }
            val answer = value.toBooleanStrictOrNull() ?: throw UnsupportedMechanic("回合内护甲变化信息必须为 true 或 false")
            val history = owner.turnState
            val restored = if (gainsOnly) history.copy(heroGainedArmor = answer, heroArmorChanged = if (answer) true else history.heroArmorChanged)
                else history.copy(heroArmorChanged = answer, heroGainedArmor = if (answer) history.heroGainedArmor else false)
            work.replace(owner.copy(turnState = restored), refreshReadiness = false)
        } else if (key.startsWith("attack-entry:")) {
            val entity = work.entities.values.single { key == AttackReadiness.informationKey(it) }
            val restricted = value.toBooleanStrictOrNull()
                ?: throw UnsupportedMechanic("入场攻击限制信息必须为 true 或 false")
            work.replace(entity.copy(turnState = entity.turnState.copy(attackEntryRestricted = restricted)), refreshReadiness = false)
        } else if (key.startsWith("races:")) {
            val entity = work.entities.values.singleOrNull { key == ResolutionQuery.racesKey(it.ref) }
            val races = if (value.isBlank()) emptySet() else value.split(',').map { token ->
                val race = CardRaceEnum.fromTag(token.trim())
                if (race in setOf(CardRaceEnum.INVALID, CardRaceEnum.BLANK, CardRaceEnum.UNKNOWN))
                    throw UnsupportedMechanic("种族信息必须使用有效的种族名称：$token")
                race
            }.toSet()
            if (entity != null) work.replace(entity.copy(races = races), refreshReadiness = false)
            else information[key] = races.joinToString(",") { it.name }
        } else if (key.startsWith("memory:")) {
            val pieces = key.split(":", limit = 3)
            val id = pieces[1].toLong()
            val owner = work.entities.values.singleOrNull { entity -> entity.abilities.any { it.id == id } }
            if (owner != null) work.replace(owner.copy(abilities = owner.abilities.map {
                if (it.id == id) it.copy(memory = it.memory + (pieces[2] to value.toInt())) else it
            }), refreshReadiness = false) else {
                val retired = requireNotNull(retiredAbilities[id]
                    ?: tasks.filterIsInstance<Task.Invoke>().firstOrNull { it.ability.id == id }?.ability
                    ?: eventSources.values.asSequence().flatten().flatMap { it.abilities.asSequence() }.firstOrNull { it.id == id }) {
                    "待续算的能力实例不存在：$id"
                }
                retiredAbilities[id] = retired.copy(memory = retired.memory + (pieces[2] to value.toInt()))
            }
        } else if (key.startsWith("card:")) {
            val entity = work.entities.values.single { key == "card:${it.ref}" }
            val definition = rules[value] ?: throw UnsupportedMechanic("未知卡牌没有注册规则：$value")
            if (!options.skipUnsupported && entity.cardId != value)
                unsupportedCardIssue(value, entity.ref, rules)?.let { throw UnsupportedCardRule(it) }
            pendingIdentity = PendingIdentity(entity.ref, value, definition)
        } else information[key] = value
    }

    private fun completeIdentity(pending: PendingIdentity) {
        val entity = work.entity(pending.ref)
        val currentKey = ResolutionQuery.attributeKey(entity.ref, "SILENCED")
        val receivers = linkedMapOf(currentKey to entity)
        for ((order, sources) in eventSources) sources.firstOrNull { it.ref == entity.ref }?.let {
            receivers["event-silenced:$order:${entity.ref}"] = it
        }
        val silence = receivers.mapValues { (key, receiver) ->
            if (pending.definition.abilities.isEmpty() || receiver.abilities.any { it.origin == AbilityOriginEnum.INTRINSIC }) null
            else {
                val value = receiver.tags["SILENCED"] ?: information[key]
                    ?: throw RequiredInformation(key, "恢复实体 ${entity.ref} 的固有能力需要该状态的沉默信息")
                val silenced = value.toIntOrNull()
                if (silenced == null || silenced !in 0..1) throw UnsupportedMechanic("卡牌沉默状态必须为 0 或 1：$value")
                silenced
            }
        }
        val abilities = work.instantiate(entity.ref, pending.definition.abilities).map { it.copy(memory = emptyMap()) }
        fun reveal(receiver: SimEntity, key: String): SimEntity {
            val silenced = silence.getValue(key)
            val tags = if (silenced != null && "SILENCED" !in receiver.tags)
                receiver.tags + ("SILENCED" to silenced.toString()) else receiver.tags
            return receiver.copy(cardId = pending.cardId, tags = tags, abilities = receiver.abilities +
                if (receiver.abilities.none { it.origin == AbilityOriginEnum.INTRINSIC })
                    abilities.map { it.copy(enabled = silenced == 0) } else emptyList())
        }
        work.replace(reveal(entity, currentKey), refreshReadiness = false)
        for ((order, sources) in eventSources.toMap()) eventSources[order] = sources.map {
            if (it.ref == entity.ref) reveal(it, "event-silenced:$order:${entity.ref}") else it
        }
    }

    override fun fork(): ResolutionContinuation = forkMachine(null)

    private fun forkMachine(onCompleted: ((SimulationState) -> Unit)?): ResolutionMachine =
        ResolutionMachine(work.freeze(), rules, options, onCompleted).also {
            it.tasks.addAll(tasks); it.events.addAll(events); it.trace.addAll(trace); it.eventSources.putAll(eventSources); it.retiredAbilities.putAll(retiredAbilities)
            it.armorLostToHeroDamage.putAll(armorLostToHeroDamage)
            it.lethalSources.putAll(lethalSources)
            it.deathKillers.putAll(deathKillers)
            it.information.putAll(information); it.randomAnswers.putAll(randomAnswers); it.choiceAnswers.putAll(choiceAnswers)
            it.offerInformation.putAll(offerInformation)
            it.destroyed.addAll(destroyed); it.operation = operation; it.eventOrder = eventOrder; it.deathCount = deathCount
            it.tavernDeathsByAbility.putAll(tavernDeathsByAbility)
            it.tavernMinionDeaths.addAll(tavernMinionDeaths)
            it.resolvingDeaths = resolvingDeaths
            it.heroPowerUserId = heroPowerUserId
            it.recruitChoice = recruitChoice
            it.queryIndex = queryIndex; it.expected = expected; it.context = context; it.pendingIdentity = pendingIdentity
        }

    private fun restore(saved: ResolutionMachine) {
        work = ResolutionState(saved.work.freeze(), rules, options.skipUnsupported)
        tasks.clear(); tasks.addAll(saved.tasks)
        events.clear(); events.addAll(saved.events)
        armorLostToHeroDamage.clear()
        armorLostToHeroDamage.putAll(saved.armorLostToHeroDamage)
        lethalSources.clear()
        lethalSources.putAll(saved.lethalSources)
        deathKillers.clear()
        deathKillers.putAll(saved.deathKillers)
        eventSources.clear(); eventSources.putAll(saved.eventSources)
        retiredAbilities.clear(); retiredAbilities.putAll(saved.retiredAbilities)
        tavernDeathsByAbility.clear()
        tavernDeathsByAbility.putAll(saved.tavernDeathsByAbility)
        tavernMinionDeaths.clear()
        tavernMinionDeaths.addAll(saved.tavernMinionDeaths)
        trace.clear(); trace.addAll(saved.trace)
        destroyed.clear(); destroyed.addAll(saved.destroyed)
        operation = saved.operation; eventOrder = saved.eventOrder; queryIndex = saved.queryIndex; deathCount = saved.deathCount
        resolvingDeaths = saved.resolvingDeaths
        heroPowerUserId = saved.heroPowerUserId
        recruitChoice = saved.recruitChoice
        context = saved.context
        pendingIdentity = saved.pendingIdentity
    }

    private fun history() = ResolutionTrace(trace)

    private fun execute(task: Task) {
        when (task) {
            is Task.Start -> beginAction(task.action)
            is Task.TavernAttack -> {
                context = null
                task.combat.advance(this) { next ->
                    tasks.addFirst(Task.TavernAttack(next))
                    tasks.addFirst(Task.DeathCheckpoint)
                }
            }
            is Task.TavernOpening -> {
                val remaining = task.sources.mapNotNull { initial ->
                    val source = work.entities[initial.ref] ?: return@mapNotNull null
                    if (source.zone != "PLAY" || source.controllerId != initial.controllerId ||
                        source.enteredOrder != initial.enteredOrder || (source.number("DORMANT") ?: 0) > 0) return@mapNotNull null
                    val abilities = source.abilities.filter { ability -> ability.enabled && initial.abilities.any { it.id == ability.id } }
                    if (abilities.isEmpty()) null else source.copy(abilities = abilities)
                }
                if (remaining.isEmpty()) return
                val sides = remaining.groupBy { controller(it.ref) }
                val source = sides.values.singleOrNull()?.first() ?: run {
                    val candidates = sides.entries.joinToString { (player, sources) -> "$player (${sources.first().cardId})" }
                    val answer = currentEffectInformation("tavern-opening", "需要双方开场效果的下一个触发玩家编号：$candidates")
                    sides[answer.toIntOrNull()]?.first() ?: throw UnsupportedMechanic("战斗开始触发玩家必须属于当前候选：$candidates")
                }
                enqueueTavernOpeners(remaining.filter { it.ref != source.ref })
                emit(EventKindEnum.TAVERN_COMBAT_STARTED, source.ref, source.ref, sources = listOf(source))
                tasks.addFirst(Task.DeathCheckpoint)
            }
            is Task.StartRootPlay -> beginAction(
                SimulationAction.PlayCard(task.source, position = task.position),
                task.targets, task.magneticTarget
            )

            Task.StartEndTurn -> {
                val player = work.currentPlayerId ?: throw RequiredInformation("currentPlayerId", "当前回合玩家未知")
                beginAction(SimulationAction.EndTurn(player))
            }
            is Task.ApplyOverload -> {
                val player = work.freeze().player(task.playerId)
                    ?: throw RequiredInformation("player:${task.playerId}", "缺少过载所属玩家")
                work.set(player.ref, "OVERLOAD_OWED", Math.addExact(number(player.ref, "OVERLOAD_OWED"), task.amount))
                record("过载：${task.amount}", AbilityContext(work.freeze(), task.source, task.playerId))
            }

            is Task.Run -> {
                if (task.remaining > 1) {
                    tasks.addFirst(task.copy(remaining = task.remaining - 1))
                    tasks.addFirst(Task.Checkpoint)
                }
                context = task.context; EffectExecutor(this).execute(task.effect, task.context)
            }
            is Task.DamageRangeHit -> {
                context = task.context
                if (work.entities[task.target]?.zone == "PLAY") {
                    val amount = rollDamage(task.effect.minimum, task.effect.maximum)
                    EffectExecutor(this).damage(listOf(task.target), amount, task.effect.kind, task.context)
                }
            }
            is Task.SummonRandomNext -> {
                context = task.context
                EffectExecutor(this).summonRandomMinion(task.effect, task.context, task.previous)
            }
            is Task.RecruitNext -> {
                context = task.context
                EffectExecutor(this).recruitMinion(task.effect, task.context, task.previous)
            }
            Task.FinishDamageRange -> settle()

            is Task.Invoke -> {
                if (task.extraInvocations > 0) tasks.addFirst(task.copy(extraInvocations = task.extraInvocations - 1))
                invoke(task.ability, task.context)
            }

            is Task.Dispatch -> dispatch(task.event)
            is Task.FinishTavernDeathrattle -> {
                val ref = task.source.entity.ref
                emit(EventKindEnum.TAVERN_DEATHRATTLE_RESOLVED, ref, ref, lastKnown = task.source)
                tasks.addFirst(Task.Checkpoint)
            }
            is Task.AdvanceDeity -> {
                if (TavernDeity.advance(this, work.entity(task.sigil), task.death)) settle()
            }
            is Task.PlayBloodGem -> {
                val recipient = work.entities[task.target] ?: return
                if (recipient.zone != "PLAY" || recipient.tags["CARDTYPE"] != "MINION") return
                val player = work.freeze().player(task.context.controllerId)
                    ?: throw RequiredInformation("player:${task.context.controllerId}", "使用鲜血宝石需要招募玩家")
                val stats = TavernBloodGems.modifiers(this, player)
                EffectExecutor(this).enchant(recipient.ref, EnchantmentDefinition("BG20_GEMe2", stats), task.context.source)
                emit(EventKindEnum.BLOOD_GEM_PLAYED, task.context.source, recipient.ref)
                if (task.remaining > 1) tasks.addFirst(task.copy(remaining = task.remaining - 1))
                tasks.addFirst(Task.Checkpoint)
            }
            is Task.ReceivePurchase -> {
                TavernShop.receive(this, task.buyer, task.product, task.paid)
                tasks.addFirst(Task.Checkpoint)
            }
            is Task.CheckUnlockedMinions -> for (ref in task.cards) {
                if (work.entities[ref]?.zone == "HAND") TavernTriples.gained(this, ref)
            }
            Task.Checkpoint -> settle()
            Task.DeathCheckpoint -> settle(forceDeaths = true)
            Task.FinishSpellTriggers -> settle()
            Task.FinishDeaths -> resolvingDeaths = false
            is Task.Reborn -> {
                val last = task.lastKnown
                context = AbilityContext(work.freeze(), last.entity.ref, requireNotNull(last.controllerId), lastKnown = last)
                EffectExecutor(this).reborn(last, task.position)
                tasks.addFirst(Task.Checkpoint)
            }
            is Task.EchoCopy -> EffectExecutor(this).addEchoCopy(task.cardId, task.context)
            is Task.FinishCard -> {
                val card = work.entity(task.played.ref)
                if (SecretZone.isSecret(card, rules) && SecretZone.hasRoom(this, card))
                    SecretZone.set(this, card)
                else if (card.tags["CARDTYPE"] in setOf("SPELL", "BATTLEGROUND_SPELL")) work.set(task.played.ref, "ZONE", "GRAVEYARD")
                task.player?.let { player ->
                    if (work.recruit != null) {
                        if (card.tags["CARDTYPE"] in setOf("SPELL", "BATTLEGROUND_SPELL"))
                            finishRecruitSpell(card, player, task.spellTarget)
                        TavernRecruit.count(work, player, "NUM_OPTIONS_PLAYED_THIS_TURN")
                        if (card.zone == "PLAY" && card.tags["CARDTYPE"] == "MINION") {
                            work.set(card.ref, "NUM_TURNS_IN_PLAY", 3)
                            work.set(card.ref, "EXHAUSTED", 0)
                        }
                    }
                    work.set(player, "COMBO_ACTIVE", 1)
                }
                val played = task.played
                emit(EventKindEnum.CARD_RESOLVED, played.ref, played.ref,
                    lastKnown = LastKnownEntity(played, played.position, played.controllerId),
                    sources = survivingSources(task.sources), spellTarget = task.spellTarget, tavernSpell = task.tavernSpell)
                tasks.addFirst(Task.Checkpoint)
            }
            Task.CheckDeferredHeroDeaths -> settle()
            is Task.FinishAutomaticSpell -> {
                val card = work.entity(task.ref)
                if (task.setSecret && SecretZone.hasRoom(this, card)) SecretZone.set(this, card)
                else work.set(task.ref, "ZONE", "GRAVEYARD")
                if (task.castInRecruit) {
                    val player = work.freeze().player(task.controllerId)
                        ?: throw RequiredInformation("player:${task.controllerId}", "缺少招募玩家")
                    finishRecruitSpell(card, player.ref, task.target)
                    tasks.addFirst(Task.Checkpoint)
                } else if (work.isTavernPlayer(task.controllerId) && TavernBloodGems.tavernSpellDbfId(card, rules) != null) {
                    TavernSpellGrowth.record(this, task.controllerId)
                }
                if (task.drawReplacement) pushProgram(EffectProgram(listOf(Effect.Draw())), AbilityContext(work.freeze(), task.ref, task.controllerId))
            }
            is Task.FinishTrade -> {
                val card = task.card
                val sources = work.entities.values.map { if (it.ref == card.ref) card else it }
                emit(EventKindEnum.TRADED, card.ref, card.ref, lastKnown = LastKnownEntity(card, card.position, card.controllerId),
                    sources = sources)
                tasks.addFirst(Task.Checkpoint)
            }
            is Task.FinishSecret -> SecretZone.finish(this, task.ref)
            is Task.FinishPower -> {
                val card = work.entity(task.ref)
                val userId = heroPowerUserId
                if (userId != null) {
                    val owner = work.freeze().player(userId)?.ref
                    if (work.recruit != null && owner != null) {
                        TavernRecruit.count(work, owner, "HEROPOWER_ACTIVATIONS_THIS_TURN")
                        TavernRecruit.count(work, owner, "NUM_TIMES_HERO_POWER_USED_THIS_GAME")
                        val limit = rules.find(card.cardId)?.baseTags?.get("HERO_POWER_USES_PER_TURN")?.toInt() ?: 1
                        val exhausted = limit == 1 || number(task.ref, "HEROPOWER_ACTIVATIONS_THIS_TURN") >= limit
                        work.set(task.ref, "EXHAUSTED", if (exhausted) 1 else 0)
                        TavernRecruit.count(work, owner, "NUM_OPTIONS_PLAYED_THIS_TURN")
                    }
                    emit(
                        EventKindEnum.HERO_POWER_RESOLVED, task.ref, owner,
                        sources = survivingSources(task.sources)
                    )
                    tasks.addFirst(Task.FinishHeroPowerTriggers)
                } else if (card.tags["CARDTYPE"] == "LOCATION") {
                    work.set(task.ref, "DAMAGE", number(task.ref, "DAMAGE") + 1)
                    work.set(task.ref, "LOCATION_ACTION_COOLDOWN", 1)
                    work.replace(work.entity(task.ref).copy(turnState = card.turnState.copy(locationRefreshesRemaining = 2)))
                }
                tasks.addFirst(Task.Checkpoint)
            }
            Task.FinishRecruit -> if (work.step != "FINAL_GAMEOVER") {
                TavernStoneSlab.expire(work)
                TavernSpellcraft.expire(this)
                BattlecryAuras.finishRecruit(this)
                TurnLifecycle(this).step("MAIN_CLEANUP", "MAIN_NEXT")
            }
            is Task.FinishTurn -> {
                if (work.step == "FINAL_GAMEOVER") return
                TurnLifecycle(this).cleanup(task.playerId)
                tasks.addFirst(if (options.turnTransition == TurnTransitionModeEnum.NEXT_TURN)
                    Task.SwitchTurn(task.playerId) else Task.StopTurn)
                tasks.addFirst(Task.Checkpoint)
            }
            Task.FinishGame -> TurnLifecycle(this).step("FINAL_GAMEOVER", "FINAL_GAMEOVER")
            Task.FinishHeroPowerTriggers -> settle()
            is Task.SwitchTurn -> {
                if (work.step == "FINAL_GAMEOVER") return
                val incoming = TurnLifecycle(this).switchPlayer(task.outgoingPlayerId)
                context = turnContext(incoming)
                tasks.addFirst(Task.ReadyTurn(incoming))
                tasks.addFirst(Task.Checkpoint)
            }
            is Task.ReadyTurn -> {
                if (work.step == "FINAL_GAMEOVER") return
                TurnLifecycle(this).ready(task.playerId)
                tasks.addFirst(Task.StartTurnTriggers(task.playerId))
                tasks.addFirst(Task.Checkpoint)
            }
            is Task.StartTurnTriggers -> {
                if (work.step == "FINAL_GAMEOVER") return
                TurnLifecycle(this).step("MAIN_START_TRIGGERS", "MAIN_START")
                context = turnContext(task.playerId)
                emit(EventKindEnum.TURN_STARTED, context!!.source, null)
                tasks.addFirst(Task.DrawTurn(task.playerId))
                tasks.addFirst(Task.Checkpoint)
            }
            is Task.DrawTurn -> {
                if (work.step == "FINAL_GAMEOVER") return
                TurnLifecycle(this).step("MAIN_START", "MAIN_ACTION")
                context = turnContext(task.playerId)
                tasks.addFirst(Task.ReachAction)
                pushProgram(EffectProgram(listOf(Effect.Draw())), context!!)
            }
            Task.ReachAction -> {
                if (work.step != "FINAL_GAMEOVER") TurnLifecycle(this).step("MAIN_ACTION", "MAIN_END")
            }
            Task.StopTurn -> {
                if (work.step != "FINAL_GAMEOVER") TurnLifecycle(this).step("MAIN_END", "MAIN_NEXT")
            }
            is Task.FinishAttackPreparation -> {
                EffectExecutor(this).finishCombatPreparation(task.attacker)
                settle(forceDeaths = true)
            }
            is Task.CombatDamage -> {
                context = AbilityContext(work.freeze(), task.attacker.ref, controller(task.attacker.ref))
                EffectExecutor(this).combatDamage(task.attacker, task.target, task.forced)
                val attack = events.lastOrNull()
                if (attack?.kind == EventKindEnum.ATTACKED && hasAfterAttackSecret(attack)) {
                    tasks.addFirst(Task.FinishCombatDamage)
                    settle()
                }
            }
            Task.FinishCombatDamage -> settle()
            is Task.ForcedAttack -> {
                context = task.context
                if (work.entity(task.attacker).zone != "PLAY") return
                val remaining = task.targets.filter { work.entities[it]?.zone == "PLAY" && it != task.attacker }
                if (remaining.isEmpty()) return
                val target = if (task.randomOrder) selectRandom(remaining, 1, true).single() else remaining.first()
                tasks.addFirst(Task.ForcedAttack(task.context, task.attacker, remaining - target, task.randomOrder))
                tasks.addFirst(Task.DeathCheckpoint)
                EffectExecutor(this).combat(task.attacker, target, true)
            }
            is Task.RepeatDamage -> {
                if (deathsSoFar() > task.initialDeaths) return
                val targets = query(task.context).select(task.effect.targets).filter { work.entities[it]?.zone == "PLAY" }
                if (targets.isEmpty()) return
                tasks.addFirst(task)
                tasks.addFirst(Task.DeathCheckpoint)
                EffectExecutor(this).damage(targets, query(task.context).value(task.effect.amount),
                    task.effect.kind, task.context)
            }
        }
    }

    private fun beginAction(incoming: SimulationAction, rootTargets: List<Int>? = null, rootMagneticTarget: SimEntityRef? = null) {
        val timewarp = work.recruit?.timewarpOffer
        if (timewarp != null) {
            if (timewarp.status == ChoiceStatusEnum.COMPLETED) TavernTimewarp.nextObservation(timewarp)
            val selection = (incoming as? SimulationAction.Recruit)?.action as? GameAction.Choose
                ?: throw UnsupportedMechanic("时空扭曲酒馆需要选择商品或离开")
            TavernTimewarp.choose(this, timewarp, selection)
            if (TavernTimewarp.advanceOffer(this, timewarp, selection.entityIds.single()))
                tasks.addLast(Task.Start(SimulationAction.EndRecruit(timewarp.playerId)))
            return
        }
        if (incoming is SimulationAction.NextRecruit) {
            TavernNextRecruit.prepare(this, incoming.combat, incoming.lastOpponent, incoming.startingGold, incoming.nextOpponentId)
            return
        }
        if (incoming is SimulationAction.SettleTavernCombat) {
            TavernCombat.settle(this, incoming.damageCap)
            tasks.addFirst(Task.DeathCheckpoint)
            return
        }
        if (incoming is SimulationAction.TavernCombat) {
            tasks.addFirst(Task.TavernAttack(TavernCombat.start(this, incoming)))
            tasks.addFirst(Task.Checkpoint)
            return
        }
        if (incoming is SimulationAction.StartRecruit) {
            val recruit = work.recruit
            val opening = work.step == "MAIN_READY" && work.turn == 1
            if ((!opening && work.step != "MAIN_START_TRIGGERS") || recruit == null || recruit.playerId != incoming.playerId ||
                work.currentPlayerId != incoming.playerId || recruit.trinketOffer != null || recruit.actions != null)
                throw UnsupportedMechanic("开始招募需要尚未结算开始效果的完整招募状态")
            if (opening) {
                val owner = requireNotNull(work.freeze().player(recruit.playerId))
                if (TavernTimewarp.openFirstTurn(this, recruit, owner)) {
                    TurnLifecycle(this).step("MAIN_ACTION", "MAIN_END")
                    return
                }
                TavernRefresh.startRecruit(this, recruit, owner.ref)
                TurnLifecycle(this).step("MAIN_START_TRIGGERS", "MAIN_START")
            }
            EffectExecutor(this).expireTurn(EffectDurationEnum.UNTIL_NEXT_RECRUIT)
            context = turnContext(incoming.playerId)
            TavernShop.payScheduledGold(this, work.entity(context!!.source))
            emit(EventKindEnum.TURN_STARTED, context!!.source, null)
            tasks.addFirst(Task.ReachAction)
            tasks.addFirst(Task.Checkpoint)
            return
        }
        val shopping = work.recruit
        if (shopping?.trinketOffer?.status == ChoiceStatusEnum.OFFERED) {
            val trinketChoice = (incoming as? SimulationAction.Recruit)?.action as? GameAction.Choose
                ?: throw UnsupportedMechanic("当前招募需要先完成饰品购买选择")
            TavernTrinkets.choose(this, shopping, trinketChoice)
            tasks.addFirst(Task.Checkpoint)
            return
        }
        if (work.step != "MAIN_ACTION") throw UnsupportedMechanic("当前回合模型已到达行动边界：${work.step}")
        val recruit = work.recruit
        var targets = rootTargets
        var expectedMagneticTarget = rootMagneticTarget
        val action = if (incoming is SimulationAction.EndRecruit) {
            if (recruit == null || recruit.playerId != incoming.playerId) throw UnsupportedMechanic("结束招募的玩家与当前招募分支不符")
            work.recruit = recruit.copy(actions = null)
            SimulationAction.EndTurn(incoming.playerId)
        } else if (recruit == null) incoming else {
            val move = (incoming as? SimulationAction.Recruit)?.action
                ?: throw UnsupportedMechanic("招募模拟需要使用招募动作")
            if (work.currentPlayerId != recruit.playerId ||
                !TavernRecruit.authorized(move, TavernRecruit.candidates(work.freeze(), rules, options.skipUnsupported)))
                throw UnsupportedMechanic("当前招募快照未提供该动作或目标")
            val branch = recruit.copy(actions = null)
            work.recruit = branch
            if (TavernShop.supports(move)) {
                TavernShop.resolve(this, move, branch)
                work.freeze().player(branch.playerId)?.let { TavernRecruit.count(work, it.ref, "NUM_OPTIONS_PLAYED_THIS_TURN") }
                tasks.addFirst(Task.Checkpoint)
                return
            }
            when (move) {
                is GameAction.PlayCard -> {
                    targets = move.targetEntityIds
                    expectedMagneticTarget = move.magneticTargetEntityId?.let(recruit::reference)
                    move.choiceEntityId?.let { choice ->
                        val index = recruit.choiceBranches[move.entityId]?.get(choice) ?: -1
                        if (index < 0) throw UnsupportedMechanic("当前招募快照未提供该抉择分支")
                        val ref = recruit.reference(move.entityId)
                        val effect = work.entity(ref).abilities.flatMap { it.definition.program.effects }
                            .filterIsInstance<Effect.Choose>().single()
                        recruitChoice = Triple(ref, effect.key, index)
                    }
                    SimulationAction.PlayCard(recruit.reference(move.entityId), position = move.position)
                }
                is GameAction.MoveMinion -> {
                    TavernRecruit.move(work, move, recruit)
                    tasks.addFirst(Task.Checkpoint)
                    return
                }
                is GameAction.UsePower -> {
                    val entity = work.entity(recruit.reference(move.entityId))
                    SimulationAction.UsePower(entity.ref, rootSelections(entity, setOf(AbilityKindEnum.ACTIVATED),
                        listOfNotNull(move.targetEntityId), recruit::reference))
                }
                else -> throw UnsupportedMechanic("酒馆动作尚未实现：$move")
            }
        }
        val tradeAuthorized = action is SimulationAction.Trade && action.entity in work.authorizedTrades
        work.authorizedTrades = emptyList()
        val executor = EffectExecutor(this)
        when (action) {
            is SimulationAction.NextRecruit, is SimulationAction.TavernCombat, is SimulationAction.SettleTavernCombat,
            is SimulationAction.Recruit, is SimulationAction.StartRecruit, is SimulationAction.EndRecruit ->
                throw UnsupportedMechanic("酒馆动作需要招募快照")
            is SimulationAction.Trade -> {
                if (!tradeAuthorized) throw UnsupportedMechanic("当前客户端选项未授权该手牌交易")
                val entity = work.entity(action.entity)
                val owner = controller(action.entity)
                if (owner != work.currentPlayerId || entity.zone != "HAND" || entity.number("TRADEABLE") != 1)
                    throw UnsupportedMechanic("交易来源须为当前玩家的可交易手牌")
                val rule = rules.find(entity.cardId) ?: throw UnsupportedMechanic("交易来源缺少卡牌规则")
                if (rule.unsupportedFeatures.isNotEmpty()) throw UnsupportedMechanic(rule.unsupportedFeatures.joinToString("；"))
                context = AbilityContext(work.freeze(), entity.ref, owner)
                executor.trade(entity, tradeCost(entity, rule), context!!)
                tasks.addFirst(Task.FinishTrade(entity))
                tasks.addFirst(Task.Checkpoint)
                record("交易卡牌 ${entity.cardId}")
            }
            is SimulationAction.PlayCard -> {
                val entity = work.entity(action.entity)
                val player = controller(entity.ref)
                if (player != work.currentPlayerId || entity.zone != "HAND") throw UnsupportedMechanic("出牌来源不在当前玩家手牌")
                val definition = rules.find(entity.cardId)
                if (definition == null) {
                    if (rootTargets != null) unsupportedRootAction("动作卡牌缺少规则：${entity.cardId}")
                    throw UnsupportedMechanic("卡牌未注册：${entity.cardId}")
                }
                if (definition.unsupportedFeatures.isNotEmpty()) throw UnsupportedMechanic(definition.unsupportedFeatures.joinToString("；"))
                if (SecretZone.isSecret(entity, rules) && !SecretZone.hasRoom(this, entity))
                    throw UnsupportedMechanic("己方已挂置相同奥秘或五个奥秘栏位已满")
                if (definition.baseTags["LITERALLY_UNPLAYABLE"] == "1") throw UnsupportedMechanic("手牌标记为无法使用")
                val beforePlay = work.freeze()
                val magneticTarget = action.position?.let { MagneticPlay.targets(beforePlay, entity, definition)[it] }
                if (expectedMagneticTarget != null && magneticTarget != expectedMagneticTarget)
                    throw UnsupportedMechanic("磁力合体目标与出牌位置不符")
                if (definition.requiresBoardSpace && magneticTarget == null && beforePlay.boardSize(player) >= 7)
                    throw UnsupportedMechanic("打出此牌需要己方战场有空位")
                val owner = beforePlay.player(player)
                val kinds = playAbilityKinds(entity, owner, beforePlay.entities.values)
                val selections = targets?.let { ids ->
                    if (recruit == null) rootSelections(entity, kinds, ids)
                    else rootSelections(entity, kinds, ids, recruit::reference)
                } ?: action.selections
                context = validateSelections(
                    entity,
                    kinds,
                    AbilityContext(beforePlay, entity.ref, player, selections.targets),
                    pendingCostOf = entity.ref.takeIf { recruit == null }
                )
                val sources = work.entities.values.toList()
                val type = entity.tags["CARDTYPE"]
                val tavernSpellId = TavernBloodGems.tavernSpellDbfId(entity, rules)?.takeIf { recruit != null && type in setOf("SPELL", "BATTLEGROUND_SPELL") }
                val spellTarget = if (type in setOf("SPELL", "BATTLEGROUND_SPELL")) entity.targetSpecs(kinds)
                    .firstNotNullOfOrNull { spec -> selections.targets[spec.key]?.firstOrNull() } else null
                val resolved = SimulationEvent(EventKindEnum.CARD_RESOLVED, entity.ref, entity.ref,
                    spellTarget = spellTarget, tavernSpell = tavernSpellId != null)
                val eligible = responders(resolved, sources).map { it.first.id }.toSet()
                val afterSources = sources.mapNotNull { source ->
                    val abilities = source.abilities.filter { it.id in eligible }
                    if (abilities.isEmpty()) null else source.copy(abilities = abilities)
                }
                val manaCost = if (recruit == null) number(entity.ref, "COST") else null
                if (manaCost != null) {
                    executor.spendMana(player, manaCost)
                    if (owner != null) executor.consumeCardCostUses(owner, entity.ref)
                    owner?.number("NUM_CARDS_PLAYED_THIS_TURN")?.let { count ->
                        if (owner.number("COMBO_ACTIVE") == null) work.set(owner.ref, "COMBO_ACTIVE", if (count > 0) 1 else 0)
                        work.set(owner.ref, "NUM_CARDS_PLAYED_THIS_TURN", Math.addExact(count, 1))
                    }
                } else if (owner != null) {
                    TavernRecruit.count(work, owner.ref, "NUM_CARDS_PLAYED_THIS_TURN")
                    if (entity.tags["CARDTYPE"] == "MINION") {
                        TavernRecruit.count(work, owner.ref, "NUM_MINIONS_PLAYED_THIS_TURN")
                        val races = entity.races ?: definition.baseRaces
                        if (owner.number("2878") != null && races != null && ResolutionQuery.includesRace(races, CardRaceEnum.ELEMENTAL)) {
                            TavernRecruit.count(work, owner.ref, "2878")
                        }
                    }
                }
                when (type) {
                    "MINION", "LOCATION" -> {
                        if (magneticTarget == null) executor.place(entity, player, action.position, type == "MINION")
                        else MagneticPlay.attach(this, entity, magneticTarget)
                        if (recruit != null) TavernTriples.reward(this, entity.ref)
                        else if (type == "MINION") executor.addSizeForms(entity, definition, context!!)
                    }
                    "SPELL", "BATTLEGROUND_SPELL" -> {
                        if (recruit == null && type == "BATTLEGROUND_SPELL") throw UnsupportedMechanic("酒馆法术需要招募快照")
                        if (recruit == null) work.set(entity.ref, "ZONE", "SETASIDE")
                        else work.replace(entity.copy(tags = entity.tags + mapOf(
                            "JUST_PLAYED" to "1", "ZONE" to "PLAY", "ZONE_POSITION" to "0")))
                        if (recruit == null && entity.number("TWINSPELL") != 0)
                            definition.twinspellCopy?.let { executor.addTwinspellCopy(it, context!!) }
                        work.compact(player, "HAND")
                    }
                    "WEAPON" -> executor.equip(entity, player)
                    else -> throw UnsupportedMechanic("当前卡牌类型尚未实现出牌：$type")
                }

                if (recruit != null && spellTarget != null) work.set(entity.ref, "CARD_TARGET", recruit.actionId(spellTarget))
                if (tavernSpellId != null && owner != null) TavernTrinkets.recordTavernSpell(this, owner, player, tavernSpellId)
                emit(EventKindEnum.CARD_PLAYED, entity.ref, entity.ref, amount = manaCost, spellTarget = spellTarget, tavernSpell = resolved.tavernSpell)
                if (recruit != null && type in setOf("SPELL", "BATTLEGROUND_SPELL"))
                    emit(EventKindEnum.TAVERN_SPELL_CAST_STARTED, entity.ref, spellTarget,
                        spellTarget = spellTarget, tavernSpell = resolved.tavernSpell)
                tasks.addFirst(Task.FinishCard(entity, owner?.ref, afterSources, resolved.tavernSpell, spellTarget))
                val echo = entity.number("ECHO") ?: definition.baseTags["ECHO"]?.toIntOrNull()
                if (recruit == null && echo != null && echo > 0)
                    tasks.addFirst(Task.EchoCopy(definition.cardId, context!!))
                val abilities = entity.abilities.filter { it.enabled && it.definition.kind in kinds }
                val extraBattlecries = if (abilities.any { it.definition.kind == AbilityKindEnum.BATTLECRY })
                    BattlecryAuras.extra(beforePlay, entity, options.skipUnsupported) else 0
                for (ability in abilities.asReversed()) tasks.addFirst(
                    Task.Invoke(
                        ability, context!!,
                        if (ability.definition.kind == AbilityKindEnum.BATTLECRY) extraBattlecries else 0
                    )
                )
                val overload = overloadAmount(entity, definition)
                if (overload > 0) tasks.addFirst(Task.ApplyOverload(entity.ref, player, overload))
                tasks.addFirst(Task.Checkpoint)
                record("打出卡牌 ${entity.cardId}")
            }
            is SimulationAction.UsePower -> {
                val entity = work.entity(action.entity)
                val player = controller(entity.ref)
                val minionActivation = recruit != null && entity.tags["CARDTYPE"] == "MINION"
                if (player != work.currentPlayerId || entity.zone != "PLAY" ||
                    !minionActivation && (entity.number("EXHAUSTED") ?: 0) > 0 || entity.tags["LOCATION_ACTION_COOLDOWN"] == "1"
                ) throw UnsupportedMechanic("技能或地标当前不可使用")
                val definition = rules.find(entity.cardId) ?: throw UnsupportedMechanic("技能未注册：${entity.cardId}")
                if (definition.unsupportedFeatures.isNotEmpty()) throw UnsupportedMechanic(definition.unsupportedFeatures.joinToString("；"))
                context = AbilityContext(work.freeze(), entity.ref, player, action.selections.targets)
                context = validateSelections(entity, setOf(AbilityKindEnum.ACTIVATED), context!!,
                    pendingCostOf = entity.ref.takeIf { recruit == null && entity.tags["CARDTYPE"] == "HERO_POWER" })
                if (minionActivation) {
                    val branch = requireNotNull(work.recruit)
                    val cost = TavernRecruit.activationCost(entity, definition) ?: throw UnsupportedMechanic("缺少随从发动费用")
                    val owner = requireNotNull(work.freeze().player(player))
                    work.recruit = branch.copy(usedMinionActivations = branch.usedMinionActivations + entity.ref)
                    TavernShop.spend(this, owner, cost)
                    TavernRecruit.count(work, owner.ref, "NUM_OPTIONS_PLAYED_THIS_TURN")
                }
                heroPowerUserId = if (entity.tags["CARDTYPE"] == "HERO_POWER") {
                    val cost = number(entity.ref, "COST")
                    if (recruit == null) executor.spendMana(player, cost)
                    else {
                        val owner = requireNotNull(work.freeze().player(player))
                        if (definition.baseTags["TAVERN_POWER_ONCE_PER_GAME"] == "1")
                            work.set(entity.ref, "TAVERN_POWER_SPENT", 1)
                        val limit = definition.baseTags["HERO_POWER_USES_PER_TURN"]?.toInt()
                        if (limit != null) {
                            val used = TavernRecruit.knownPowerUses(entity) ?: 0.takeIf {
                                owner.number("HEROPOWER_ACTIVATIONS_THIS_TURN") == 0
                            } ?: number(entity.ref, "HEROPOWER_ACTIVATIONS_THIS_TURN")
                            if (used !in 0 until limit) throw UnsupportedMechanic("英雄技能已达本回合使用次数上限或计数无效")
                            work.set(entity.ref, "HEROPOWER_ACTIVATIONS_THIS_TURN", used + 1)
                            if ("406" in entity.tags) work.set(entity.ref, "406", used + 1)
                        }
                        TavernShop.spend(this, owner, cost)
                        action.selections.targets.values.singleOrNull()?.singleOrNull()?.let {
                            work.set(entity.ref, "CARD_TARGET", recruit.actionId(it))
                        }
                    }
                    player
                } else null
                if (recruit == null) work.set(entity.ref, "EXHAUSTED", 1)
                val sources = if (heroPowerUserId != null) work.entities.values.toList() else emptyList()
                tasks.addFirst(Task.FinishPower(entity.ref, sources))
                for (ability in entity.abilities.filter { it.enabled && it.definition.kind == AbilityKindEnum.ACTIVATED }.asReversed())
                    tasks.addFirst(Task.Invoke(ability, context!!))
                val overload = overloadAmount(entity, definition)
                if (overload > 0) tasks.addFirst(Task.ApplyOverload(entity.ref, player, overload))
            }
            is SimulationAction.Attack -> {
                context = AbilityContext(work.freeze(), action.attacker, controller(action.attacker))
                tasks.addFirst(Task.Checkpoint)
                executor.combat(action.attacker, action.target, false)
            }
            is SimulationAction.EndTurn -> {
                if (work.currentPlayerId != action.playerId) throw UnsupportedMechanic("结束回合玩家不匹配")
                val player = work.freeze().player(action.playerId)
                    ?: throw RequiredInformation("player:${action.playerId}", "缺少玩家实体")
                context = AbilityContext(work.freeze(), player.ref, action.playerId)
                TurnLifecycle(this).step("MAIN_END", "MAIN_CLEANUP")
                emit(EventKindEnum.TURN_ENDED, player.ref, null)
                tasks.addFirst(if (recruit == null) Task.FinishTurn(action.playerId) else Task.FinishRecruit)
                tasks.addFirst(Task.Checkpoint)
            }
        }
    }

    private fun turnContext(playerId: Int): AbilityContext {
        val player = work.freeze().player(playerId)
            ?: throw RequiredInformation("player:$playerId", "缺少玩家实体：$playerId")
        return AbilityContext(work.freeze(), player.ref, playerId)
    }

    private fun overloadAmount(entity: SimEntity, definition: CardRuleDefinition): Int {
        if (entity.tags["SILENCED"] == "1" || entity.tags["OVERLOAD"] == "0") return 0
        return entity.number("OVERLOAD") ?: definition.baseTags["OVERLOAD"]?.toInt() ?: 0
    }

    private fun validateSelections(entity: SimEntity, kinds: Set<AbilityKindEnum>, ctx: AbilityContext,
                                   pendingCostOf: SimEntityRef?): AbilityContext {
        val selections = ctx.selections.toMutableMap()
        val specs = entity.targetSpecs(kinds)
        if (selections.any { (key, targets) -> targets.isNotEmpty() && specs.none { it.key == key } })
            throw UnsupportedMechanic("动作包含未声明的目标槽")
        for (spec in specs) {
            val candidates = query(ctx, pendingCostOf = pendingCostOf).select(spec.candidates).filter { ref ->
                work.entities[ref]?.let { work.recruit != null || isEligibleActionTarget(entity, it) } == true
            }
            val selected = ctx.selections[spec.key].orEmpty()
            val minimum = spec.minimumFor(candidates.size)
            if (selected.size !in minimum..spec.maxCount || selected.toSet().size != selected.size || !candidates.containsAll(selected))
                throw UnsupportedMechanic("动作目标不符合规则声明：${spec.key}")
            selections[spec.key] = selected
        }
        return ctx.forEffect(selections = selections)
    }

    private fun automaticBattlecryTargets(ability: AbilityInstance, ctx: AbilityContext): Map<String, List<SimEntityRef>> {
        val recruit = work.recruit
        return ability.definition.targets.associate { spec ->
            val candidates = query(ctx).select(spec.candidates).distinct().filter {
                val entity = work.entity(it)
                (recruit == null || entity.controllerId in setOf(recruit.playerId, recruit.shopkeeperId)) &&
                        entity.number("DORMANT") != 1 && entity.number("UNTOUCHABLE") != 1
            }
            val selected = when {
                candidates.isEmpty() -> emptyList()
                recruit != null && (spec.minCount != spec.maxCount || ctx.source in candidates) -> {
                    val ids = candidates.map(recruit::actionId)
                    val actual = currentEffectInformation("tavern:battlecry-target:${ctx.source}:${spec.key}",
                        "提供本次战吼实际命中的目标编号，按顺序用逗号分隔；无目标时留空。候选：${ids.joinToString()}")
                    val chosen = if (actual.isBlank()) emptyList() else actual.split(',').map {
                        it.trim().toIntOrNull() ?: throw UnsupportedMechanic("战吼目标需要实体编号")
                    }
                    val minimum = if (candidates.all { it == ctx.source }) 0 else minOf(spec.minCount, candidates.size)
                    if (chosen.size !in minimum..spec.maxCount || chosen.distinct().size != chosen.size || !ids.containsAll(chosen))
                        throw UnsupportedMechanic("实际战吼目标不符合目标槽：${spec.key}")
                    chosen.map(recruit::reference)
                }
                candidates.size <= spec.maxCount -> candidates
                else -> selectRandom(candidates, spec.maxCount, true)
            }
            spec.key to selected
        }
    }

    private fun invoke(ability: AbilityInstance, incoming: AbilityContext) {
        if (work.entities[ability.owner]?.abilities?.none { it.id == ability.id } != false)
            retiredAbilities.putIfAbsent(ability.id, ability)
        val trigger = ability.definition.trigger
        if (trigger?.sourcePolicy == TriggerSourcePolicyEnum.REQUIRE_ACTIVE) {
            val current = work.entities[ability.owner] ?: return
            if (current.abilities.none { it.id == ability.id && it.enabled }) return
            val zone = current.zone ?: throw RequiredInformation(ResolutionQuery.attributeKey(current.ref, "ZONE"),
                "触发执行需要来源的当前区域：${current.ref}")
            if (zone !in ability.definition.activeZones) return
        }
        val selections = if (incoming.automaticBattlecry) {
            val source = work.entity(incoming.source)
            if (source.zone != incoming.state.entities[incoming.source]?.zone || source.controllerId != incoming.controllerId ||
                source.abilities.none { it.id == ability.id && it.enabled }) return
            automaticBattlecryTargets(ability, incoming)
        } else incoming.selections
        val ctx = AbilityContext(work.freeze(), incoming.source, incoming.controllerId,
            selections, incoming.event, incoming.lastKnown, ability.id, incoming.automaticBattlecry)
        context = ctx
        if (!query(ctx).matches(ability.definition.condition)) return
        val source = work.entities[ability.owner]
        if (trigger != null && ability.origin == AbilityOriginEnum.INTRINSIC && source?.zone == "SECRET" &&
            SecretZone.isSecret(source, rules)) {
            if (tasks.any { it is Task.FinishSecret && it.ref == source.ref }) return
            SecretZone.reveal(this, source)
            tasks.addFirst(Task.FinishSecret(source.ref))
        }
        record("执行能力", ctx, ability.definition.id)
        emit(EventKindEnum.ABILITY_TRIGGERED, ctx.source, ctx.source)
        if (ability.definition.kind == AbilityKindEnum.DEATHRATTLE && work.isTavernPlayer(ctx.controllerId)) {
            val owner = work.entity(ctx.source)
            tasks.addFirst(Task.FinishTavernDeathrattle(LastKnownEntity(owner, owner.position, ctx.controllerId)))
        }
        if (ability.definition.program.effects.isEmpty()) tasks.addFirst(Task.Checkpoint)
        pushProgram(ability.definition.program, ctx)
    }

    private fun settle(forceDeaths: Boolean = false) {
        TavernSpellcraft.deliver(this)
        EffectExecutor(this).expireSources()
        if (AuraResolver.refresh(work, options.skipUnsupported)) {
            tasks.addFirst(if (forceDeaths) Task.DeathCheckpoint else Task.Checkpoint)
            return
        }
        if (TavernDemonFodder.feedInShop(this)) {
            tasks.addFirst(if (forceDeaths) Task.DeathCheckpoint else Task.Checkpoint)
            return
        }
        if (forceDeaths || tasks.none { it is Task.FinishAttackPreparation || it == Task.FinishCombatDamage || it == Task.FinishDamageRange } &&
            (resolvingDeaths || Task.FinishSpellTriggers !in tasks)) collectDeaths()
        if (work.step == "FINAL_GAMEOVER") {
            // 同批死亡已完整落盘；终局之后不再执行普通效果或派发新的触发。
            tasks.filterIsInstance<Task.FinishSecret>().forEach { SecretZone.finish(this, it.ref) }
            events.forEach { record("事件：${it.kind}", event = it) }
            tasks.clear()
            events.clear()
            eventSources.clear()
            return
        }
        TavernForager.summonWhenSpace(this)
        val dispatched = events.toList()
        events.clear()
        for (event in dispatched.asReversed()) tasks.addFirst(Task.Dispatch(event))
    }

    private fun collectDeaths() {
        // 同一批激励可先对英雄造成致命伤害，再将其治疗至正生命值。
        val deferHeroDeaths = heroPowerUserId != null && Task.FinishHeroPowerTriggers in tasks || Task.CheckDeferredHeroDeaths in tasks
        val candidates = work.entities.values.filter { entity ->
            if (work.recruit != null && entity.controllerId != work.recruit?.playerId) false
            else if (entity.zone != "PLAY" || entity.isTavernGhostHero || deferHeroDeaths && entity.tags["CARDTYPE"] == "HERO") false
            else if (entity.ref in destroyed) true
            else if (entity.tags["CARDTYPE"] in setOf("MINION", "HERO", "WEAPON", "LOCATION")) {
                val healthTag = if (entity.tags["CARDTYPE"] in setOf("WEAPON", "LOCATION") && "HEALTH" !in entity.tags && "DURABILITY" in entity.tags) "DURABILITY" else "HEALTH"
                if (options.skipUnsupported && (entity.number(healthTag) == null || entity.number("DAMAGE") == null)) false
                else number(entity.ref, healthTag) <= number(entity.ref, "DAMAGE")
            }
            else false
        }
        if (lethalSources.isNotEmpty()) lethalSources.keys.retainAll(candidates.map { it.ref }.toSet())
        if (candidates.isEmpty()) return
        // 本批亡语和复生完成后才开始下一批死亡，英雄死亡优先处理。
        if (resolvingDeaths && candidates.none { it.tags["CARDTYPE"] == "HERO" }) return
        val ordered = orderEntities(candidates)
        val rebornRefs = ordered.filter { entity ->
            if (entity.tags["CARDTYPE"] != "MINION") return@filter false
            val current = entity.number("REBORN") ?: if (
                (rules.find(entity.cardId)?.baseTags?.get("REBORN")?.toIntOrNull() ?: 0) > 0 &&
                entity.tags["SILENCED"] != "1") number(entity.ref, "REBORN") else 0
            if (current <= 0) return@filter false
            if (entity.cardId == null) throw RequiredInformation("card:${entity.ref}", "复生需要原卡牌身份")
            number(entity.ref, "ZONE_POSITION")
            controller(entity.ref)
            true
        }.map { it.ref }.toSet()
        val known = ordered.mapIndexed { index, entity ->
            val position = if (entity.tags["CARDTYPE"] == "MINION")
                positionAtDeath(entity, ordered.subList(0, index), entity.ref in rebornRefs) else null
            LastKnownEntity(entity, entity.position, entity.controllerId, position)
        }
        val beforeDeaths = work.entities.values.toList()
        val reborn = known.filter { it.entity.ref in rebornRefs }.map { last ->
            Task.Reborn(last, requireNotNull(last.positionAtDeath) - 1)
        }
        resolvingDeaths = true
        tasks.addFirst(Task.Checkpoint)
        tasks.addFirst(Task.FinishDeaths)
        for (task in reborn.asReversed()) tasks.addFirst(task)
        for (entity in ordered) {
            work.set(entity.ref, "ZONE", "GRAVEYARD")
            work.set(entity.ref, "ZONE_POSITION", 0)
            destroyed.remove(entity.ref)
            if (entity.tags["CARDTYPE"] == "HERO") {
                work.freeze().player(controller(entity.ref))?.let { work.set(it.ref, "PLAYSTATE", "LOST") }
                // 英雄立即离场，英雄技能及其激励响应全部结束后判定胜负。
                if (heroPowerUserId == null) TurnLifecycle(this).step("FINAL_GAMEOVER", "FINAL_GAMEOVER")
                else if (Task.FinishGame !in tasks) tasks.addLast(Task.FinishGame)
            }
        }
        for (last in known) {
            if (last.entity.tags["CARDTYPE"] == "WEAPON" && last.controllerId == work.currentPlayerId &&
                work.zone(requireNotNull(last.controllerId), "PLAY").none { it.tags["CARDTYPE"] == "WEAPON" }) {
                val hero = work.entities.values.single { it.controllerId == last.controllerId && it.tags["CARDTYPE"] == "HERO" }
                work.set(hero.ref, "ATK", rawNumber(hero.ref, "ATK") - number(last.entity.ref, "ATK"))
            }
            if (last.entity.tags["CARDTYPE"] == "MINION") deathCount++
            emit(EventKindEnum.DIED, context?.source, last.entity.ref, 1, last, beforeDeaths)
            record("实体死亡：${last.entity.ref}")
        }
        ordered.mapNotNull { it.controllerId }.distinct().forEach { work.compact(it, "PLAY") }
        if (work.step != "FINAL_GAMEOVER") {
            val expired = EffectExecutor(this).expireSources()
            val changed = AuraResolver.refresh(work, options.skipUnsupported)
            if (expired || changed) tasks.addFirst(Task.Checkpoint)
        }
    }

    private fun positionAtDeath(entity: SimEntity, earlier: List<SimEntity>, required: Boolean): Int? {
        fun tag(card: SimEntity, name: String): Int? =
            if (required) number(card.ref, name) else card.number(name)
        val position = tag(entity, "ZONE_POSITION") ?: return null
        val controller = tag(entity, "CONTROLLER") ?: return null
        var removedLeft = 0
        for (other in earlier) {
            if (other.tags["CARDTYPE"] !in setOf("MINION", "LOCATION")) continue
            if ((tag(other, "CONTROLLER") ?: return null) != controller) continue
            if ((tag(other, "ZONE_POSITION") ?: return null) < position) removedLeft++
        }
        return position - removedLeft
    }

    private fun survivingSources(sources: List<SimEntity>): List<SimEntity> = sources.mapNotNull { initial ->
        val current = work.entities[initial.ref] ?: return@mapNotNull null
        if (current.zone != initial.zone || current.controllerId != initial.controllerId ||
            current.enteredOrder != initial.enteredOrder
        ) return@mapNotNull null
        val eligible = initial.abilities.filter { it.enabled }.map { it.id }.toSet()
        current.copy(abilities = current.abilities.filter {
            it.id in eligible && it.enabled && current.zone in it.definition.activeZones
        })
    }

    private fun orderEntities(entities: List<SimEntity>): List<SimEntity> {
        if (entities.size < 2) return entities
        if (entities.all { it.zone == "SECRET" && it.controllerId == entities.first().controllerId } &&
            entities.all { (it.position ?: 0) > 0 } && entities.map { it.position }.distinct().size == entities.size)
            return entities.sortedBy { it.position }
        fun order(entity: SimEntity): Long = entity.enteredOrder ?: information["order:${entity.ref}"]?.toLong()
            ?: throw RequiredInformation("order:${entity.ref}", "多个死亡或触发来源需要明确入场顺序")
        val values = entities.map { it to order(it) }
        if (values.map { it.second }.distinct().size != values.size)
            throw RequiredInformation("order:distinct", "多个实体的结算顺序不能相同")
        return values.sortedBy { it.second }.map { it.first }
    }

    private fun hasAfterAttackSecret(attack: SimulationEvent): Boolean {
        val secrets = eventSources.getValue(attack.order).filter { it.zone == "SECRET" && SecretZone.isSecret(it, rules) }
        return secrets.isNotEmpty() && responders(attack, secrets).any { (ability, ctx) ->
            query(ctx).matches(ability.definition.condition)
        }
    }

    private fun dispatch(event: SimulationEvent) {
        record("事件：${event.kind}", event = event)
        val sources = eventSources.getValue(event.order)
        val responders = responders(event, sources, conditionsValidated = event.kind == EventKindEnum.CARD_RESOLVED) +
                tavernDeathResponders(event, sources)
        if (event.kind == EventKindEnum.CARD_RESOLVED && responders.size > 1 &&
            event.source?.let(work.entities::get)?.tags?.get("CARDTYPE") in setOf("SPELL", "BATTLEGROUND_SPELL")
        ) tasks.addFirst(Task.FinishSpellTriggers)
        TavernDeity.sigilForDeath(this, event)?.let { tasks.addFirst(Task.AdvanceDeity(it.ref, event)) }
        enqueueAbilities(responders, sources, work.recruit != null && event.kind == EventKindEnum.TURN_ENDED)
        eventSources.remove(event.order)
        if (event.kind == EventKindEnum.DRAWN) event.target?.let(::castDrawnSpell)
    }

    private fun tavernDeathResponders(event: SimulationEvent, sources: List<SimEntity>): List<Pair<AbilityInstance, AbilityContext>> {
        val dead = event.lastKnown
        if (event.kind != EventKindEnum.DIED || dead?.entity?.tags?.get("CARDTYPE") != "MINION" ||
            work.step != "MAIN_ACTION" || work.recruit != null ||
            work.entities.values.none { it.tags["CARDTYPE"] == "GAME" && it.tags["BACON_IN_COMBAT_PHASE"] == "1" }) return emptyList()
        val observers = sources.filter {
            it.zone == "PLAY" && it.tags["CARDTYPE"] == "MINION" && it.controllerId == dead.controllerId &&
                    (it.number("DORMANT") ?: 0) == 0 && it.abilities.any { ability ->
                        ability.enabled && ability.definition.trigger?.event == EventKindEnum.TAVERN_FRIENDLY_MINION_DIED
                    }
        }
        return buildList {
            for (source in survivingSources(observers)) for (ability in source.abilities) {
                if (ability.definition.trigger?.event != EventKindEnum.TAVERN_FRIENDLY_MINION_DIED) continue
                val count = Math.incrementExact(tavernDeathsByAbility[ability.id] ?: 0)
                tavernDeathsByAbility[ability.id] = count
                val death = event.copy(kind = EventKindEnum.TAVERN_FRIENDLY_MINION_DIED, source = source.ref, amount = count)
                addAll(responders(death, listOf(source.copy(abilities = listOf(ability)))))
            }
        }
    }

    private fun castDrawnSpell(ref: SimEntityRef) {
        val card = work.entity(ref)
        val definition = rules.find(card.cardId) ?: return
        val enabled = card.tags["CASTS_WHEN_DRAWN"] ?: card.tags["1077"] ?: definition.baseTags["CASTS_WHEN_DRAWN"]
        if (enabled != "1" || card.zone != "HAND" || card.number("SILENCED") == 1) return
        castAutomaticSpell(card, drawReplacement = true)
    }

    private fun finishRecruitSpell(card: SimEntity, player: SimEntityRef, target: SimEntityRef?) {
        val tavernSpell = TavernBloodGems.tavernSpellDbfId(card, rules) != null
        if (tavernSpell) TavernSpellGrowth.record(this, controller(card.ref))
        TavernAberrations.castLinkedSpell(this, card, controller(card.ref))
        TavernSpellCount.finish(this, player)
        if (target != null && TavernBloodGems.isGem(card.cardId) && work.entities[target]?.zone == "PLAY")
            emit(EventKindEnum.BLOOD_GEM_PLAYED, card.ref, target)
        emit(EventKindEnum.TAVERN_SPELL_CAST, card.ref, target, spellTarget = target,
            tavernSpell = tavernSpell)
    }

    internal fun castTavernSpellCopy(card: SimEntity, preferredTarget: SimEntityRef) {
        val owner = requireNotNull(work.recruit).playerId
        val copy = EffectExecutor(this).copyCurrentCard(card, owner)
        work.replace(copy)
        castAutomaticSpell(copy, preferredTarget = preferredTarget)
    }

    internal fun castAutomaticSpell(card: SimEntity, drawReplacement: Boolean = false, fixedTarget: SimEntityRef? = null,
                                    preferredTarget: SimEntityRef? = null) {
        val ref = card.ref
        val definition = rules.find(card.cardId) ?: throw UnsupportedMechanic("自动施放的法术缺少规则：${card.cardId}")
        val recruit = work.recruit
        if (definition.baseTags["CARDTYPE"] != "SPELL" &&
            !(definition.baseTags["CARDTYPE"] == "BATTLEGROUND_SPELL" && card.controllerId?.let(work::isTavernPlayer) == true))
            throw UnsupportedMechanic("自动施放需要法术：${card.cardId}")
        if (!options.skipUnsupported) unsupportedCardIssue(card.cardId, ref, rules)?.let { throw UnsupportedCardRule(it) }
        val owner = controller(ref)
        val state = work.freeze()
        val incoming = AbilityContext(state, ref, owner)
        val kinds = playAbilityKinds(card, state.player(owner), state.entities.values, automaticCast = true)
        val hasSpace = !definition.requiresBoardSpace || state.boardSize(owner) < 7
        val selections = when {
            !hasSpace || !SecretZone.canPlay(card, state, rules) -> null
            fixedTarget == null -> automaticSpellTargets(card, kinds, incoming, preferredTarget)
            else -> {
                val spec = card.targetSpecs(kinds).singleOrNull()?.takeIf { it.minCount == 1 && it.maxCount == 1 }
                    ?: throw UnsupportedMechanic("指定随从自动施放需要一个目标槽：${card.cardId}")
                if (fixedTarget in query(incoming).select(spec.candidates)) mapOf(spec.key to listOf(fixedTarget)) else null
            }
        }
        if (drawReplacement) {
            work.set(ref, "ZONE", "SETASIDE")
            work.set(ref, "ZONE_POSITION", 0)
            work.compact(owner, "HAND")
            deferHeroDeathsUntilBatchEnds()
        }
        val target = selections?.values?.firstNotNullOfOrNull { it.firstOrNull() }
        tasks.addFirst(Task.FinishAutomaticSpell(ref, owner, drawReplacement, selections != null && SecretZone.isSecret(card, rules),
            selections != null && recruit != null, target))
        if (selections == null) return
        if (recruit != null) {
            work.set(ref, "ZONE", "PLAY")
            if (target != null) work.set(ref, "CARD_TARGET", recruit.actionId(target))
            val tavernSpellId = TavernBloodGems.tavernSpellDbfId(card, rules)
            tavernSpellId?.let {
                val player = state.player(owner) ?: throw RequiredInformation("player:$owner", "缺少招募玩家")
                TavernTrinkets.recordTavernSpell(this, player, owner, it)
            }
            emit(EventKindEnum.TAVERN_SPELL_CAST_STARTED, ref, target, spellTarget = target,
                tavernSpell = tavernSpellId != null)
        }
        val ctx = incoming.forEffect(selections = selections)
        if (card.number("TWINSPELL") != 0) definition.twinspellCopy?.let { EffectExecutor(this).addTwinspellCopy(it, ctx) }
        for (ability in card.abilities.asReversed()) {
            if (ability.enabled && ability.definition.kind in kinds) tasks.addFirst(Task.Invoke(ability, ctx))
        }
        val overload = overloadAmount(card, definition)
        if (overload > 0) tasks.addFirst(Task.ApplyOverload(ref, owner, overload))
        if (recruit != null) tasks.addFirst(Task.Checkpoint)
        record(if (drawReplacement) "抽到时施放 ${card.cardId}" else "随机施放 ${card.cardId}", ctx)
    }

    private fun automaticSpellTargets(card: SimEntity, kinds: Set<AbilityKindEnum>, context: AbilityContext,
                                      preferredTarget: SimEntityRef?): Map<String, List<SimEntityRef>>? {
        val selections = mutableMapOf<String, List<SimEntityRef>>()
        for (spec in card.targetSpecs(kinds)) {
            val candidates = query(context).select(spec.candidates).distinct().filter {
                work.recruit != null || isEligibleActionTarget(card, work.entity(it))
            }
            if (candidates.size < spec.minimumFor(candidates.size)) return null
            selections[spec.key] = when {
                candidates.size <= spec.maxCount -> candidates
                preferredTarget != null && preferredTarget in candidates && spec.maxCount > 0 ->
                    listOf(preferredTarget) + selectRandom(candidates - preferredTarget, spec.maxCount - 1, true)
                else -> selectRandom(candidates, spec.maxCount, true)
            }
        }
        return selections
    }

    private fun enqueueAbilities(responders: List<Pair<AbilityInstance, AbilityContext>>, sources: List<SimEntity>,
                                 recruitEnd: Boolean = false) {
        val owners = responders.map { pair ->
            sources.single { it.ref == pair.first.owner }
        }.distinctBy { it.ref }
        val sourceOrder = if (recruitEnd && owners.size > 1 && owners.all { it.zone == "PLAY" && it.tags["CARDTYPE"] == "MINION" }) {
            val positions = owners.associateWith { number(it.ref, "ZONE_POSITION") }
            if (positions.values.any { it <= 0 } || positions.values.toSet().size != owners.size)
                throw UnsupportedMechanic("招募结束时的阵容触发需要明确且不重复的站位")
            owners.sortedBy(positions::getValue)
        } else orderEntities(owners)
        val ownerOrder = sourceOrder.mapIndexed { index, entity -> entity.ref to index }.toMap()
        val ordered = responders.sortedWith(compareBy<Pair<AbilityInstance, AbilityContext>> { ownerOrder[it.first.owner] }
            .thenBy { it.first.acquiredOrder ?: sources.single { owner -> owner.ref == it.first.owner }.abilities.indexOf(it.first).toLong() })
        for ((ability, ctx) in ordered.asReversed()) tasks.addFirst(Task.Invoke(ability, ctx))
    }

    private fun responders(event: SimulationEvent, sources: List<SimEntity>,
                           conditionsValidated: Boolean = false): List<Pair<AbilityInstance, AbilityContext>> {
        val responders = mutableListOf<Pair<AbilityInstance, AbilityContext>>()
        for (source in sources) {
            if (work.recruit != null && source.controllerId != work.recruit?.playerId) continue
            if (!options.skipUnsupported && source.cardId == null &&
                source.tags.any { it.key in setOf("DEATHRATTLE", "TRIGGER_VISUAL", "AURA") && (source.number(it.key) ?: 0) > 0 })
                throw RequiredInformation("card:${source.ref}", "触发结算需要该实体的卡牌身份")
            val definition = rules.find(source.cardId)
            if (!options.skipUnsupported && definition == null &&
                source.tags.any { it.key in setOf("DEATHRATTLE", "TRIGGER_VISUAL", "AURA") && (source.number(it.key) ?: 0) > 0 })
                throw UnsupportedMechanic("场上能力缺少规则：${source.cardId}")
            for (ability in source.abilities) {
                if (!ability.enabled) continue
                try {
                    val kind = ability.definition.kind
                    val deathrattle = kind == AbilityKindEnum.DEATHRATTLE && event.kind == EventKindEnum.DIED && event.target == source.ref
                    val triggered = kind == AbilityKindEnum.TRIGGER && ability.definition.trigger?.event == event.kind
                    if (!deathrattle && !triggered && kind != AbilityKindEnum.REPLACEMENT) continue
                    val zone = source.zone ?: informationValue(
                        if (event.order == 0L) ResolutionQuery.attributeKey(source.ref, "ZONE")
                        else "event-zone:${event.order}:${source.ref}", "事件来源的区域未知：${source.ref}")
                    if (zone !in ability.definition.activeZones) continue
                    if (kind == AbilityKindEnum.REPLACEMENT) throw UnsupportedMechanic("替代效果尚未实现：${ability.definition.id}")
                    if (ability.definition.trigger?.window == TriggerWindowEnum.BEFORE_EVENT)
                        throw UnsupportedMechanic("事件前触发窗口尚未实现：${ability.definition.id}")
                    val controller = source.controllerId ?: event.lastKnown?.takeIf { it.entity.ref == source.ref }?.controllerId ?: if (event.order == 0L)
                        controller(source.ref) else informationValue("event-controller:${event.order}:${source.ref}",
                            "事件来源的控制者未知：${source.ref}").toInt()
                    val ctx = AbilityContext(work.freeze(), source.ref, controller,
                        event = event, lastKnown = LastKnownEntity(source, source.position, source.controllerId), abilityInstanceId = ability.id)
                    val condition = ability.definition.trigger?.condition ?: RuleCondition.Always
                    if (Effect.AdvanceTavernMission in ability.definition.program.effects &&
                        !TavernMission.matches(this, source, event, controller)) continue
                    if (conditionsValidated || query(ctx).matches(condition)) responders += ability to ctx
                } catch (missing: RequiredInformation) {
                    if (!options.skipUnsupported) throw missing
                } catch (unsupported: UnsupportedMechanic) {
                    if (!options.skipUnsupported) throw unsupported
                }
            }
        }
        return responders
    }

    internal fun setMemory(ctx: AbilityContext, key: String, value: Int) {
        val id = requireNotNull(ctx.abilityInstanceId) { "能力记忆只能在能力实例中写入" }
        val owner = work.entity(ctx.source)
        val instance = owner.abilities.singleOrNull { it.id == id } ?: retiredAbilities[id]
        require(instance != null) { "写入的能力实例已不存在：$id" }
        require(key in instance.definition.memoryDefaults) { "能力未声明记忆键：$key" }
        if (owner.abilities.none { it.id == id }) retiredAbilities[id] = instance.copy(memory = instance.memory + (key to value))
        else work.replace(owner.copy(abilities = owner.abilities.map {
            if (it.id == id) it.copy(memory = it.memory + (key to value)) else it
        }))
    }

    private fun deathsSoFar() = deathCount

    internal fun offerFields(key: String, description: String): Map<String, String> =
        offerInformation[key] ?: throw RequiredInformation(key, description)

    internal fun currentOfferKey(ref: SimEntityRef, prefix: String = TavernRefresh.addPrefix): String = "$prefix$ref:$operation"

    internal fun currentEffectInformation(key: String, description: String): String =
        informationValue("$key:$operation", description)

    internal fun informationValue(key: String, description: String): String =
        information[key] ?: throw RequiredInformation(key, description)

    private class ChoiceNeeded(val request: ChoiceRequest) : RuntimeException()
    private class RandomNeeded(val request: RandomRequest) : RuntimeException()
}
