package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.api.BattlegroundsActions
import club.xiaojiawei.hs.api.GameTags
import club.xiaojiawei.hs.sdk.cards.*

/**
 * 酒馆战果回写及下一轮招募准备
 * @author 肖嘉威
 * @date 2026/12/2 01:26
 */
internal object TavernNextRecruit {
    private fun carryMissions(machine: ResolutionMachine, combat: SimulationState, player: SimEntity, fighter: SimEntity, hero: SimEntity) {
        val origins = combat.tavernCombatOrigins ?: return
        val playerId = requireNotNull(player.number("PLAYER_ID"))
        val sources = origins.references(playerId).entries.associate { (original, battle) -> battle to original }
        fun write(entity: SimEntity, name: String, numeric: String, value: Int) {
            machine.work.set(entity.ref, name, value)
            if (numeric in entity.tags) machine.work.set(entity.ref, numeric, value)
        }
        for ((battle, progress) in combat.tavernCombatMissions) {
            val original = sources[battle]?.let(machine.work.entities::get) ?: continue
            progress.remaining?.let { write(original, "TAG_SCRIPT_DATA_NUM_1", "2", it) }
            if (progress.completed) write(original, "USE_ALTERNATE_CARD_TEXT", "955", 1)
        }
        for ((name, numeric) in listOf("TAVERN_SPELL_ATTACK_INCREASE" to "3989", "TAVERN_SPELL_HEALTH_INCREASE" to "3990")) {
            val amount = fighter.number(name) ?: fighter.number(numeric) ?: continue
            write(player, name, numeric, amount)
        }
        val combatHero = combat.tavernCombatEntity(playerId, hero.ref) ?: return
        val executor = EffectExecutor(machine)
        for (gain in combatHero.enchantments) {
            if (gain.id >= origins.firstAbilityId && gain.definition.id.startsWith("tavern-tribe-stats-")) {
                executor.enchant(hero.ref, gain.definition, sources[gain.source])
            }
        }
    }

    private fun carryBoardEnchantments(machine: ResolutionMachine, combat: SimulationState, playerId: Int) {
        if (combat.tavernCombatEnchantments.isEmpty()) return
        val origins = combat.tavernCombatOrigins ?: return
        val references = origins.references(playerId)
        val sources = references.entries.associate { (original, battle) -> battle to original }
        val changes = machine.work.zone(playerId, "PLAY").filter { it.tags["CARDTYPE"] == "MINION" }.flatMap { card ->
            val battle = references[card.ref] ?: return@flatMap emptyList()
            combat.tavernCombatEnchantments[battle].orEmpty().map { card.ref to it }
        }
        val executor = EffectExecutor(machine)
        for ((target, gain) in changes.sortedBy { it.second.id }) {
            executor.enchant(target, gain.definition, sources[gain.source])
        }
    }

    private fun carryHandEnchantments(machine: ResolutionMachine, combat: SimulationState, playerId: Int) {
        val origins = combat.tavernCombatOrigins ?: return
        val sources = origins.references(playerId).entries.associate { (recruit, battle) -> battle to recruit }
        val executor = EffectExecutor(machine)
        val changes = machine.work.zone(playerId, "HAND").flatMap { card ->
            val battle = combat.tavernCombatEntity(playerId, card.ref)
            if (battle == null || battle.zone != "HAND" || battle.cardId != card.cardId) emptyList()
            else battle.enchantments.filter { enchantment ->
                enchantment.id >= origins.firstAbilityId && enchantment.definition.duration in
                        setOf(EffectDurationEnum.PERMANENT, EffectDurationEnum.UNTIL_NEXT_RECRUIT)
            }.map { Triple(card.ref, battle, it) }
        }
        for ((target, battle, enchantment) in changes.sortedBy { it.third.id }) {
            val source = sources[enchantment.source]
            if (enchantment.assignedStats.isNotEmpty()) {
                executor.assignStats(target, enchantment.definition, source, enchantment.assignedStats)
            } else {
                val abilities = battle.abilities.filter { it.enchantmentId == enchantment.id }
                executor.enchant(target, enchantment.definition, source, abilities)
            }
        }
    }

    fun prepare(machine: ResolutionMachine, combat: SimulationState, lastOpponent: Boolean, startingGold: Int?,
                nextOpponentId: Int?) {
        val work = machine.work
        val recruit = work.recruit ?: throw UnsupportedMechanic("战果需要对应的招募分支")
        val id = recruit.playerId
        if (combat.entities.values.any { it.controllerId == id && it.isTavernGhostHero })
            throw UnsupportedMechanic("克尔苏加德不能进入下一轮招募")
        if (work.step != "MAIN_CLEANUP" || work.currentPlayerId != id ||
            combat.step !in setOf("MAIN_NEXT", "FINAL_GAMEOVER") || combat.tavernCombatResult() == null)
            throw UnsupportedMechanic("需要已结束的己方招募与已结算英雄伤害的战斗")
        val players = combat.entities.values.filter { it.tags["CARDTYPE"] == "PLAYER" }
        val fighter = players.singleOrNull { it.number("PLAYER_ID") == id }
            ?: throw UnsupportedMechanic("招募玩家未参与这场战斗")
        val opponent = players.singleOrNull { it.ref != fighter.ref }
            ?: throw UnsupportedMechanic("战果需要唯一的对手")
        val player = work.freeze().player(id) ?: throw UnsupportedMechanic("缺少己方招募玩家")
        fighter.number(TavernMechs.automatonCount)?.let { work.set(player.ref, TavernMechs.automatonCount, it) }
        val turn = machine.number(player.ref, "TURN")
        if (fighter.number("TURN") != turn || nextOpponentId != null && (nextOpponentId <= 0 || nextOpponentId == id))
            throw UnsupportedMechanic("战果回合或下一位对手与招募状态不符")
        val enemyId = opponent.number("PLAYER_ID")
        val expected = player.number("NEXT_OPPONENT_PLAYER_ID")
        if (expected != null && expected > 0 && expected != enemyId) throw UnsupportedMechanic("战果与招募阶段公布的对手不符")
        val hero = work.zone(id, "PLAY").singleOrNull { it.tags["CARDTYPE"] == "HERO" }
            ?: throw UnsupportedMechanic("缺少己方招募英雄")
        val lost = fighter.tags["PLAYSTATE"] == "LOST"
        val resultHero = combat.entities.values.singleOrNull {
            it.controllerId == id && it.tags["CARDTYPE"] == "HERO" && it.zone == if (lost) "GRAVEYARD" else "PLAY"
        } ?: throw UnsupportedMechanic("战果缺少己方英雄")
        val health = listOf("HEALTH", "DAMAGE", "ARMOR").associateWith {
            resultHero.tags[it] ?: throw UnsupportedMechanic("战果缺少英雄的 $it")
        }
        work.replace(hero.copy(tags = hero.tags + health))
        if (lost || fighter.tags["PLAYSTATE"] == "WON" || lastOpponent && opponent.tags["PLAYSTATE"] == "LOST") {
            if (lost) work.replace(work.entity(hero.ref).copy(tags = work.entity(hero.ref).tags +
                    mapOf("ZONE" to "GRAVEYARD", "ZONE_POSITION" to "0")))
            work.set(player.ref, "PLAYSTATE", if (lost) "LOST" else "WON")
            TurnLifecycle(machine).step("FINAL_GAMEOVER", "FINAL_GAMEOVER")
            return
        }

        carryMissions(machine, combat, player, fighter, hero)
        TavernLockbox.carry(work, combat, id)
        TavernDemonFodder.carry(work, player, fighter)
        val damageTaken = GameTags.TAVERN_HERO_DAMAGE_TAKEN.name
        fighter.number(damageTaken)?.let { work.set(player.ref, damageTaken, it) }
        TavernDeity.carryStats(machine, combat, id)
        TavernAberrations.carryDiscards(machine, combat, player, fighter)
        TavernSpellGrowth.newTurn(machine, player, fighter)
        carryBoardEnchantments(machine, combat, id)
        carryHandEnchantments(machine, combat, id)
        TavernBloodGems.carryCombatBonuses(machine, player, fighter)
        val cap = fighter.number("3148") ?: player.number("3148")
        if (cap != null) work.set(player.ref, "3148", cap)
        val total = startingGold ?: run {
            val income = fighter.number("RESOURCES") ?: machine.number(player.ref, "RESOURCES")
            val limit = cap ?: if (income <= 10) 10 else machine.number(player.ref, "3148")
            if (limit < 0 || income < 0) throw UnsupportedMechanic("招募铸币收入及上限不能为负数")
            minOf(limit.toLong(), income.toLong() + 1).toInt()
        }
        if (total < 0) throw UnsupportedMechanic("招募起始铸币不能为负数")
        val gameTurn = combat.turn ?: throw UnsupportedMechanic("战果缺少对局回合数")
        work.turn = Math.incrementExact(gameTurn)
        val game = work.entities.values.singleOrNull { it.tags["CARDTYPE"] == "GAME" }
            ?: throw UnsupportedMechanic("招募状态缺少唯一的对局实体")
        work.set(game.ref, "TURN", requireNotNull(work.turn))
        work.set(game.ref, "BACON_IN_COMBAT_PHASE", 0)
        work.set(player.ref, "TURN", Math.incrementExact(turn))
        work.set(player.ref, "NEXT_OPPONENT_PLAYER_ID", nextOpponentId ?: 0)
        work.set(player.ref, "RESOURCES", total)
        for (tag in listOf("RESOURCES_USED", "TEMP_RESOURCES", "NUM_OPTIONS_PLAYED_THIS_TURN", "NUM_CARDS_PLAYED_THIS_TURN",
                "NUM_MINIONS_PLAYED_THIS_TURN", "NUM_SPELLS_PLAYED_THIS_TURN", "NUM_HERO_POWER_USES_THIS_TURN",
                "HEROPOWER_ACTIVATIONS_THIS_TURN", "NUM_MINIONS_KILLED_THIS_TURN", "NUM_CARDS_DRAWN_THIS_TURN", "COMBO_ACTIVE"))
            work.set(player.ref, tag, 0)
        for (entity in work.zone(id, "PLAY")) {
            if (BattlegroundsActions.buttonKind(entity.cardId) == BattlegroundsActions.ButtonKindEnum.UPGRADE)
                work.set(entity.ref, "COST", (machine.number(entity.ref, "COST") - 1).coerceAtLeast(0))
            if (entity.tags["CARDTYPE"] == "HERO_POWER") {
                work.set(entity.ref, "EXHAUSTED", 0)
                work.set(entity.ref, "HEROPOWER_ACTIVATIONS_THIS_TURN", 0)
                if ("406" in entity.tags) work.set(entity.ref, "406", 0)
            }
            entity.number("NUM_TURNS_IN_PLAY")?.let { work.set(entity.ref, "NUM_TURNS_IN_PLAY", Math.incrementExact(it)) }
        }
        for (card in work.zone(id, "HAND")) card.number("NUM_TURNS_IN_HAND")?.let {
            work.set(card.ref, "NUM_TURNS_IN_HAND", Math.incrementExact(it))
        }
        work.recruit = requireNotNull(work.recruit).copy(actions = null, trinketOffer = null, usedMinionActivations = emptySet())
        carryGeneratedHand(machine, combat, requireNotNull(work.recruit), player.ref)
        TavernRefresh.startRecruit(machine, requireNotNull(work.recruit), player.ref)
        TurnLifecycle(machine).step("MAIN_START_TRIGGERS", "MAIN_START")
    }

    private fun carryGeneratedHand(machine: ResolutionMachine, combat: SimulationState, recruit: RecruitState, player: SimEntityRef) {
        val origins = combat.tavernCombatOrigins ?: return
        val cards = combat.entities.values.filter { card ->
            val ref = card.ref as? SimEntityRef.Generated
            ref != null && ref.id >= origins.firstEntityId && card.controllerId == recruit.playerId && card.zone == "HAND"
        }.sortedBy { it.position }
        if (cards.isEmpty()) return

        val work = machine.work
        val limit = machine.number(player, "MAXHANDSIZE")
        val references = mutableMapOf<SimEntityRef, SimEntityRef>()
        for ((original, copy) in origins.references(recruit.playerId)) references[copy] = original
        for (card in cards) references[card.ref] = work.newReference()
        val ids = cards.flatMap { card -> card.abilities.map { it.id } + card.enchantments.map { it.id } }
            .distinct().sorted().associateWith { work.nextAbilityId++ }
        for (card in cards) {
            val handSize = work.zone(recruit.playerId, "HAND").size
            if (handSize >= limit) break
            val ref = references.getValue(card.ref)
            val abilities = card.abilities.map {
                it.copy(id = ids.getValue(it.id), owner = ref, source = references[it.source],
                    acquiredOrder = it.acquiredOrder?.let(ids::get), enchantmentId = it.enchantmentId?.let(ids::getValue))
            }
            val enchantments = card.enchantments.map {
                EnchantmentInstance(ids.getValue(it.id), references[it.source], it.definition, it.acquiredOrder?.let(ids::get), it.assignedStats)
            }
            val tags = card.tags.toMutableMap()
            tags.remove(TavernForager.summonedFromHand)
            for (aura in combat.auraContributions.filter { it.target == card.ref }) for ((tag, amount) in aura.modifiers) {
                val value = tags[tag]?.toInt() ?: throw UnsupportedMechanic("战斗手牌缺少光环涉及的属性：$tag")
                tags[tag] = Math.subtractExact(value, amount).toString()
            }
            for (tag in listOf("CREATOR", "ATTACHED", "CARD_TARGET", "HERO_ENTITY", "HERO_POWER_ENTITY", "1646",
                "ADDITIONAL_HERO_POWER_ENTITY_1", "4029", "LAST_AFFECTED_BY")) {
                val linked = tags[tag]?.toLongOrNull()?.takeIf { it > 0 } ?: continue
                val mapped = references[SimEntityRef.Generated(linked)]
                if (mapped == null) tags.remove(tag) else tags[tag] = recruit.actionId(mapped).toString()
            }
            if ("ENTITY_ID" in tags) tags["ENTITY_ID"] = recruit.actionId(ref).toString()
            if (tags["CARDTYPE"] == "BATTLEGROUND_SPELL") {
                tags["CARDTYPE"] = "SPELL"
                tags["COST"] = "0"
            }
            tags["ZONE_POSITION"] = (handSize + 1).toString()
            tags["NUM_TURNS_IN_HAND"] = "1"
            work.replace(card.copy(ref = ref, tags = tags, abilities = abilities, enchantments = enchantments, enteredOrder = null))
            if (card.number(TavernTriples.generatedReward) == 1) TavernTriples.markGeneratedReward(work, ref)
            reserveGoldenDemon(machine, ref)
            TavernTriples.gained(machine, ref)
        }
    }
}
