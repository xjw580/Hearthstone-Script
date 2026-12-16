package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.api.FlagStateEnum
import club.xiaojiawei.hs.api.CardRaceEnum
import club.xiaojiawei.hs.api.GameTags
import club.xiaojiawei.hs.api.CardTypeEnum
import club.xiaojiawei.hs.sdk.cards.*

/**
 * 通用效果执行器。卡牌插件提交声明，费用、伤害、死亡和能力实例由引擎处理。
 * @author 肖嘉威
 * @date 2026/10/25
 */
internal class EffectExecutor(private val machine: ResolutionMachine) {
    private val work get() = machine.work

    fun execute(effect: Effect, context: AbilityContext) {
        val query = machine.query(context)
        machine.record("效果：${effect.javaClass.simpleName}", context)
        when (effect) {
            Effect.StealTavernStock -> TavernShop.stealStock(machine, context)
            Effect.DiscoverTavernHeroPower -> TavernPower.discoverPrimary(machine, context)
            is Effect.AdvanceTavernPurchaseTiers -> {
                val bought = context.event?.takeIf { it.kind == EventKindEnum.TAVERN_CARD_BOUGHT }?.target ?: return
                val remaining = machine.number(context.source, "TAG_SCRIPT_DATA_NUM_1") - machine.number(bought, "TECH_LEVEL")
                if (remaining <= 0) TavernTriples.grantReward(machine, context.source, context.controllerId)
                work.set(context.source, "TAG_SCRIPT_DATA_NUM_1", if (remaining <= 0) effect.requiredTiers else remaining)
            }
            Effect.CopyTavernKiller -> {
                val death = context.event?.takeIf { it.kind == EventKindEnum.DIED && it.target == context.source } ?: return
                val killer = machine.killerCopy(death) ?: return
                val id = killer.cardId ?: throw UnsupportedMechanic("击杀者的卡牌身份未知")
                addToHand(id, context.controllerId, context, handCopy = killer, prepare = { copy ->
                    work.set(copy, "DAMAGE", 0)
                    work.set(copy, "COST", 0)
                    work.set(copy, "CONTROLLER", context.controllerId)
                })
            }
            is Effect.DiscountTavernSpellsThisTurn -> {
                enchant(player(context.controllerId).ref, TavernPrizeDiscount.enchantment(query.value(effect.amount)), context.source)
            }
            is TavernMinionDiscoveryEnum -> TavernTimewarpedDiscover.choose(machine, context, effect)?.let { reward ->
                addToHand(reward.id, context.controllerId, context, poolTier = reward.poolTier, discovered = reward,
                    prepare = reward.gift?.let { gift -> { ref ->
                        enchant(ref, gift, context.source)
                        work.set(ref, "HAS_DARK_GIFT", 1)
                    } })
            }
            is Effect.Damage -> {
                val targets = query.select(effect.targets)
                if (!effect.simultaneous && targets.size > 1) {
                    machine.pushProgram(EffectProgram(targets.map { Effect.Damage(EntitySelector.Ref(it), effect.amount, effect.kind) }), context)
                } else damage(targets, query.value(effect.amount), effect.kind, context)
            }
            is Effect.DamageBatch -> {
                val initial = machine.query(context, strictMembership = true)
                val hits = effect.hits.map { Triple(initial.select(it.targets), initial.value(it.amount), it.kind) }
                for ((targets, amount, kind) in hits) damage(targets, amount, kind, context)
            }
            is Effect.DamageRange -> machine.damageRange(effect, context)
            is Effect.SetMemory -> machine.setMemory(context, effect.key, query.value(effect.value))
            is Effect.IncrementMemory -> machine.setMemory(context, effect.key,
                Math.addExact(query.value(IntValue.Memory(effect.key)), query.value(effect.amount)))
            is Effect.Heal -> heal(query.select(effect.targets), query.value(effect.amount), context)
            is Effect.HealFully -> heal(query.select(effect.targets), context) { ref -> machine.number(ref, "HEALTH") }
            Effect.RewindHeroDamage -> machine.rewindHeroDamage(context)
            Effect.AdvanceTavernMission -> TavernMission.advance(machine, context)
            is Effect.SummonWithTavernSpellGrowth -> {
                if (board(context.controllerId).size >= 7) return
                val (attack, health) = TavernSpellGrowth.stats(machine, context, effect.sourceCardId, false)
                val position = query.value(IntValue.DeathrattleSummonPosition)
                val token = create(effect.cardId, context.controllerId)
                val minion = token.copy(tags = token.tags + mapOf("ATK" to attack.toString(), "HEALTH" to health.toString()))
                work.replace(minion)
                place(minion, context.controllerId, position, true)
            }
            is Effect.BuffWithTurnSpellGrowth -> {
                val ref = query.select(effect.target).singleOrNull() ?: return
                val (attack, health) = TavernSpellGrowth.stats(machine, context, effect.sourceCardId, true)
                enchant(ref, EnchantmentDefinition("hand-minion-spell-growth", mapOf("ATK" to attack, "HEALTH" to health)), context.source)
            }
            is Effect.TriggerDeathrattleAndRally -> for (ref in query.select(effect.target).asReversed()) {
                machine.triggerRally(ref)
                machine.triggerDeathrattles(listOf(ref))
            }
            is Effect.GuessOpponentMinion -> {
                val offered = machine.currentEffectInformation("tavern:guess-options:${context.source}",
                    "需要猜测对手时实际展示的卡号，按展示顺序用逗号分隔")
                    .split(',').map(String::trim)
                if (offered.size < 2 || offered.distinct().size != offered.size ||
                    offered.any { machine.rules.find(it)?.baseTags?.get("CARDTYPE") != "MINION" })
                    throw UnsupportedMechanic("猜测对手需要不同的有效随从选项")
                val selected = machine.chooseOption("猜测下一位对手的随从", offered, context)
                val correct = machine.currentEffectInformation("tavern:guess-answer:${context.source}",
                    "需要该次猜测中属于对手上一场战队的实际选项卡号")
                if (correct !in offered) throw UnsupportedMechanic("猜测结果必须属于本次选项")
                if (correct == selected) {
                    if (selected == "BG37_Giant_910t") addToHand("BG37_Giant_910t2", context.controllerId, context)
                    else repeat(effect.copies) { addToHand(selected, context.controllerId, context) }
                }
            }
            Effect.DiscoverAndCopyDeathrattle -> {
                val filter = Effect.DiscoverTavernMinion(null, upToTier = true, requiredKeyword = "DEATHRATTLE")
                val selected = TavernDiscover.choose(machine, context, filter, query.value(IntValue.CurrentTavernTier)) ?: return
                val rule = requireNotNull(machine.rules[selected.cardId])
                val deaths = rule.abilities.filter { it.kind == AbilityKindEnum.DEATHRATTLE }
                if (deaths.isEmpty()) throw UnsupportedMechanic("发现的随从缺少亡语规则：${selected.cardId}")
                addToHand(selected.cardId, context.controllerId, context, poolTier = selected.tier)
                val stats = rule.baseTags.filterKeys { it.startsWith("TAG_SCRIPT_DATA_NUM_") }.mapValues { it.value.toInt() }
                val inherited = work.instantiate(context.source, deaths, AbilityOriginEnum.GRANTED, context.source)
                    .map { it.bindSourceScriptData(stats) }
                enchant(context.source, EnchantmentDefinition("copied-deathrattle", mapOf("DEATHRATTLE" to 1),
                    deaths, EffectDurationEnum.UNTIL_NEXT_RECRUIT), context.source, inherited)
            }
            is Effect.DiscoverAndTeachTavernSpell -> {
                val filter = Effect.DiscoverTavernMinion(null, upToTier = true)
                val selected = TavernDiscover.choose(machine, context, filter, query.value(IntValue.CurrentTavernTier), spell = true) ?: return
                val dbfId = machine.rules.find(selected.cardId)?.tavernSpellDbfId
                    ?: throw UnsupportedMechanic("发现的法术缺少酒馆法术编号：${selected.cardId}")
                addToHand(selected.cardId, context.controllerId, context, poolTier = selected.tier)
                addToHand(effect.apprenticeCardId, context.controllerId, context, prepare = { ref ->
                    setTavernCounter(ref, dbfId)
                })
            }
            Effect.CastLearnedTavernSpell -> {
                val id = machine.rules.tavernSpellCardId(query.value(IntValue.Tag(EntitySelector.Self, "TAG_SCRIPT_DATA_NUM_1")))
                    ?: throw UnsupportedMechanic("学徒的法术缺少对应的酒馆法术规则")
                machine.pushProgram(EffectProgram(listOf(Effect.CastTavernSpell(id))), context)
            }
            is Effect.ImproveTavernSpell -> for (ref in query.select(effect.target)) {
                val spell = work.entity(ref)
                work.set(ref, "TAVERN_SPELL_EXTRA_ATTACK", Math.addExact(spell.number("TAVERN_SPELL_EXTRA_ATTACK") ?: 0, query.value(effect.attack)))
                work.set(ref, "TAVERN_SPELL_EXTRA_HEALTH", Math.addExact(spell.number("TAVERN_SPELL_EXTRA_HEALTH") ?: 0, query.value(effect.health)))
            }
            Effect.ImproveDeathrattleHealth -> {
                val tag = "TAG_SCRIPT_DATA_NUM_1"
                val before = machine.number(context.source, tag)
                val updated = machine.currentEffectInformation("tavern:deathrattle-health:${context.source}",
                    "需要时空扭曲中士获得攻击力后卡面显示的亡语生命值增益").toIntOrNull()
                if (updated == null || updated <= before) throw UnsupportedMechanic("提升后的亡语生命值增益必须大于当前值")
                enchant(context.source, EnchantmentDefinition("BG37_Giant_820e", mapOf(tag to updated - before),
                    duration = EffectDurationEnum.THROUGH_TAVERN_COMBAT), context.source)
            }
            is Effect.IncreaseTavernTribeStats -> {
                val base = EnchantmentDefinition("tribe-stats", mapOf("ATK" to query.value(effect.attack), "HEALTH" to query.value(effect.health)))
                val aura = tavernTribeAura(effect.race, minionStatSpellBonus(base, context).modifiers)
                enchant(hero(context.controllerId).ref, aura, context.source)
            }
            Effect.CastLeftmostTavernSpellCopy -> {
                val spells = work.zone(context.controllerId, "HAND").filter { TavernBloodGems.tavernSpellDbfId(it, machine.rules) != null }
                val spell = spells.singleOrNull() ?: spells.minByOrNull { machine.number(it.ref, "ZONE_POSITION") }
                if (spell != null) machine.castTavernSpellCopy(spell, context.source)
            }
            is Effect.MakeTavernMinionsGolden -> for (selected in query.select(effect.targets)) {
                val minion = work.entity(selected)
                val inTavern = work.recruit?.shopkeeperId?.let { it == minion.controllerId } == true
                if (minion.zone == "PLAY" && (minion.controllerId == context.controllerId || inTavern) && minion.number("PREMIUM") != 1)
                    makeGolden(minion, context, inTavern)
            }
            Effect.TriggerAdjacentBattlecries -> {
                val neighbors = if (work.entity(context.source).zone == "PLAY") query.select(EntitySelector.Adjacent())
                else {
                    val position = query.value(IntValue.DeathrattleSummonPosition)
                    val board = board(context.controllerId).sortedBy { machine.number(it.ref, "ZONE_POSITION") }
                    listOfNotNull(board.getOrNull(position - 1), board.getOrNull(position)).map { it.ref }
                }
                for (ref in neighbors.asReversed()) machine.triggerTavernBattlecry(listOf(ref), context)
            }
            is Effect.SetTavernCounter -> setTavernCounter(context.source, query.value(effect.amount))
            Effect.ImproveTavernCounter -> {
                val current = machine.number(context.source, "TAG_SCRIPT_DATA_NUM_1")
                val next = machine.currentEffectInformation("tavern:improved-counter:${context.source}",
                    "提供该牌此次提升后显示的数值").toIntOrNull()
                if (next == null || next <= current) throw UnsupportedMechanic("提升后的牌面数值必须大于当前值")
                setTavernCounter(context.source, next)
            }
            is Effect.TavernGoldMilestone -> {
                val spent = context.event?.amount ?: throw UnsupportedMechanic("铸币奖励需要一次花费铸币事件")
                val remaining = machine.number(context.source, "TAG_SCRIPT_DATA_NUM_1")
                if (remaining !in 1..effect.interval || spent <= 0)
                    throw UnsupportedMechanic("花费铸币的数量或剩余进度无效")
                val progress = effect.interval.toLong() - remaining + spent
                setTavernCounter(context.source, effect.interval - (progress % effect.interval).toInt())
                machine.repeatProgram(effect.reward, context, (progress / effect.interval).toInt())
            }
            is TavernWarbandEffect -> TavernWarband(machine, context).resolve(effect)
            is Effect.SetSecondTavernPower -> TavernPower.equip(machine, context, effect.cardId)
            Effect.RollTavernGoldDie -> TavernPower.roll(machine, context)
            Effect.RestoreTavernGoldDie -> TavernPower.restoreDie(machine, context)
            Effect.InvestNextChronum -> {
                val owner = player(context.controllerId)
                val tag = "BACON_BLACK_MARKET_EXTRA_CHRONUM"
                val extra = owner.number(tag) ?: owner.number("4542") ?: 0
                work.set(owner.ref, tag, Math.incrementExact(extra))
                if ("4542" in owner.tags) work.set(owner.ref, "4542", Math.incrementExact(extra))
            }
            is Effect.OpenTavernPowerShop -> TavernPower.openShop(machine, context, effect)
            is Effect.GainTavernSpellGems -> repeat(effect.count) {
                addToHand(TavernBloodGems.gemId, context.controllerId, context, prepare = { gem -> work.set(gem, "SPELL_SCHOOL", 9) })
            }
            is Effect.GainTavernBonusKeywords -> for (recipient in query.select(effect.targets)) {
                val available = ResolutionQuery.bonusKeywordTags.filter { machine.number(recipient, it) == 0 }.toMutableList()
                repeat(minOf(effect.count, available.size)) {
                    val i = if (available.size == 1) 0 else machine.randomOutcome(List(available.size) { 1.0 }, "随机额外关键词")
                    val keyword = available.removeAt(i)
                    enchant(recipient, EnchantmentDefinition(keyword, mapOf(keyword to 1),
                        duration = effect.duration), context.source)
                }
            }
            is Effect.GainArmor -> for (target in query.select(effect.targets)) {
                if (work.entity(target).zone != "PLAY") continue
                val gained = query.value(effect.amount)
                if (gained == 0) continue
                work.set(target, "ARMOR", Math.addExact(machine.number(target, "ARMOR"), gained))
                if (gained > 0) machine.emit(EventKindEnum.ARMOR_GAINED, context.source, target, gained)
            }
            is Effect.SetArmor -> {
                val recipient = hero(query.player(effect.side)).ref
                val previous = machine.number(recipient, "ARMOR")
                work.set(recipient, "ARMOR", effect.amount)
                if (effect.amount > previous) machine.emit(EventKindEnum.ARMOR_GAINED, context.source, recipient, effect.amount - previous)
            }
            is Effect.ArmorForKills -> armorForKills(effect, context)
            is Effect.SpendArmorForDamage -> {
                val armor = machine.number(hero(context.controllerId).ref, "ARMOR")
                val spent = effect.armorCost ?: armor
                if (spent > armor) return
                val damage = Effect.Damage(effect.targets, Math.multiplyExact(spent, effect.damagePerArmor), DamageKindEnum.SPELL, simultaneous = true)
                val program = EffectProgram(listOf(Effect.SetArmor(armor - spent), damage))
                if (effect.armorCost != null) machine.pushProgramBeforeDeathCheck(program, context)
                else machine.pushProgram(program, context)
            }
            is Effect.ConvertHealthToArmor -> {
                val recipient = hero(context.controllerId).ref
                val maximum = machine.number(recipient, "HEALTH")
                val current = Math.subtractExact(maximum, machine.number(recipient, "DAMAGE"))
                if (current <= effect.healthToKeep) return
                val available = current - effect.healthToKeep
                val converted = minOf(available, effect.maximumAmount ?: available)
                val armor = Math.addExact(machine.number(recipient, "ARMOR"), converted)
                work.set(recipient, "DAMAGE", maximum - (current - converted))
                work.set(recipient, "ARMOR", armor)
                machine.emit(EventKindEnum.ARMOR_GAINED, context.source, recipient, converted)
            }
            is Effect.RefreshTavern -> TavernRefresh.fromEffect(machine, context, effect)
            is Effect.GainFreeRefreshes -> TavernRefresh.grant(work, context.controllerId, query.value(effect.count))
            is Effect.IncreaseBloodGems -> TavernBloodGems.increase(machine, context.controllerId, query.value(effect.attack), query.value(effect.health))
            is Effect.IncreaseTavernMinionStats -> {
                val attack = query.value(effect.attack)
                val health = query.value(effect.health)
                if (attack < 0 || health < 0) throw UnsupportedMechanic("酒馆随从的整局增益需要非负属性")
                val base = EnchantmentDefinition("tavern-shop-stats", mapOf("ATK" to attack, "HEALTH" to health))
                val stats = minionStatSpellBonus(base, context).modifiers
                TavernShopBonuses.increase(machine, context, effect.race, TavernShopBuff(stats.getValue("ATK"), stats.getValue("HEALTH")))
            }
            is Effect.IncreaseTavernSpellStats -> {
                if (!work.isTavernPlayer(context.controllerId)) throw UnsupportedMechanic("酒馆法术成长需要酒馆玩家")
                val player = player(context.controllerId)
                for ((tag, id, amount) in listOf(
                    Triple("TAVERN_SPELL_ATTACK_INCREASE", "3989", query.value(effect.attack)),
                    Triple("TAVERN_SPELL_HEALTH_INCREASE", "3990", query.value(effect.health))
                )) {
                    val current = (player.tags[tag] ?: player.tags[id] ?: "0").toInt()
                    val total = Math.addExact(current, amount)
                    work.set(player.ref, tag, total)
                    if (id in player.tags) work.set(player.ref, id, total)
                }
            }
            is Effect.PlayBloodGems -> {
                val count = query.value(effect.count)
                if (count < 0 || !work.isTavernPlayer(context.controllerId)) throw UnsupportedMechanic("使用鲜血宝石需要酒馆玩家及非负数量")
                if (count > 0) machine.playBloodGems(query.select(effect.targets), count, context)
            }
            is Effect.RaiseTavernGoldCap -> {
                if (!work.isTavernPlayer(context.controllerId)) throw UnsupportedMechanic("提高铸币收入上限需要酒馆玩家")
                val amount = query.value(effect.amount)
                if (amount < 0) throw UnsupportedMechanic("铸币收入上限增量不能为负数")
                val owner = player(context.controllerId)
                val cap = Math.addExact(machine.number(owner.ref, "3148"), amount)
                val income = Math.addExact(machine.number(owner.ref, "RESOURCES"), amount)
                val spent = Math.addExact(owner.number("RESOURCES_USED") ?: 0, amount)
                work.set(owner.ref, "3148", cap)
                work.set(owner.ref, "RESOURCES", income)
                work.set(owner.ref, "RESOURCES_USED", spent)
            }
            is Effect.GainGold -> {
                if (work.recruit?.playerId != context.controllerId) throw UnsupportedMechanic("铸币效果需要己方招募阶段")
                val amount = query.value(effect.amount)
                if (amount < 0) throw UnsupportedMechanic("铸币奖励不能为负数")
                TavernShop.gainGold(machine, player(context.controllerId), amount, effect.afterRecruits)
            }
            is Effect.CastDeckSpell -> castDeckSpell(effect, context)
            is Effect.CastRandomTavernSpell -> {
                val id = machine.randomTavernSpell(context) ?: return
                val spell = create(id, context.controllerId)
                work.replace(spell)
                machine.castAutomaticSpell(spell, preferredTarget = query.select(effect.preferredTarget).singleOrNull())
            }
            is Effect.CastTavernSpell -> {
                val target = effect.target?.let { query.select(it).singleOrNull() ?: return }
                if (target != null && work.entities[target]?.zone != "PLAY") return
                val spell = create(effect.cardId, context.controllerId)
                work.replace(spell)
                machine.castAutomaticSpell(spell, fixedTarget = target)
            }
            is Effect.ReinforceAdjacentShields -> TavernMechs.reinforceShields(machine, this, context, query.value(effect.extraHits))
            Effect.ImproveDisplayedTavernStats -> TavernSpellGrowth.improveDisplayed(machine, context)
            is Effect.SummonPrototype -> {
                val source = work.entity(context.source)
                if (work.recruit != null || work.step != "MAIN_ACTION" || !work.isTavernPlayer(context.controllerId) ||
                    source.zone != "PLAY" || source.number("SILENCED") == 1 || source.number("BACON_PROTOTYPE_SUMMONED") == 1) return
                val board = board(context.controllerId)
                if (board.size >= 7) return
                work.set(source.ref, "BACON_PROTOTYPE_SUMMONED", 1)
                val index = board.indexOfFirst { it.ref == source.ref } + 1
                val token = summon(effect.automaton, context.controllerId, IntValue.Constant(index), context) ?: return
                val keywords = ResolutionQuery.bonusKeywordTags.filter { (source.number(it) ?: 0) > 0 }.associateWith { 1 }
                if (keywords.isNotEmpty()) enchant(token.ref, EnchantmentDefinition("prototype-keywords", keywords), source.ref)
            }
            Effect.GainSoldMinionSatellite -> {
                val owner = player(context.controllerId)
                if (work.zone(context.controllerId, "HAND").size >= machine.number(owner.ref, "MAXHANDSIZE")) return
                val tokenId = machine.currentEffectInformation("tavern:sold-satellite:${context.source}",
                    "需要本次获得的普通磁力卫星卡号，候选为 BG31_171t、BG34_Giant_610t")
                if (tokenId !in setOf("BG31_171t", "BG34_Giant_610t")) throw UnsupportedMechanic("所提供的卡号不是普通磁力卫星")
                addToHand(tokenId, context.controllerId, context, prepare = { token ->
                    TavernMechs.copySoldStats(machine, this, context, token)
                })
            }
            is Effect.SellForStatsAndKeywords -> TavernShop.sellForStatsAndKeywords(machine, context, effect)
            is Effect.BuffNextPurchasedMinion -> TavernStoneSlab.prepare(machine, context,
                query.value(effect.attack), query.value(effect.health), effect.multiplier)
            is Effect.CastRandomSpell -> {
                if (effect.count > 1) {
                    machine.repeatBeforeHeroDeathCheck(effect.copy(count = 1), context, effect.count)
                    return
                }
                val id = machine.randomSpell(effect, context) ?: return
                val spell = create(id, context.controllerId)
                work.replace(spell)
                machine.castAutomaticSpell(spell)
            }
            is Effect.SpendAllMana -> {
                val spent = spendAllMana(context.controllerId)
                machine.pushProgram(effect.program, context.forEffect(work.freeze(), spentMana = spent))
            }
            is Effect.SpendManaForSummon -> {
                val spent = spendAllMana(context.controllerId)
                val minionId = effect.minionId
                if (minionId == null) {
                    val summon = Effect.SummonRandomMinion(cost = spent, position = effect.position)
                    machine.pushProgram(EffectProgram(listOf(summon)), context)
                } else {
                    val summon = Effect.Summon(minionId, position = effect.position)
                    machine.repeatProgram(EffectProgram(listOf(summon)), context, spent)
                }
            }
            is Effect.GainTemporaryMana -> {
                val player = player(query.player(effect.side))
                val amount = query.value(effect.amount)
                require(amount >= 0) { "临时资源增量不能为负数" }
                val temporary = machine.number(player.ref, "TEMP_RESOURCES")
                work.set(player.ref, "TEMP_RESOURCES", Math.addExact(temporary, amount))
            }
            is Effect.GainMana -> {
                val player = player(query.player(effect.side))
                val amount = query.value(effect.amount).coerceAtLeast(0)
                val maximum = machine.number(player.ref, "MAXRESOURCES")
                val total = machine.number(player.ref, "RESOURCES")
                val added = minOf(amount, (maximum - total).coerceAtLeast(0))
                val used = machine.number(player.ref, "RESOURCES_USED")
                work.set(player.ref, "RESOURCES", total + added)
                work.set(player.ref, "RESOURCES_USED", if (effect.empty) Math.addExact(used, added)
                    else (used - (amount - added)).coerceAtLeast(0))
            }
            is Effect.RefreshMana -> {
                val player = player(query.player(effect.side))
                val used = machine.number(player.ref, "RESOURCES_USED")
                val spent = (used - machine.number(player.ref, "OVERLOAD_LOCKED")).coerceAtLeast(0)
                val amount = effect.amount?.let(query::value)?.coerceAtLeast(0) ?: spent
                work.set(player.ref, "RESOURCES_USED", used - minOf(amount, spent))
            }
            is Effect.DiscoverCard -> {
                val id = machine.discoverCard(effect, context) ?: return
                addHandReward(id, Effect.DiscoverCard.DISCOVERED_CARD, effect.afterDiscover, context)
            }
            is Effect.GainRandomCard -> {
                if (work.recruit != null) throw UnsupportedMechanic("构筑随机获取手牌需要普通对局")
                if (work.zone(context.controllerId, "HAND").size >= machine.number(player(context.controllerId).ref, "MAXHANDSIZE")) return
                val id = machine.randomHandCard(effect, context) ?: return
                addHandReward(id, Effect.GainRandomCard.GAINED_CARD, effect.afterGain, context)
            }
            is Effect.StealRandomTavernMinion -> TavernShop.steal(machine, context, minionsOnly = true, race = effect.race)
            is Effect.StealTavernCard -> TavernShop.steal(machine, context, highestTier = effect.highestTier)
            is Effect.ConsumeTavernMinion -> TavernShop.consume(machine, context, query.select(effect.consumer), effect)
            is Effect.ConsumeChosenTavernMinion -> query.select(effect.target).singleOrNull()?.let { food ->
                TavernShop.consumeFood(machine, context, context.source, work.entity(food), effect.multiplier, true)
            }
            is Effect.ConsumeFriendlyMinion -> TavernShop.consumeFriendly(machine, context, effect)
            is Effect.ScheduleDemonFodder -> TavernDemonFodder.schedule(machine, context.controllerId, effect)
            is Effect.MultiplyTavernMinionStats -> for (ref in query.select(EntitySelector.TavernMinions)) {
                val copies = effect.multiplier - 1
                val stats = mapOf("ATK" to Math.multiplyExact(copies, machine.number(ref, "ATK")),
                    "HEALTH" to Math.multiplyExact(copies, machine.number(ref, "HEALTH") - machine.number(ref, "DAMAGE")))
                enchant(ref, EnchantmentDefinition("multiply-tavern-stats", stats), context.source)
            }
            is Effect.DiscoverTavernSpell -> {
                val tier = query.value(IntValue.CurrentTavernTier)
                val filter = Effect.DiscoverTavernMinion(null, upToTier = effect.upToTier)
                TavernDiscover.choose(machine, context, filter, tier, spell = true)?.let {
                    addToHand(it.cardId, context.controllerId, context, poolTier = it.tier)
                }
            }
            is Effect.GainRandomTavernCard -> TavernPoolDraw.randomReward(machine, context, effect)?.let {
                addToHand(it.cardId, context.controllerId, context, poolTier = it.tier)
            }
            Effect.GainGoldenTavernDemon -> gainGoldenTavernDemon(machine, context) { id -> addToHand(id, context.controllerId, context) }
            is Effect.DiscoverGoldenTavernMinion -> {
                val selected = TavernDiscover.choose(machine, context, Effect.DiscoverTavernMinion(effect.tier),
                    query.value(effect.tier), golden = true) ?: return
                val recruit = requireNotNull(work.recruit)
                val printed = machine.rules[selected.cardId] ?: throw UnsupportedMechanic("金色发现缺少卡牌定义")
                val id = if (recruit.pool == null) selected.cardId else requireNotNull(printed.tavernGoldenCardId)
                val card = addToHand(id, context.controllerId, context) ?: return
                val current = requireNotNull(work.recruit)
                val pool = current.pool?.let { pool ->
                    val available = pool.available.getValue(selected.cardId)
                    val copies = machine.currentEffectInformation("tavern:golden-reservation:${context.source}",
                        "提供本次金色发现实际占用的普通随从副本数").toIntOrNull()
                    if (copies == null || copies !in 0..minOf(available, 3)) throw UnsupportedMechanic("金色随从占用的副本数不符")
                    pool.withInventory(pool.available + (selected.cardId to available - copies),
                        pool.reservations + (card to List(copies) { selected.cardId }))
                }
                work.set(card, "COST", 0)
                work.recruit = current.copy(pool = pool, tripleRewards = current.tripleRewards + (card to FlagStateEnum.TRUE))
            }
            is Effect.DiscoverTavernMinion -> {
                val tier = query.value(effect.tier ?: IntValue.CurrentTavernTier)
                val card = TavernDiscover.choose(machine, context, effect, tier)
                if (card != null) addToHand(card.cardId, context.controllerId, context, poolTier = card.tier)
                else effect.emptyReward?.let { addToHand(it, context.controllerId, context) }
            }
            is Effect.TransformTavernMinions -> query.select(effect.typeSource).forEach {
                TavernTransform.resolve(machine, context, it)
            }
            Effect.MakeRandomTavernMinionGolden -> makeRandomTavernMinionGolden(context)
            Effect.UpdatePurchaseDiscoverTier -> TavernTrade.updateDiscoverTier(machine, context)
            Effect.BuffPiratesAfterDiscovery -> TavernTrade.buffOtherPirates(machine, context)
            Effect.GainMajorityTavernMinion -> TavernPoolDraw.randomReward(machine, context,
                Effect.GainRandomTavernCard(CardTypeEnum.MINION), query.mostCommonTavernRaces())?.let {
                addToHand(it.cardId, context.controllerId, context, poolTier = it.tier)
            }
            is Effect.AdvanceLockbox -> TavernLockbox.advance(machine, context, query.value(effect.turns)) { id ->
                addToHand(id, context.controllerId, context)
            }
            is Effect.DiscountTavernGoods -> TavernTrade.discount(machine, context, query.value(effect.amount), effect.count)
            is Effect.AddMatchingTavernMinion -> query.select(effect.target).forEach {
                TavernRefresh.addMatchingMinion(machine, context, it)
            }
            is Effect.GainTavernCopy -> {
                val recruit = work.recruit
                if (recruit == null || recruit.playerId != context.controllerId)
                    throw UnsupportedMechanic("获取酒馆商品复制需要己方招募阶段")
                for (ref in query.select(effect.target)) {
                    val source = work.entity(ref)
                    if (source.zone != "PLAY" || source.controllerId != recruit.shopkeeperId || source.tags["CARDTYPE"] != "MINION") continue
                    val id = source.cardId ?: throw RequiredInformation("card:$ref", "复制需要酒馆商品的卡牌身份")
                    addToHand(id, context.controllerId, context, copiedProduct = source)
                }
            }
            is Effect.GainSpellcraft -> TavernSpellcraft.gain(machine, context.source, effect)
            Effect.AdvanceDormancy -> advanceDormancy(context.source)
            is Effect.BuffTavernDeity -> TavernDeity.grow(machine, context.controllerId, query.value(effect.attack), query.value(effect.health))
            is Effect.DiscardHandNeighbors -> TavernAberrations.discardNeighbors(machine, context, effect)
            is Effect.DiscardHandForStats -> TavernAberrations.discardHand(machine, context, effect)
            is Effect.RebornLeftmostAberrations -> TavernAberrations.reborn(machine, context, effect)
            is Effect.GainDiscardedStatsAndKeywords -> TavernAberrations.inheritDiscard(machine, context, effect.multiplier)
            Effect.CopyDiscardedCardToHand -> {
                val discarded = context.event?.lastKnown?.entity ?: throw UnsupportedMechanic("复制弃牌需要弃牌快照")
                val id = discarded.cardId ?: throw RequiredInformation("card:${discarded.ref}", "复制弃牌需要其卡号")
                addToHand(id, context.controllerId, context, handCopy = discarded)
            }
            Effect.GrowOoze -> TavernAberrations.growOoze(machine, context)
            is Effect.BuffAfterTavernDiscards -> TavernAberrations.buffAfterDiscards(machine, context, effect.deity)
            is Effect.GainLinkedTavernSpells -> {
                val group = work.nextAbilityId++.toString()
                val space = (machine.number(player(context.controllerId).ref, "MAXHANDSIZE") -
                        work.zone(context.controllerId, "HAND").size).coerceAtLeast(0)
                repeat(minOf(effect.count, space)) { index ->
                    val reward = TavernPoolDraw.randomReward(machine, context, Effect.GainRandomTavernCard(CardTypeEnum.BATTLEGROUND_SPELL),
                        rewardIndex = index) ?: return
                    addToHand(reward.cardId, context.controllerId, context, poolTier = reward.tier) { ref ->
                        work.set(ref, TavernAberrations.spellGroup, group)
                        work.set(ref, TavernAberrations.castsRemaining, effect.casts)
                    }
                }
            }
            is Effect.SummonWithAttack -> {
                val atk = query.value(effect.attack)
                val minion = summon(effect.cardId, context.controllerId, IntValue.DeathrattleSummonPosition, context) ?: return
                enchant(minion.ref, EnchantmentDefinition("summon-with-attack", mapOf("ATK" to atk)), context.source)
            }
            is Effect.ShareAwakenedStats -> TavernDeityAbilities.shareStats(machine, context, effect.multiplier)
            is Effect.SummonFallenAberrations -> TavernDeityAbilities.summonFallen(machine, context, effect.count)
            is Effect.ReturnDeityToSleep -> TavernDeityAbilities.returnToSleep(machine, context, effect.deaths)
            Effect.UpgradeSpellcraftTier -> TavernSpellcraft.upgradeTier(machine, context.source)
            is Effect.CastDeepBlues -> TavernDeepBlues.cast(machine, context, effect)
            is Effect.BuffPerSpellsCast -> TavernSpellCount.buff(machine, context, effect)
            is Effect.AddToHand -> {
                if (effect.count > 1) machine.pushProgram(EffectProgram(List(effect.count) { effect.copy(count = 1) }), context)
                else if (effect.count == 1) {
                    val gained = addToHand(effect.cardId, query.player(effect.side), context)
                    if (gained != null && effect.triggerBattlecry) machine.triggerTavernBattlecry(listOf(gained), context, fromHand = true)
                }
            }
            is Effect.Draw -> {
                if (effect.count > 1) machine.repeatBeforeHeroDeathCheck(effect.copy(count = 1), context, effect.count)
                else if (effect.count == 1) draw(query.player(effect.side), context, effect.afterDraw)
            }
            is Effect.ShuffleIntoDeck -> shuffleIntoDeck(effect, query.player(effect.side))
            is Effect.Fatigue -> {
                val reward = effect.reward
                if (effect.times > 1) machine.repeatBeforeHeroDeathCheck(effect.copy(times = 1), context, effect.times)
                else if (reward != null) {
                    val amount = fatigue(context.controllerId, context)
                    val response = when (reward) {
                        FatigueReward.GainStats -> Effect.ModifyStats(EntitySelector.Self, IntValue.Constant(amount), IntValue.Constant(amount))
                        FatigueReward.DamageEnemies -> Effect.Damage(EntitySelector.Characters(SideEnum.ENEMY), amount, DamageKindEnum.SPELL, true)
                        is FatigueReward.Summon -> Effect.Summon(reward.minionId, count = amount)
                    }
                    machine.repeatBeforeHeroDeathCheck(response, context, 1)
                } else {
                    if (effect.side != SideEnum.ENEMY) fatigue(context.controllerId, context)
                    if (effect.side != SideEnum.FRIENDLY) fatigue(query.player(SideEnum.ENEMY), context)
                }
            }
            is Effect.Discard -> {
                val cards = query.select(effect.card).map(work::entity).filter { it.zone == "HAND" }
                if (cards.isEmpty()) return
                val card = cards.singleOrNull() ?: throw UnsupportedMechanic("每次弃牌只能选择一张手牌")
                if (card.cardId == null) throw RequiredInformation("card:${card.ref}", "结算弃牌需要所弃手牌的身份")
                if (!machine.options.skipUnsupported) {
                    if (machine.rules.find(card.cardId) == null) throw UnsupportedMechanic("所弃手牌缺少规则：${card.cardId}")
                    unsupportedCardIssue(card.cardId, card.ref, machine.rules)?.let { throw UnsupportedCardRule(it) }
                }
                val controller = machine.controller(card.ref)
                machine.emit(EventKindEnum.DISCARDED, context.source, card.ref,
                    lastKnown = LastKnownEntity(card, card.position, controller))
                work.set(card.ref, "ZONE", "GRAVEYARD")
                TavernAberrations.discarded(machine, card, controller)
                work.set(card.ref, "ZONE_POSITION", 0)
                work.compact(controller, "HAND")
                val recruit = work.recruit
                recruit?.pool?.let { work.recruit = recruit.copy(pool = it.release(listOf(card.ref))) }
            }
            is Effect.CopyLastTavernSpell -> {
                if (work.recruit == null) throw UnsupportedMechanic("复制最近的酒馆法术需要招募阶段")
                val amount = query.value(effect.count)
                if (amount < 0) throw UnsupportedMechanic("酒馆法术复制数量不能为负数")
                if (amount == 0) return
                val owner = player(context.controllerId)
                if (work.zone(context.controllerId, "HAND").size >= machine.number(owner.ref, "MAXHANDSIZE")) return
                val source = work.entity(context.source)
                val dbfId = owner.number("3927") ?: source.takeIf { it.tags["CARDTYPE"] == "BATTLEGROUND_TRINKET" }
                    ?.number("BACON_EVOLUTION_CARD_ID") ?: machine.number(owner.ref, "3927")
                if (dbfId == 0) return
                if (dbfId == TavernBloodGems.gemDbfId(machine.rules)) {
                    machine.pushProgram(EffectProgram(listOf(Effect.GainTavernSpellGems(amount))), context)
                    return
                }
                val cardId = machine.rules.tavernSpellCardId(dbfId) ?: throw UnsupportedMechanic("规则包缺少 DBF 编号为 $dbfId 的酒馆法术")
                machine.pushProgram(EffectProgram(listOf(Effect.AddToHand(cardId, amount))), context)
            }
            is Effect.DrawType -> {
                if (effect.count > 1) machine.repeatBeforeHeroDeathCheck(effect.copy(count = 1), context, effect.count)
                else if (effect.count == 1) drawType(effect.cardType, query.player(effect.side), context)
            }
            is Effect.DrawFiltered -> drawFiltered(effect, context)
            is Effect.DiscoverDeckCopy -> discoverDeckCopy(effect, context)
            is Effect.EquipWeapon -> {
                val owner = query.player(effect.side)
                val weapon = create(effect.cardId, owner)
                if (weapon.tags["CARDTYPE"] != "WEAPON") throw UnsupportedMechanic("装备的卡牌不是武器：${effect.cardId}")
                equip(weapon, owner)
            }
            is Effect.DestroyAndReplaceMinion -> {
                val targets = query.select(effect.target)
                if (targets.isEmpty()) return
                val ref = targets.singleOrNull() ?: throw UnsupportedMechanic("消灭并替换需要单个随从")
                val victim = work.entity(ref)
                if (victim.zone != "PLAY" || victim.tags["CARDTYPE"] != "MINION") return
                val side = if (machine.controller(ref) == context.controllerId) SideEnum.FRIENDLY else SideEnum.ENEMY
                val replacement = Effect.SummonRandomMinion(cost = printedMinionCost(ref, context), count = effect.count, side = side)
                machine.pushProgram(EffectProgram(listOf(replacement)), context)
                machine.destroyImmediately(ref)
            }
            is Effect.Destroy -> {
                val targets = query.select(effect.targets).mapNotNull(work.entities::get).filter {
                    it.zone == "PLAY" || it.zone == "SECRET" && machine.number(it.ref, "SECRET") == 1
                }
                if (!effect.simultaneous && targets.size > 1)
                    machine.pushProgram(EffectProgram(targets.map { Effect.Destroy(EntitySelector.Ref(it.ref)) }), context)
                else for (target in targets) {
                    if (target.zone == "SECRET") {
                        work.set(target.ref, "ZONE", "GRAVEYARD")
                        work.set(target.ref, "ZONE_POSITION", 0)
                        work.compact(machine.controller(target.ref), "SECRET")
                    } else {
                        if (target.ref !in machine.destroyed) machine.rememberKiller(target, work.entities[context.source] ?: context.lastKnown?.entity)
                        machine.destroyed += target.ref
                    }
                }
            }
            is Effect.DestroyWeapon -> {
                val weapons = machine.query(context, strictMembership = true).select(effect.weapon)
                if (weapons.isEmpty()) return
                val weapon = weapons.singleOrNull()?.let(work::entity)
                if (weapon == null || weapon.zone != "PLAY" || weapon.tags["CARDTYPE"] != "WEAPON")
                    throw UnsupportedMechanic("摧毁武器的属性奖励需要单件已装备武器")
                val reward = when (effect.reward) {
                    WeaponDestructionRewardEnum.ARMOR_FROM_ATTACK ->
                        Effect.GainArmor(EntitySelector.Hero(SideEnum.FRIENDLY), machine.number(weapon.ref, "ATK"))
                    WeaponDestructionRewardEnum.DRAW_FROM_DURABILITY -> {
                        val tag = weaponDurabilityTag(weapon)
                        Effect.Draw((machine.number(weapon.ref, tag) - machine.number(weapon.ref, "DAMAGE")).coerceAtLeast(0))
                    }
                }
                machine.pushProgram(EffectProgram(listOf(Effect.Destroy(EntitySelector.Ref(weapon.ref)), reward)), context)
            }
            is Effect.LoseWeaponDurability -> {
                val targets = machine.query(context, strictMembership = true).select(effect.weapon)
                if (targets.isEmpty()) return
                val weapon = targets.singleOrNull()?.let(work::entity)
                if (weapon == null || weapon.tags["CARDTYPE"] != "WEAPON")
                    throw UnsupportedMechanic("耐久消耗需要单件武器")
                if (weapon.zone == "PLAY") spendWeaponDurability(weapon, effect.amount)
            }
            is Effect.Summon -> {
                if (effect.count > 1) machine.pushProgram(EffectProgram(List(effect.count) { effect.copy(count = 1) }), context)
                else if (effect.count == 1) summon(effect.cardId, query.player(effect.side), effect.position, context)
            }
            is Effect.SummonWithOverflow -> {
                if (summon(effect.cardId, context.controllerId, effect.position, context) == null) {
                    machine.pushProgram(effect.whenFull, context)
                }
            }
            is Effect.SummonRandomMinion -> summonRandomMinion(effect, context)
            is Effect.RecruitMinion -> recruitMinion(effect, context)
            is Effect.Enchant -> query.select(effect.targets).forEach {
                enchant(it, tavernSpellBonus(it, effect.enchantment, context), context.source)
            }
            is Effect.NextCardCost -> {
                val modifier = EnchantmentDefinition("next-card-cost", mapOf("COST" to effect.adjustment))
                val cards = EntitySelector.Filtered(EntitySelector.InZone("HAND", SideEnum.FRIENDLY), effect.filter)
                val ability = AbilityDefinition("next-card-cost", AbilityKindEnum.AURA, aura = AuraDefinition(cards, modifier))
                val duration = if (effect.untilTurnEnd) EffectDurationEnum.END_OF_TURN else EffectDurationEnum.PERMANENT
                enchant(player(context.controllerId).ref, EnchantmentDefinition("next-card-cost", abilities = listOf(ability),
                    duration = duration), context.source, cardCostUses = effect.uses)
            }
            is Effect.GrantTavernBattlecryDiscount ->
                TavernDragonDiscounts.grant(machine, context, query.value(effect.amount), effect.uses)
            is Effect.ModifyStats -> {
                val targets = query.select(effect.targets)
                if (targets.isEmpty()) return
                val modifiers = buildMap {
                    effect.attack?.let { put("ATK", query.value(it)) }
                    effect.health?.let { put("HEALTH", query.value(it)) }
                }
                val durability = effect.durability?.let(query::value)
                for (ref in targets) {
                    val stats = if (durability == null) modifiers else {
                        val weapon = work.entity(ref)
                        if (weapon.tags["CARDTYPE"] != "WEAPON") throw UnsupportedMechanic("耐久度修正需要武器目标")
                        modifiers + (weaponDurabilityTag(weapon) to durability)
                    }
                    val definition = EnchantmentDefinition("modify-stats", stats, duration = effect.duration)
                    enchant(ref, tavernSpellBonus(ref, definition, context), context.source)
                }
            }
            is Effect.DoubleAttack -> query.select(effect.targets).forEach { doubleAttack(it, context.source) }
            is Effect.SetAttack -> setStats(query.select(effect.targets), context.source) { mapOf("ATK" to effect.value) }
            is Effect.SetHealth -> setStats(query.select(effect.targets), context.source) { mapOf("HEALTH" to effect.value) }
            is Effect.SetStats -> setStats(query.select(effect.targets), context.source) {
                mapOf("ATK" to effect.attack, "HEALTH" to effect.health)
            }

            is Effect.SwapAttackHealth -> setStats(query.select(effect.targets), context.source, swappedStats) { ref ->
                val health = Math.subtractExact(machine.number(ref, "HEALTH"), machine.number(ref, "DAMAGE"))
                mapOf("ATK" to health.coerceAtLeast(0), "HEALTH" to machine.number(ref, "ATK"))
            }

            Effect.RefreshMinionActivation -> TavernRecruit.refreshActivation(work, context.source)
            Effect.ImproveDragonStatReward -> {
                val slot = "TAG_SCRIPT_DATA_NUM_2"
                val current = machine.number(context.source, slot)
                val value = machine.currentEffectInformation("tavern:dragon-growth:${context.source}",
                    "需要虚空幼龙触发后牌面显示的下一次攻血增益").toIntOrNull()
                if (value == null || value <= current) throw UnsupportedMechanic("虚空幼龙提升后的增益必须大于当前值")
                work.set(context.source, slot, value)
                if ("3" in work.entity(context.source).tags) work.set(context.source, "3", value)
            }
            Effect.TriggerFriendlyTurnEnd -> {
                if (work.recruit?.playerId != context.controllerId) throw UnsupportedMechanic("触发友方回合结束效果需要招募阶段")
                val friendly = work.entities.values.filter { it.controllerId == context.controllerId }
                machine.emit(EventKindEnum.TURN_ENDED, player(context.controllerId).ref, null, sources = friendly)
            }
            is Effect.GrantTurnEndStats -> {
                val id = work.entity(context.source).cardId ?: throw RequiredInformation("card:${context.source}", "回合结束增益需要施法卡号")
                val base = EnchantmentDefinition(id, mapOf("ATK" to query.value(effect.attack), "HEALTH" to query.value(effect.health)))
                val stats = minionStatSpellBonus(base, context).modifiers
                val enchantment = TavernDragonGrowth.recurring(id, stats.getValue("ATK"), stats.getValue("HEALTH"))
                query.select(effect.targets).forEach { enchant(it, enchantment, context.source) }
            }
            is Effect.GrantAbility -> query.select(effect.targets).forEach {
                enchant(it, EnchantmentDefinition("ability:${effect.ability.id}",
                    modifiers = if (effect.ability.kind == AbilityKindEnum.DEATHRATTLE) mapOf("DEATHRATTLE" to 1) else emptyMap(),
                    abilities = listOf(effect.ability),
                    duration = effect.duration), context.source)
            }
            is Effect.ReturnToHand -> {
                val targets = query.select(effect.targets)
                if (targets.size > 1) throw UnsupportedMechanic("移回手牌暂只支持单个随从结算")
                targets.singleOrNull()?.let { returnToHand(it, effect.handEnchantment, context.source) }
            }
            is Effect.Silence -> query.select(effect.targets).forEach(::silence)
            is Effect.TriggerTavernBattlecry -> machine.triggerTavernBattlecry(query.select(effect.target), context)
            is Effect.TriggerDeathrattles -> machine.triggerDeathrattles(query.select(effect.targets))
            is Effect.TriggerFriendlyEndOfTurn -> query.select(effect.target).singleOrNull()?.let {
                machine.triggerFriendlyEndOfTurn(it, context)
            }
            is Effect.SummonHighestAttackHandMurlocs -> TavernForager.start(machine, context, effect.count)
            is Effect.Transform -> query.select(effect.targets).forEach { transform(it, effect.cardId, context) }
            is Effect.Corrupt -> corrupt(context.source, effect.cardId)
            is Effect.Evolve -> query.select(effect.targets).forEach { ref ->
                val entity = work.entity(ref)
                if (entity.zone == "PLAY" && entity.tags["CARDTYPE"] == "MINION") {
                    machine.evolvedMinion(entity, effect.costChange, context)?.let { transform(ref, it, context) }
                }
            }
            is Effect.Copy -> query.select(effect.target).forEach { copy(it, query.player(effect.side), effect.kind, effect.position, context) }
            is Effect.ChangeController -> query.select(effect.targets).forEach { changeController(it, query.player(effect.side), context) }
            is Effect.Conditional -> machine.pushProgram(if (query.matches(effect.condition)) effect.thenProgram else effect.elseProgram, context)
            is Effect.Repeat -> machine.repeatProgram(effect.program, context, query.value(effect.times))
            is Effect.DamageUntilDeath -> machine.repeatDamage(context, effect)
            is Effect.ForcedAttackSequence -> {
                val attacker = query.select(effect.attacker).singleOrNull() ?: return
                machine.forceAttacks(context, attacker, query.select(effect.targets), effect.randomOrder)
            }
            is Effect.RandomChoice -> machine.chooseWeighted(effect, context)
            is Effect.Choose -> machine.choose(effect, context)
            is Effect.BindTargets -> {
                var candidates = effect.targets
                while (candidates is EntitySelector.Filtered) candidates = candidates.candidates
                val targets = if (candidates is EntitySelector.Adjacent)
                    machine.query(context, strictMembership = true).select(effect.targets)
                else query.select(effect.targets)
                machine.pushProgram(effect.program, context.forEffect(selections = context.selections + (effect.key to targets)))
            }
            is Effect.Sequence -> machine.pushProgram(effect.program, context)
            is Effect.Unsupported -> throw UnsupportedMechanic(effect.feature)
            is Effect.Compute -> {
                val program = effect.computation.evaluate(context.forEffect(work.freeze()))
                machine.pushProgram(program, context)
            }
        }
    }

    private fun spendAllMana(playerId: Int): Int {
        if (work.recruit != null) throw UnsupportedMechanic("消耗法力值需要构筑对局")
        val available = player(playerId).availableMana()
        if (available > Int.MAX_VALUE) throw UnsupportedMechanic("可用法力值超出范围：$available")
        val amount = available.toInt()
        spendMana(playerId, amount)
        return amount
    }

    fun spendMana(playerId: Int, amount: Int) {
        if (amount == 0) return
        require(amount >= 0) { "动作费用不能为负数" }
        val player = player(playerId)
        val temporary = machine.number(player.ref, "TEMP_RESOURCES")
        val used = machine.number(player.ref, "RESOURCES_USED")
        if (player.availableMana() < amount) throw UnsupportedMechanic("当前可用资源不足")
        val spentTemporary = minOf(temporary, amount)
        work.set(player.ref, "TEMP_RESOURCES", temporary - spentTemporary)
        work.set(player.ref, "RESOURCES_USED", Math.addExact(used, amount - spentTemporary))
    }

    private fun setTavernCounter(source: SimEntityRef, amount: Int) {
        work.set(source, "TAG_SCRIPT_DATA_NUM_1", amount)
        if ("2" in work.entity(source).tags) work.set(source, "2", amount)
    }

    private fun startDormancy(ref: SimEntityRef) {
        val minion = work.entity(ref)
        if (work.recruit != null || minion.zone != "PLAY" || minion.number("SILENCED") == 1) return
        val turns = machine.rules.find(minion.cardId)?.baseTags?.get("DORMANT_FOR_TURNS")?.toIntOrNull() ?: return
        work.set(ref, "DORMANT", 1)
        work.set(ref, "DORMANT_TURNS_REMAINING", turns)
    }

    private fun advanceDormancy(ref: SimEntityRef) {
        val minion = work.entity(ref)
        if (minion.zone != "PLAY" || minion.number("DORMANT") != 1) return
        val remaining = minion.number("DORMANT_TURNS_REMAINING") ?: machine.informationValue(
            "dormancy:$ref", "需要该休眠随从回合开始前的剩余休眠回合数").toIntOrNull()
        if (remaining == null || remaining <= 0) throw UnsupportedMechanic("剩余休眠回合数必须为正数")
        work.set(ref, "DORMANT_TURNS_REMAINING", remaining - 1)
        if (remaining == 1) {
            val awake = work.entity(ref)
            work.replace(awake.copy(tags = awake.tags + mapOf("DORMANT" to "0", "UNTOUCHABLE" to "0", "EXHAUSTED" to "1"),
                turnState = awake.turnState.copy(attackEntryRestricted = true)))
            machine.emit(EventKindEnum.AWAKENED, ref, ref)
        }
    }

    fun place(entity: SimEntity, playerId: Int, position: Int?, emitSummon: Boolean) {
        val board = board(playerId)
        if (board.size >= 7) throw UnsupportedMechanic("打出动作没有可用战场位置")
        val index = position ?: board.size
        require(index in 0..board.size) { "目标战场位置不合法：$index" }
        val order = work.nextAbilityId++
        val tags = entity.tags + mapOf("ZONE" to "PLAY", "CONTROLLER" to playerId.toString(),
            "ZONE_POSITION" to (index + 1).toString(), "JUST_PLAYED" to "1", "NUM_TURNS_IN_PLAY" to "0")
        val entry = if (work.recruit != null) mapOf("EXHAUSTED" to "1") else mapOf("NUM_ATTACKS_THIS_TURN" to "0",
            "EXHAUSTED" to if (entity.tags["CARDTYPE"] == "LOCATION") "0" else "1")
        work.replace(entity.copy(tags = tags + entry, enteredOrder = order, turnState = EntityTurnState(
            attackEntryRestricted = true.takeIf { work.recruit == null && entity.tags["CARDTYPE"] == "MINION" })))
        if (entity.zone == "HAND" && entity.tags["SILENCED"] != "1") {
            val printed = machine.rules.find(entity.cardId)?.baseTags
            for (keyword in listOf("SPELLBURST", "FRENZY")) {
                if (keyword !in entity.tags && printed?.get(keyword) == "1") work.set(entity.ref, keyword, 1)
            }
        }
        val ordered = board.toMutableList().apply { add(index, work.entity(entity.ref)) }
        ordered.forEachIndexed { offset, card -> work.set(card.ref, "ZONE_POSITION", offset + 1) }
        if (entity.zone == "HAND") work.compact(playerId, "HAND")
        startDormancy(entity.ref)
        if (emitSummon) {
            if (entity.cardId in TavernMechs.automatons && work.isTavernPlayer(playerId)) {
                val player = player(playerId)
                val total = machine.number(player.ref, TavernMechs.automatonCount)
                if (total < 0) throw UnsupportedMechanic("星元自动机召唤总数不能为负数")
                work.set(player.ref, TavernMechs.automatonCount, Math.incrementExact(total))
            }
            machine.emit(EventKindEnum.SUMMONED, entity.ref, entity.ref)
        }
    }

    fun recruitMinion(effect: Effect.RecruitMinion, context: AbilityContext, previous: SimEntityRef? = null) {
        if (effect.count < 0) throw UnsupportedMechanic("招募数量不能为负数")
        val playerId = context.controllerId
        val board = board(playerId)
        if (effect.count == 0 || board.size >= 7) return
        val query = machine.query(context)
        val zone = if (effect.fromHand) "HAND" else "DECK"
        val cards = query.select(EntitySelector.InZone(zone, SideEnum.FRIENDLY))
        val owner = player(playerId)
        val count = if (effect.fromHand) cards.size else machine.number(owner.ref, "NUM_CARDS_IN_DECK")
        if (count != cards.size) throw UnsupportedMechanic("招募需要完整牌库：记录 $count 张，已知 ${cards.size} 张")
        val candidates = cards.filter { ref ->
            val type = query.text(ref, "CARDTYPE")
            if (type in setOf("INVALID", "UNKNOWN")) throw RequiredInformation(
                ResolutionQuery.attributeKey(ref, "CARDTYPE"), "召唤需要候选实体的类型"
            )
            type == "MINION" && query.select(EntitySelector.Filtered(EntitySelector.Ref(ref), effect.condition)).isNotEmpty()
        }
        if (candidates.isEmpty()) return
        val positions = cards.associateWith { machine.number(it, "ZONE_POSITION") }
        if (positions.values.sorted() != (1..count).toList()) throw UnsupportedMechanic("召唤需要完整且连续的 $zone 位置")
        val ref = candidates.singleOrNull() ?: machine.selectRandom(candidates.sortedBy(positions::getValue), 1, true).single()
        val minion = work.entity(ref)
        val cardId = minion.cardId ?: throw RequiredInformation("card:$ref", "招募需要选中随从的身份")
        val definition = machine.rules[cardId] ?: throw UnsupportedMechanic("招募的随从未注册：$cardId")
        if (definition.baseTags["CARDTYPE"] != "MINION") throw UnsupportedMechanic("招募的实体身份与类型不一致：$cardId")
        if (definition.unsupportedFeatures.isNotEmpty()) throw UnsupportedMechanic(definition.unsupportedFeatures.joinToString("；"))
        val index = previous?.let { prior -> board.indexOfFirst { it.ref == prior }.takeIf { it >= 0 }?.plus(1) }
            ?: effect.position?.let(query::value)
        if (index != null && index !in 0..board.size) throw UnsupportedMechanic("招募位置无效：$index")
        place(minion, playerId, index, emitSummon = false)
        if (!effect.fromHand) {
            work.set(owner.ref, "NUM_CARDS_IN_DECK", count - 1)
            work.compact(playerId, "DECK")
        }
        machine.emit(EventKindEnum.SUMMONED, ref, ref)
        if (effect.count > 1) machine.recruitNext(effect.copy(count = effect.count - 1), context, ref)
    }

    private fun printedMinionCost(ref: SimEntityRef, context: AbilityContext): Int {
        val death = context.event?.takeIf { it.kind == EventKindEnum.DIED && it.target == ref }
        val identity = if (death == null) {
            work.entity(ref).cardId ?: machine.informationValue("card:$ref", "同费召唤需要目标随从的卡牌身份")
        } else {
            death.lastKnown?.entity?.cardId
                ?: machine.informationValue("death-card:${death.order}:$ref", "同费召唤需要随从死亡时的卡牌身份")
        }
        val tags = machine.rules[identity]?.baseTags
        if (tags?.get("CARDTYPE") != "MINION") throw UnsupportedMechanic("同费召唤需要已知的随从身份：$identity")
        return tags["COST"]?.toIntOrNull() ?: throw UnsupportedMechanic("随从缺少印刷费用：$identity")
    }

    fun summonRandomMinion(effect: Effect.SummonRandomMinion, context: AbilityContext, previous: SimEntityRef? = null) {
        if (work.recruit != null) throw UnsupportedMechanic("构筑随机召唤需要普通对局")
        val player = machine.query(context).player(effect.side)
        val board = board(player)
        if (board.size >= 7) return
        val printedCostOf = effect.printedCostOf
        val cost = if (printedCostOf == null) effect.costValue?.let(machine.query(context)::value) else {
            val refs = machine.query(context).select(printedCostOf)
            if (refs.isEmpty()) return
            val ref = refs.singleOrNull() ?: throw UnsupportedMechanic("同费召唤需要一个随从作为费用来源")
            printedMinionCost(ref, context)
        }
        val resolved = if (cost == null) effect else {
            if (cost < 0) throw UnsupportedMechanic("随机召唤的动态费用不能为负数：$cost")
            effect.copy(cost = cost, costValue = null, printedCostOf = null)
        }
        val cardId = machine.randomMinion(resolved, context) ?: return
        val position = effect.position?.let { initial ->
            board.indexOfFirst { it.ref == previous }.takeIf { it >= 0 }?.let { IntValue.Constant(it + 1) } ?: initial
        }
        val minion = summon(cardId, player, position, context) ?: return
        if (effect.count > 1) machine.summonRandomNext(resolved.copy(count = effect.count - 1), context, minion.ref)
    }

    private fun summon(cardId: String, playerId: Int, position: IntValue?, context: AbilityContext): SimEntity? {
        val boardSize = work.zone(playerId, "PLAY").count { it.tags["CARDTYPE"] in setOf("MINION", "LOCATION") }
        if (!hasSummonSpace(playerId, boardSize, cardId)) return null
        val index = position?.let { machine.query(context).value(it) }
        if (index != null && index !in 0..boardSize) throw UnsupportedMechanic("召唤目标战场位置不合法：$index")
        val entity = create(cardId, playerId)
        work.replace(entity)
        place(entity, playerId, index, true)
        return work.entity(entity.ref)
    }

    fun reborn(last: LastKnownEntity, position: Int) {
        val playerId = requireNotNull(last.controllerId)
        val board = board(playerId)
        if (!hasSummonSpace(playerId, board.size, last.entity.cardId)) return
        val cardId = requireNotNull(last.entity.cardId)
        val definition = machine.rules[cardId] ?: throw UnsupportedMechanic("复生缺少基础定义：$cardId")
        val health = definition.baseTags["HEALTH"]?.toIntOrNull()
        val attack = definition.baseTags["ATK"]?.toIntOrNull()
        if (definition.baseTags["CARDTYPE"] != "MINION" || health == null || health < 1 || attack == null || attack < 0)
            throw UnsupportedMechanic("复生需要完整的随从基础攻击力和生命值：$cardId")
        val entity = create(cardId, playerId).let {
            it.copy(tags = it.tags + mapOf("REBORN" to "0", "DAMAGE" to (health - 1).toString()))
        }
        work.replace(entity)
        place(entity, playerId, position.coerceIn(0, board.size), true)
    }

    fun addEchoCopy(cardId: String, context: AbilityContext) {
        addToHand(cardId, context.controllerId, context, echoCopy = true)
    }

    fun addSpellcraftToHand(grant: PendingSpellcraft, playerId: Int): Boolean {
        val ref = addToHand(grant.cardId, playerId, AbilityContext(work.freeze(), grant.source, playerId)) ?: return false
        work.set(ref, "CREATOR", requireNotNull(work.recruit).actionId(grant.source))
        grant.tier?.let { work.set(ref, "TAG_SCRIPT_DATA_NUM_1", it) }
        return true
    }

    fun addTwinspellCopy(cardId: String, context: AbilityContext) {
        addToHand(cardId, context.controllerId, context, replaceSource = true)
    }

    fun addSizeForms(played: SimEntity, definition: CardRuleDefinition, context: AbilityContext) {
        if (played.number("SILENCED") == 1) return
        var offset = 0
        for ((keyword, identity) in sizeForms) {
            val form = definition.baseTags[identity] ?: continue
            if ((played.number(keyword) ?: definition.baseTags[keyword]?.toInt()) != 1) continue
            val former = played.position ?: if (work.zone(context.controllerId, "HAND").isEmpty()) 1 else
                machine.informationValue("played-hand-position:${played.ref}", "生成尺寸衍生牌需要来源的原手牌位置").toInt()
            addToHand(form, context.controllerId, context, insertPosition = former + offset) ?: break
            offset++
        }
    }

    private fun addHandReward(id: String, selector: EntitySelector.Chosen, after: EffectProgram, context: AbilityContext) {
        val card = addToHand(id, context.controllerId, context) ?: return
        if (after.effects.isEmpty()) return
        val selected = context.selections + (selector.key to listOf(card))
        val bound = context.forEffect(work.freeze(), selections = selected)
        machine.pushProgram(after, bound)
    }

    private fun addToHand(cardId: String, playerId: Int, context: AbilityContext, poolTier: Int? = null,
                          echoCopy: Boolean = false, replaceSource: Boolean = false, copiedProduct: SimEntity? = null,
                          insertPosition: Int? = null, discovered: TavernTimewarpedDiscover.Reward? = null,
                          handCopy: SimEntity? = null, prepare: ((SimEntityRef) -> Unit)? = null): SimEntityRef? {
        val limit = machine.number(player(playerId).ref, "MAXHANDSIZE")
        val query = machine.query(context)
        val hand = work.entities.values.filter { entity ->
            if (entity.tags["CARDTYPE"] in setOf("GAME", "PLAYER")) return@filter false
            val zone = entity.zone ?: if (entity.controllerId == null || entity.controllerId == playerId)
                query.text(entity.ref, "ZONE") else null
            zone == "HAND" && query.number(entity.ref, "CONTROLLER") == playerId
        }
        if (hand.size >= limit) return null
        val position = if (replaceSource && hand.isNotEmpty()) {
            val sourcePosition = machine.number(context.source, "ZONE_POSITION")
            val occupied = hand.map { machine.number(it.ref, "ZONE_POSITION") } + sourcePosition
            if (occupied.any { it <= 0 } || occupied.distinct().size != occupied.size)
                throw UnsupportedMechanic("双生法术需要明确且不重复的手牌位置")
            sourcePosition
        } else {
            val positions = hand.map { machine.number(it.ref, "ZONE_POSITION") }
            if (positions.sorted() != (1..hand.size).toList())
                throw UnsupportedMechanic("生成手牌需要完整且连续的手牌位置")
            if (insertPosition != null) {
                if (insertPosition !in 1..hand.size + 1) throw UnsupportedMechanic("插入位置超出当前手牌范围")
                for (other in hand) {
                    val slot = requireNotNull(other.position)
                    if (slot >= insertPosition) work.set(other.ref, "ZONE_POSITION", slot + 1)
                }
            }
            insertPosition ?: (hand.size + 1)
        }
        val entity = if (handCopy != null) copyCurrentCard(handCopy, playerId)
        else if (copiedProduct == null) discovered?.observed ?: create(cardId, playerId) else {
            val shop = requireNotNull(work.recruit)
            if (work.entities.values.any { it.zone == "PLAY" && it.tags["CARDTYPE"] == "ENCHANTMENT" &&
                    it.number("ATTACHED") == shop.actionId(copiedProduct.ref) })
                throw UnsupportedMechanic("获取商品复制需要完整的附魔实例和授予能力")
            val dynamic = mapOf("DEATHRATTLE" to AbilityKindEnum.DEATHRATTLE, "TRIGGER_VISUAL" to AbilityKindEnum.TRIGGER,
                "AURA" to AbilityKindEnum.AURA)
            if (copiedProduct.number("SILENCED") != 1 && dynamic.any { (tag, kind) ->
                    (copiedProduct.number(tag) ?: 0) > 0 && copiedProduct.abilities.none { it.definition.kind == kind }
                }) throw UnsupportedMechanic("获取商品复制需要恢复已观测的动态能力")
            val copy = copyCurrentCard(copiedProduct, playerId)
            copy.copy(tags = copy.tags + mapOf("CONTROLLER" to playerId.toString(), "HAS_DRAG_TO_BUY" to "0",
                "FROZEN" to "0", "COST" to "0", "CREATOR" to shop.actionId(context.source).toString(),
                "BACON_TRIPLE_CANDIDATE" to "0"), turnState = EntityTurnState())
        }
        val handTags = mapOf("OWNER" to playerId.toString(), "ZONE" to "HAND",
            "ZONE_POSITION" to position.toString(), "NUM_TURNS_IN_HAND" to "0")
        val recruit = work.recruit
        val recruitTags = when {
            recruit != null && entity.tags["CARDTYPE"] == "BATTLEGROUND_SPELL" ->
                mapOf("CARDTYPE" to "SPELL", "COST" to "0", "NUM_TURNS_IN_HAND" to "1")
            poolTier != null || copiedProduct != null || discovered != null ->
                mapOf("CONTROLLER" to playerId.toString(), "COST" to "0", "NUM_TURNS_IN_HAND" to "1")
            else -> emptyMap()
        }
        val slot = work.entities[context.source]
        val trinketReward = if (recruit != null && slot?.tags?.get("CARDTYPE") == "BATTLEGROUND_TRINKET") {
            val reward = mapOf("CREATOR" to recruit.actionId(slot.ref).toString(), "COST" to "0",
                "TAG_LAST_KNOWN_COST_IN_HAND" to "0", "NUM_TURNS_IN_HAND" to "1")
            val dbfId = machine.rules.find(slot.cardId)?.tavernTrinketDbfId
            if (dbfId == null) reward else reward + ("CREATOR_DBID" to dbfId.toString())
        } else emptyMap()
        val tierTag = poolTier?.let { mapOf("TECH_LEVEL" to it.toString()) }.orEmpty()
        val echoTags = if (echoCopy) mapOf("GHOSTLY" to "1") else emptyMap()
        if (prepare != null) {
            work.replace(entity)
            prepare(entity.ref)
        }
        val ready = if (prepare == null) entity else work.entity(entity.ref)
        work.replace(ready.copy(tags = ready.tags + handTags + recruitTags + trinketReward + tierTag + echoTags,
            turnState = entity.turnState.copy(echoCopy = echoCopy)))
        val pool = recruit?.pool
        if (copiedProduct != null && pool != null) {
            val inventory = TavernPoolDraw.reserveCopy(machine, pool, copiedProduct, entity.ref)
            work.recruit = recruit.copy(pool = inventory)
        } else if (poolTier != null && pool != null && entity.tags["CARDTYPE"] == "MINION") {
            val poolCard = discovered?.poolCardId ?: cardId
            if (poolCard !in pool.reservations[entity.ref].orEmpty()) {
                val remaining = pool.available.getValue(poolCard) - 1
                check(remaining >= 0)
                work.recruit = recruit.copy(pool = pool.withInventory(pool.available + (poolCard to remaining),
                    pool.reservations + (entity.ref to listOf(poolCard))))
            }
        }
        if (copiedProduct != null && (entity.number("BACON_TRIPLED_BASE_MINION_ID") ?: 0) > 0) {
            val current = requireNotNull(work.recruit)
            work.recruit = current.copy(tripleRewards = current.tripleRewards +
                (entity.ref to FlagStateEnum.UNKNOWN))
        }
        if (copiedProduct != null) TavernShop.retainAuras(machine, copiedProduct.ref, entity.ref)
        TavernTriples.gained(machine, entity.ref)
        return entity.ref
    }

    internal fun create(cardId: String, playerId: Int): SimEntity {
        val definition = machine.rules[cardId] ?: throw UnsupportedMechanic("生成卡牌缺少定义：$cardId")
        if (definition.unsupportedFeatures.isNotEmpty()) throw UnsupportedMechanic(definition.unsupportedFeatures.joinToString("；"))
        val ref = work.newReference()
        val tags = generatedDefaults + definition.baseTags + mapOf("CONTROLLER" to playerId.toString(), "ZONE" to "SETASIDE", "ZONE_POSITION" to "0")
        val gemTags = if (TavernBloodGems.isGem(cardId) && work.isTavernPlayer(playerId))
            TavernBloodGems.generatedStats(machine, player(playerId), definition) else emptyMap()
        val blueStats = if (work.recruit?.playerId == playerId) TavernDeepBlues.generatedStats(machine, definition) else emptyMap()
        val stats = if (work.recruit?.playerId == playerId) TavernSpellCount.generated(machine, definition, tags + gemTags + blueStats)
            else tags + gemTags + blueStats
        return SimEntity(ref, cardId, TavernAberrations.generatedStats(machine, cardId, playerId, stats),
            work.instantiate(ref, definition.abilities), races = definition.baseRaces)
    }

    fun equip(entity: SimEntity, playerId: Int) {
        val hero = hero(playerId)
        val previous = work.zone(playerId, "PLAY").filter { it.tags["CARDTYPE"] == "WEAPON" }
        val beforeEntities = work.entities.values.toList()
        previous.forEach { machine.destroyed += it.ref }
        val active = work.currentPlayerId == playerId
        val tags =
            entity.tags + mapOf("ZONE" to "PLAY", "ZONE_POSITION" to "0", "EXHAUSTED" to if (active) "0" else "1")
        work.replace(entity.copy(tags = tags, enteredOrder = work.nextAbilityId++))
        if (active) {
            val oldAttack = previous.sumOf { machine.number(it.ref, "ATK") }
            work.set(
                hero.ref,
                "ATK",
                Math.addExact(machine.rawNumber(hero.ref, "ATK") - oldAttack, machine.number(entity.ref, "ATK"))
            )
            val currentWeapons =
                work.entities.values.filterNot { candidate -> previous.any { it.ref == candidate.ref } }
            work.replace(
                AttackReadiness.refresh(work.entity(hero.ref), hero, currentWeapons, beforeEntities),
                refreshReadiness = false
            )
        }
        if (entity.zone == "HAND") work.compact(playerId, "HAND")
    }

    private fun armorForKills(effect: Effect.ArmorForKills, context: AbilityContext) {
        val query = machine.query(context)
        val targets = query.select(effect.targets).distinct().filter { ref ->
            val entity = work.entity(ref)
            entity.zone == "PLAY" && entity.tags["CARDTYPE"] == "MINION" &&
                (entity.number("DORMANT") ?: 0) == 0 && (entity.number("UNTOUCHABLE") ?: 0) == 0 &&
                ref !in machine.destroyed && machine.number(ref, "DAMAGE") < machine.number(ref, "HEALTH")
        }
        val damageAmount = effect.damage
        if (damageAmount == null) machine.destroyed.addAll(targets)
        else damage(targets, query.value(damageAmount), DamageKindEnum.SPELL, context)
        val killed = targets.count { ref ->
            ref in machine.destroyed || machine.number(ref, "DAMAGE") >= machine.number(ref, "HEALTH")
        }
        if (killed == 0) return
        val gain = Effect.GainArmor(EntitySelector.Hero(SideEnum.FRIENDLY), Math.multiplyExact(killed, effect.armorPerMinion))
        machine.pushProgram(EffectProgram(listOf(gain)), context)
    }

    fun damage(
        targets: List<SimEntityRef>, amount: Int, kind: DamageKindEnum, context: AbilityContext,
        sourceRef: SimEntityRef? = context.source,
    ) {
        require(amount >= 0) { "伤害不能为负数" }
        val bonus = when (kind) {
            DamageKindEnum.SPELL -> work.zone(context.controllerId, "PLAY").sumOf { it.number("SPELLPOWER") ?: 0 }
            DamageKindEnum.HERO_POWER -> machine.query(context).value(IntValue.Tag(EntitySelector.Controller, "CURRENT_HEROPOWER_DAMAGE_BONUS"))
            else -> 0
        }
        val finalAmount = Math.addExact(amount, bonus)
        for (targetRef in targets) {
            val target = work.entities[targetRef] ?: continue
            if (target.zone != "PLAY" || target.tags["CARDTYPE"] !in setOf("HERO", "MINION") ||
                target.isTavernGhostHero || target.number("IMMUNE")?.let { it > 0 } == true || (target.number("DORMANT") ?: 0) > 0 ||
                target.number("UNTOUCHABLE")?.let { it > 0 } == true || finalAmount == 0
            ) continue
            if (target.number("DIVINE_SHIELD")?.let { it > 0 } == true) {
                val remaining = target.number(TavernMechs.extraShieldHits) ?: 0
                if (remaining > 0) work.set(targetRef, TavernMechs.extraShieldHits, remaining - 1)
                else {
                    consumeKeyword(target, "DIVINE_SHIELD")
                    emitShieldLoss(target)
                }
                if (work.isTavernPlayer(requireNotNull(target.controllerId)))
                    machine.emit(EventKindEnum.DIVINE_SHIELD_PREVENTED_DAMAGE, sourceRef, targetRef, finalAmount)
                continue
            }
            val armor = if (target.tags["CARDTYPE"] == "HERO") machine.number(targetRef, "ARMOR") else 0
            val absorbed = minOf(armor, finalAmount)
            if (absorbed > 0) work.set(targetRef, "ARMOR", armor - absorbed)
            work.set(targetRef, "DAMAGE", Math.addExact(machine.number(targetRef, "DAMAGE"), finalAmount - absorbed))
            val afterDamage = work.entity(targetRef)
            val source = sourceRef?.let { work.entities[it] ?: context.lastKnown?.entity }
            val minionHit = target.tags["CARDTYPE"] == "MINION"
            val poisonous = minionHit && source != null && if (kind == DamageKindEnum.COMBAT)
                combatKeyword(source, "POISONOUS", work.entities.values) else (source.number("POISONOUS") ?: 0) > 0
            val venomousSource = source?.takeIf { minionHit && work.recruit == null && it.ref in work.entities &&
                it.zone == "PLAY" && it.tags["CARDTYPE"] == "MINION" && (it.number("VENOMOUS") ?: 0) > 0 }
            val poisoned = poisonous || venomousSource != null
            if (minionHit && targetRef !in machine.destroyed)
                machine.rememberKiller(target, source, afterDamage.number("DAMAGE"), poisoned)
            if (poisoned) machine.destroyed += targetRef
            machine.emit(EventKindEnum.DAMAGED, sourceRef, targetRef, finalAmount,
                LastKnownEntity(afterDamage, afterDamage.position, afterDamage.controllerId,
                    markedForDestruction = targetRef in machine.destroyed))
            machine.rememberHeroDamage(afterDamage, absorbed)
            if (target.tags["CARDTYPE"] == "HERO" && target.controllerId?.let(work::isTavernPlayer) == true) {
                val owner = player(requireNotNull(target.controllerId))
                val tag = GameTags.TAVERN_HERO_DAMAGE_TAKEN.name
                owner.number(tag)?.let { work.set(owner.ref, tag, Math.addExact(it, finalAmount)) }
            }
            if (venomousSource != null) consumeKeyword(work.entity(venomousSource.ref), "VENOMOUS")
            if (source != null && (if (kind == DamageKindEnum.COMBAT) combatKeyword(source, "LIFESTEAL", work.entities.values) else source.number("LIFESTEAL")?.let { it > 0 } == true)) heal(listOf(hero(context.controllerId).ref), finalAmount, context)
        }
    }

    private fun heal(targets: List<SimEntityRef>, amount: Int, context: AbilityContext) {
        require(amount >= 0) { "治疗量不能为负数" }
        heal(targets, context) { amount }
    }

    private fun heal(targets: List<SimEntityRef>, context: AbilityContext, healingAmount: (SimEntityRef) -> Int) {
        for (ref in targets) {
            val target = work.entities[ref] ?: continue
            if (target.zone != "PLAY" || target.isTavernGhostHero || target.tags["CARDTYPE"] !in setOf("HERO", "MINION")) continue
            val damage = machine.number(ref, "DAMAGE")
            val amount = healingAmount(ref)
            val restored = minOf(damage, amount)
            if (restored > 0) {
                work.set(ref, "DAMAGE", damage - restored)
                machine.emit(EventKindEnum.HEALED, context.source, ref, restored)
            }
            if (amount > restored) machine.emit(EventKindEnum.OVERHEALED, context.source, ref, amount - restored)
        }
    }

    fun combat(attackerRef: SimEntityRef, targetRef: SimEntityRef, forced: Boolean) {
        val attacker = work.entity(attackerRef)
        val target = work.entity(targetRef)
        if (!forced) {
            for (participant in listOf(attacker, target)) {
                val zone = participant.zone
                val type = participant.tags["CARDTYPE"]
                if (zone != null && zone !in setOf("PLAY", "UNKNOWN", "INVALID"))
                    throw UnsupportedMechanic("普通攻击的双方必须位于战场")
                if (type != null && type !in setOf("HERO", "MINION", "UNKNOWN", "INVALID"))
                    throw UnsupportedMechanic("普通攻击的双方必须是英雄或随从")
            }
            for (participant in listOf(attacker, target)) {
                for (tag in listOf("ZONE", "CARDTYPE")) {
                    if (participant.tags[tag] in setOf(null, "UNKNOWN", "INVALID"))
                        throw RequiredInformation(ResolutionQuery.attributeKey(participant.ref, tag),
                            "普通攻击需要确认双方的 $tag")
                }
            }
        }
        if (attacker.zone != "PLAY" || target.zone != "PLAY") return
        if (forced && ((attacker.number("DORMANT") ?: 0) > 0 || (target.number("DORMANT") ?: 0) > 0)) return
        if (!forced) validateAttack(attacker, target)
        machine.prepareCombat(attacker, target, forced)
    }

    fun finishCombatPreparation(original: SimEntity) {
        val attacker = work.entity(original.ref)
        if (attacker.zone != "PLAY" || attacker.enteredOrder != original.enteredOrder || (attacker.number("STEALTH") ?: 0) <= 0) return
        consumeKeyword(attacker, "STEALTH")
    }

    private fun emitShieldLoss(previous: SimEntity) {
        if (previous.zone == "PLAY" && previous.tags["CARDTYPE"] == "MINION" &&
            (previous.number("DIVINE_SHIELD") ?: 0) > 0 && (work.entity(previous.ref).number("DIVINE_SHIELD") ?: 0) <= 0) {
            if ((work.entity(previous.ref).number(TavernMechs.extraShieldHits) ?: 0) > 0)
                work.set(previous.ref, TavernMechs.extraShieldHits, 0)
            machine.emit(EventKindEnum.DIVINE_SHIELD_LOST, previous.ref, previous.ref)
        }
    }

    internal fun stripTavernBonusKeywords(target: SimEntityRef) {
        val original = work.entity(target)
        for (tag in ResolutionQuery.bonusKeywordTags) {
            if (machine.number(target, tag) > 0) consumeKeyword(work.entity(target), tag)
        }
        emitShieldLoss(original)
    }

    private fun consumeKeyword(entity: SimEntity, tag: String) {
        val aura = work.auraContributions.filter { it.target == entity.ref }.sumOf { it.modifiers[tag] ?: 0 }
        val enchantments = entity.enchantments.mapNotNull { instance ->
            val definition = instance.definition
            if (tag !in definition.modifiers) instance else {
                val modifiers = definition.modifiers - tag
                if (modifiers.isEmpty() && definition.abilities.isEmpty() && instance.assignedStats.isEmpty())
                    return@mapNotNull null
                val remaining = EnchantmentDefinition(definition.id, modifiers, definition.abilities,
                    definition.duration, definition.removableBySilence)
                EnchantmentInstance(instance.id, instance.source, remaining, instance.acquiredOrder, instance.assignedStats)
            }
        }
        work.replace(entity.copy(tags = entity.tags + (tag to aura.toString()), enchantments = enchantments))
    }

    fun combatDamage(originalAttacker: SimEntity, originalTarget: SimEntity, forced: Boolean) {
        val attackerRef = originalAttacker.ref
        val targetRef = originalTarget.ref
        val attacker = work.entity(attackerRef)
        val target = work.entity(targetRef)
        if (attacker.zone != "PLAY" || target.zone != "PLAY" || attacker.enteredOrder != originalAttacker.enteredOrder ||
            target.enteredOrder != originalTarget.enteredOrder || (attacker.number("DORMANT") ?: 0) > 0 ||
            (target.number("DORMANT") ?: 0) > 0) return
        val attack = machine.number(attackerRef, "ATK")
        val retaliation = if (target.tags["CARDTYPE"] == "HERO") 0 else machine.number(targetRef, "ATK")
        if (!forced) {
            val used = machine.number(attackerRef, "NUM_ATTACKS_THIS_TURN") + 1
            work.set(attackerRef, "NUM_ATTACKS_THIS_TURN", used)
            work.set(attackerRef, "EXHAUSTED", if (used >= attackLimit(attacker, work.entities.values)) 1 else 0)
        } else if (attacker.number("FROZEN")?.let { it > 0 } == true) {
            work.replace(attacker.copy(turnState = attacker.turnState.copy(thawAtTurnEnd = null)))
        }
        val attackContext = AbilityContext(work.freeze(), attackerRef, machine.controller(attackerRef))
        val defendContext = AbilityContext(work.freeze(), targetRef, machine.controller(targetRef))
        val adjacent = if (target.tags["CARDTYPE"] == "MINION" && combatKeyword(attacker, "CLEAVE", work.entities.values)) {
            machine.query(attackContext, strictMembership = true).select(EntitySelector.Adjacent(EntitySelector.Ref(targetRef)))
        } else emptyList()
        val directDamage = if ((target.number("KEYWORD_RESILIENT") ?: 0) > 0) attack - attack / 2 else attack
        damage(listOf(targetRef), directDamage, DamageKindEnum.COMBAT, attackContext)
        if (adjacent.isNotEmpty()) damage(adjacent, attack, DamageKindEnum.COMBAT, attackContext)
        if (!combatKeyword(attacker, "IMMUNE_WHILE_ATTACKING", work.entities.values))
            damage(listOf(attackerRef), retaliation, DamageKindEnum.COMBAT, defendContext)
        machine.emit(EventKindEnum.ATTACKED, attackerRef, targetRef)
        if (!forced && attacker.tags["CARDTYPE"] == "HERO") {
            work.zone(machine.controller(attackerRef), "PLAY").singleOrNull { it.tags["CARDTYPE"] == "WEAPON" }?.let {
                spendWeaponDurability(it, 1)
            }
        }
    }

    private fun spendWeaponDurability(weapon: SimEntity, amount: Int) {
        if ((weapon.number("IMMUNE") ?: 0) > 0) return
        work.set(weapon.ref, "DAMAGE", Math.addExact(machine.number(weapon.ref, "DAMAGE"), amount))
    }

    private fun validateAttack(attacker: SimEntity, target: SimEntity) {
        val attack = machine.number(attacker.ref, "ATK")
        if (attacker.controllerId != work.currentPlayerId || attack <= 0 || !AttackReadiness.canAttack(attacker, work.entities.values)) throw UnsupportedMechanic("攻击者当前不能攻击")
        if (machine.controller(target.ref) == attacker.controllerId) throw UnsupportedMechanic("普通攻击不能以友方角色为目标")
        if ((target.number("STEALTH") ?: 0) > 0 || target.number("IMMUNE")?.let { it > 0 } == true ||
            (target.number("DORMANT") ?: 0) > 0 || target.tags["CANT_BE_ATTACKED"] == "1")
            throw UnsupportedMechanic("普通攻击不能选择受保护的目标")
        if (!(target.tags["CARDTYPE"] == "MINION" && target.number("TAUNT")?.let { it > 0 } == true) &&
            work.entities.values.any {
                it.controllerId != null && it.controllerId != attacker.controllerId && it.zone == "PLAY" &&
                    it.tags["CARDTYPE"] == "MINION" && it.number("TAUNT")?.let { it > 0 } == true &&
                    (it.number("STEALTH") ?: 0) <= 0 && it.number("IMMUNE")?.let { it > 0 } != true &&
                    (it.number("DORMANT") ?: 0) <= 0 && it.tags["CANT_BE_ATTACKED"] != "1"
            }) throw UnsupportedMechanic("普通攻击必须以可攻击的敌方嘲讽随从为目标")
        val used = machine.number(attacker.ref, "NUM_ATTACKS_THIS_TURN")
        val limit = attackLimit(attacker, work.entities.values)
        if (target.tags["CARDTYPE"] == "HERO" && !AttackReadiness.canAttackHero(attacker, work.entities.values))
            throw UnsupportedMechanic("攻击者当前不能攻击英雄")
        if (used >= limit) throw UnsupportedMechanic("攻击次数已经耗尽")
    }


    private fun drawType(cardType: DrawCardTypeEnum, playerId: Int, context: AbilityContext) {
        val count = machine.number(player(playerId).ref, "NUM_CARDS_IN_DECK")
        val deck = work.zone(playerId, "DECK")
        if (deck.size != count) throw UnsupportedMechanic("按类型抽牌需要完整牌库状态：玩家 $playerId 的牌库计数为 $count，但仅有 ${deck.size} 个牌库实体")
        val query = machine.query(context)
        val candidates = deck.filter {
            val type = query.text(it.ref, "CARDTYPE")
            if (type in setOf("INVALID", "UNKNOWN")) throw RequiredInformation(
                ResolutionQuery.attributeKey(it.ref, "CARDTYPE"), "按类型抽牌需要牌库实体的类型")
            type == cardType.name
        }
        if (candidates.isEmpty()) return
        val positions = deck.map { query.number(it.ref, "ZONE_POSITION") }
        if (positions.toSet() != (1..count).toSet()) {
            throw UnsupportedMechanic("按类型抽牌需要完整牌库次序，以保留未抽取卡牌的位置")
        }
        val selected = if (candidates.size == 1) candidates.single() else work.entity(
            machine.selectRandom(candidates.sortedBy { it.position }.map { it.ref }, 1, true).single())
        val cardId = selected.cardId ?: throw RequiredInformation("card:${selected.ref}", "按类型抽牌需要选中牌的身份")
        val definition = machine.rules[cardId] ?: throw UnsupportedMechanic("抽到的卡牌未注册：$cardId")
        val drawn = selected.copy(abilities = if (selected.abilities.isNotEmpty()) selected.abilities
            else work.instantiate(selected.ref, definition.abilities))
        finishDraw(drawn, playerId, count, context)
    }

    private fun shuffleIntoDeck(effect: Effect.ShuffleIntoDeck, owner: Int) {
        if (effect.count == 0) return
        val player = player(owner)
        val oldCount = machine.number(player.ref, "NUM_CARDS_IN_DECK")
        if (oldCount < 0) throw UnsupportedMechanic("牌库计数不能为负数")
        val added = minOf(effect.count, (99 - oldCount).coerceAtLeast(0))
        if (added == 0) return
        val known = work.zone(owner, "DECK")
        if (known.size > oldCount) throw UnsupportedMechanic("已知牌库实体超过牌库计数")
        val count = oldCount + added
        val slots = (1..count).toMutableList()
        fun nextPosition(): Int {
            val index = if (slots.size == 1) 0 else machine.randomOutcome(List(slots.size) { 1.0 }, "洗牌后的牌库位置")
            return slots.removeAt(index)
        }
        val positions = List(known.size + added) { nextPosition() }
        known.forEachIndexed { i, entity -> work.set(entity.ref, "ZONE_POSITION", positions[i]) }
        repeat(added) { i ->
            val entity = create(effect.cardId, owner)
            work.replace(entity.copy(tags = entity.tags + mapOf("ZONE" to "DECK", "ZONE_POSITION" to positions[known.size + i].toString())))
        }
        work.set(player.ref, "NUM_CARDS_IN_DECK", count)
    }

    fun trade(entity: SimEntity, cost: Int, context: AbilityContext) {
        val owner = context.controllerId
        val player = player(owner)
        val count = machine.number(player.ref, "NUM_CARDS_IN_DECK")
        if (count <= 0) throw UnsupportedMechanic("空牌库不能交易")
        val positions = deckPositions(owner, count, 1)
        spendMana(owner, cost)
        val slot = if (count == 1) 1 else machine.randomOutcome(List(count + 1) { 1.0 }, "交易卡牌插入牌库的位置") + 1
        for ((card, position) in positions) work.set(card, "ZONE_POSITION", if (position >= slot) position + 1 else position)
        work.replace(entity.copy(tags = entity.tags + mapOf("ZONE" to "DECK", "ZONE_POSITION" to slot.toString())))
        work.compact(owner, "HAND")
        work.set(player.ref, "NUM_CARDS_IN_DECK", count + 1)
        drawAt(owner, count + 1, if (slot == 1) 2 else 1, context)
    }

    private fun draw(playerId: Int, context: AbilityContext, afterDraw: EffectProgram) {
        val player = player(playerId)
        val count = machine.number(player.ref, "NUM_CARDS_IN_DECK")
        if (count == 0) {
            fatigue(playerId, context)
            return
        }
        drawAt(playerId, count, 1, context, afterDraw)
    }

    private fun fatigue(playerId: Int, context: AbilityContext): Int {
        val player = player(playerId)
        val amount = Math.addExact(machine.number(player.ref, "FATIGUE"), 1)
        work.set(player.ref, "FATIGUE", amount)
        damage(listOf(hero(playerId).ref), amount, DamageKindEnum.ABILITY, context, sourceRef = null)
        return amount
    }

    private fun deckPositions(playerId: Int, count: Int, needed: Int): Map<SimEntityRef, Int> {
        val deck = work.zone(playerId, "DECK")
        if (deck.size > count) throw UnsupportedMechanic("已知牌库实体超过牌库计数")
        val positions = deck.mapNotNull { card -> card.position?.takeIf { it > 0 }?.let { card.ref to it } }.toMap().toMutableMap()
        val occupied = positions.values.toMutableSet()
        if (occupied.any { it > count } || occupied.size != positions.size)
            throw UnsupportedMechanic("已知牌库位置越界或重复")
        for (card in deck) {
            if (needed in occupied) break
            if (card.ref in positions) continue
            val position = if (occupied.size == count - 1) needed else
                machine.informationValue("draw-position:${card.ref}", "确认抽到哪张牌需要该牌库实体的位置").toIntOrNull()
            if (position == null || position !in 1..count || !occupied.add(position))
                throw UnsupportedMechanic("提供的牌库位置越界或重复")
            positions[card.ref] = position
            work.set(card.ref, "ZONE_POSITION", position)
        }
        return positions
    }

    private fun drawAt(playerId: Int, count: Int, position: Int, context: AbilityContext,
                       afterDraw: EffectProgram = EffectProgram.EMPTY) {
        val knownTop = deckPositions(playerId, count, position).entries.firstOrNull { it.value == position }?.let { work.entity(it.key) }
        val cardId = knownTop?.cardId ?: machine.informationValue("draw:$playerId:$count", "抽牌需要牌堆顶部卡牌身份")
        val drawn = if (knownTop != null) {
            val definition = machine.rules[cardId] ?: throw UnsupportedMechanic("抽到的卡牌未注册：$cardId")
            knownTop.copy(cardId = cardId, abilities = if (knownTop.abilities.isNotEmpty()) knownTop.abilities else work.instantiate(knownTop.ref, definition.abilities))
        } else create(cardId, playerId)
        finishDraw(drawn, playerId, count, context, position, afterDraw)
    }

    private fun finishDraw(drawn: SimEntity, playerId: Int, count: Int, context: AbilityContext,
                           position: Int = requireNotNull(drawn.position), afterDraw: EffectProgram = EffectProgram.EMPTY,
                           deckOwner: Int = playerId) {
        val player = player(playerId)
        val hand = work.zone(playerId, "HAND")
        val destination = if (hand.size >= machine.number(player.ref, "MAXHANDSIZE")) "GRAVEYARD" else "HAND"
        work.replace(drawn.copy(tags = drawn.tags + mapOf("ZONE" to destination, "CONTROLLER" to playerId.toString(),
            "ZONE_POSITION" to if (destination == "HAND") (hand.size + 1).toString() else "0",
            "NUM_TURNS_IN_HAND" to "0")))
        work.set(player(deckOwner).ref, "NUM_CARDS_IN_DECK", count - 1)
        if (destination == "HAND") player.number("NUM_CARDS_DRAWN_THIS_TURN")?.let {
            work.set(player.ref, "NUM_CARDS_DRAWN_THIS_TURN", Math.addExact(it, 1))
        }
        for (remaining in work.zone(deckOwner, "DECK")) remaining.position?.takeIf { it > position }?.let {
            work.set(remaining.ref, "ZONE_POSITION", it - 1)
        }
        machine.emit(if (destination == "HAND") EventKindEnum.DRAWN else EventKindEnum.CARD_BURNED, context.source, drawn.ref, 1)
        if (destination == "HAND" && afterDraw.effects.isNotEmpty()) {
            val bound = context.forEffect(work.freeze(),
                selections = context.selections + (Effect.Draw.DRAWN_CARD.key to listOf(drawn.ref)))
            machine.pushProgram(afterDraw, bound, settleFirst = true)
        }
    }

    private fun drawFiltered(effect: Effect.DrawFiltered, context: AbilityContext) {
        val query = machine.query(context)
        val playerId = query.player(effect.side)
        val deckOwner = query.player(effect.deckSide)
        val count = machine.number(player(deckOwner).ref, "NUM_CARDS_IN_DECK")
        val deck = work.zone(deckOwner, "DECK")
        if (count != deck.size) throw UnsupportedMechanic("筛选抽牌缺少完整牌库实体：记录 $count 张，已知 ${deck.size} 张")
        val matches = query.select(EntitySelector.Filtered(EntitySelector.InZone("DECK", effect.deckSide), effect.condition))
        if (matches.isEmpty()) return
        val positions = deck.map { machine.number(it.ref, "ZONE_POSITION") }
        if (positions.sorted() != (1..count).toList())
            throw UnsupportedMechanic("筛选抽牌需要完整且连续的牌库位置")
        val candidates = if (effect.costRank == null || matches.size == 1) matches else {
            val costs = matches.associateWith { query.number(it, "COST") }
            val cost = if (effect.costRank == DrawCostRankEnum.LOWEST) costs.values.min() else costs.values.max()
            matches.filter { costs.getValue(it) == cost }
        }
        val selected = when {
            effect.discover -> chooseDeckCard(candidates, context)
            effect.costRank != null && candidates.size == 1 -> candidates.single()
            else -> machine.selectRandom(candidates, 1, true).single()
        }
        val entity = work.entity(selected)
        val cardId = entity.cardId ?: machine.informationValue("filtered-draw-card:$selected", "筛选抽牌需要选中实体 $selected 的卡牌身份")
        val definition = machine.rules[cardId] ?: throw UnsupportedMechanic("抽到的卡牌未注册：$cardId")
        if (definition.baseTags["CARDTYPE"] != query.text(selected, "CARDTYPE"))
            throw UnsupportedMechanic("抽到的卡牌身份与实体类型不一致：$cardId")
        val revealed = if (entity.cardId == null && definition.abilities.isNotEmpty() &&
            entity.abilities.none { it.origin == AbilityOriginEnum.INTRINSIC }) {
            val silenced = machine.number(selected, "SILENCED")
            if (silenced !in 0..1) throw UnsupportedMechanic("抽到的卡牌沉默状态无效：$silenced")
            work.instantiate(selected, definition.abilities).map {
                it.copy(enabled = silenced == 0, memory = emptyMap())
            }
        } else emptyList()
        val drawn = entity.copy(cardId = cardId, abilities = entity.abilities + revealed)
        finishDraw(drawn, playerId, count, context, afterDraw = effect.afterDraw, deckOwner = deckOwner)
    }

    private fun castDeckSpell(effect: Effect.CastDeckSpell, context: AbilityContext) {
        if (work.recruit != null) throw UnsupportedMechanic("牌库施法需要构筑对局")
        val owner = context.controllerId
        val slots = SecretZone.slots(owner, work.entities.values)
        if (effect.secretOnly && slots.size >= 5) return
        val deck = work.zone(owner, "DECK")
        val count = machine.number(player(owner).ref, "NUM_CARDS_IN_DECK")
        if (count != deck.size || deck.map { machine.number(it.ref, "ZONE_POSITION") }.sorted() != (1..count).toList())
            throw UnsupportedMechanic("从牌库施法需要完整且位置连续的牌库")
        val query = machine.query(context)
        fun identity(card: SimEntity) = card.cardId ?: machine.informationValue("filtered-draw-card:${card.ref}", "牌库施法需要实体 ${card.ref} 的卡牌身份")
        val candidates = deck.filter { card ->
            val type = query.text(card.ref, "CARDTYPE")
            if (type in setOf("UNKNOWN", "INVALID")) throw RequiredInformation(ResolutionQuery.attributeKey(card.ref, "CARDTYPE"), "需要牌库卡牌类型")
            type == "SPELL" && (!effect.secretOnly || run {
                val id = identity(card)
                val tags = machine.rules[id]?.baseTags ?: throw UnsupportedMechanic("牌库法术缺少定义：$id")
                (card.tags["SECRET"] ?: tags["SECRET"]) == "1" && SecretZone.hasRoom(id, slots, ::identity)
            })
        }.map { it.ref }
        if (candidates.isEmpty()) return
        val ref = if (effect.discover) chooseDeckCard(candidates, context)
            else candidates.singleOrNull() ?: machine.selectRandom(candidates, 1, true).single()
        val original = work.entity(ref)
        val id = identity(original)
        val definition = machine.rules[id] ?: throw UnsupportedMechanic("牌库法术缺少定义：$id")
        if (definition.baseTags["CARDTYPE"] != "SPELL") throw UnsupportedMechanic("牌库法术的身份与类型不符：$id")
        val revealed = if (original.cardId == null && definition.abilities.isNotEmpty() &&
            original.abilities.none { it.origin == AbilityOriginEnum.INTRINSIC }) {
            val silenced = machine.number(ref, "SILENCED")
            if (silenced !in 0..1) throw UnsupportedMechanic("牌库法术的沉默状态无效：$silenced")
            work.instantiate(ref, definition.abilities).map { it.copy(enabled = silenced == 0) }
        } else emptyList()
        val spell = original.copy(cardId = id, tags = original.tags + mapOf("ZONE" to "SETASIDE", "ZONE_POSITION" to "0"),
            abilities = original.abilities + revealed)
        work.replace(spell)
        work.set(player(owner).ref, "NUM_CARDS_IN_DECK", count - 1)
        work.compact(owner, "DECK")
        machine.castAutomaticSpell(spell)
    }

    private fun chooseDeckCard(candidates: List<SimEntityRef>, context: AbilityContext): SimEntityRef {
        val byCard = candidates.groupBy { ref ->
            work.entity(ref).cardId ?: machine.informationValue("filtered-draw-card:$ref", "牌库发现需要实体 $ref 的卡牌身份")
        }.toSortedMap()
        val remaining = byCard.keys.toMutableList()
        val offered = if (remaining.size <= 3) remaining.toList() else List(3) {
            val index = machine.randomOutcome(remaining.map { byCard.getValue(it).size.toDouble() }, "牌库发现候选：${remaining.joinToString()}")
            remaining.removeAt(index)
        }
        val chosen = machine.chooseDiscovery("牌库发现", offered, context)
        val matching = byCard.getValue(chosen)
        return if (matching.size == 1) matching.single() else machine.selectRandom(matching, 1, true).single()
    }

    private fun discoverDeckCopy(effect: Effect.DiscoverDeckCopy, context: AbilityContext) {
        val owner = context.controllerId
        val query = machine.query(context)
        val count = machine.number(player(owner).ref, "NUM_CARDS_IN_DECK")
        val deck = work.zone(owner, "DECK")
        if (count != deck.size) throw UnsupportedMechanic("牌库发现缺少完整牌库实体：记录 $count 张，已知 ${deck.size} 张")
        val candidates = query.select(EntitySelector.Filtered(EntitySelector.InZone("DECK", SideEnum.FRIENDLY), effect.condition))
        if (candidates.isEmpty()) return
        val selected = chooseDeckCard(candidates, context)
        val source = work.entity(selected)
        val cardId = source.cardId ?: machine.informationValue("filtered-draw-card:$selected", "牌库发现需要实体 $selected 的卡牌身份")
        val definition = machine.rules[cardId] ?: throw UnsupportedMechanic("发现的卡牌未注册：$cardId")
        if (definition.baseTags["CARDTYPE"] != query.text(selected, "CARDTYPE"))
            throw UnsupportedMechanic("发现的卡牌身份与实体类型不一致：$cardId")
        val hand = work.zone(owner, "HAND")
        if (hand.size >= machine.number(player(owner).ref, "MAXHANDSIZE")) return
        if (hand.map { machine.number(it.ref, "ZONE_POSITION") }.sorted() != (1..hand.size).toList())
            throw UnsupportedMechanic("生成手牌需要完整且连续的手牌位置")
        val revealed = if (source.cardId == null && definition.abilities.isNotEmpty() &&
            source.abilities.none { it.origin == AbilityOriginEnum.INTRINSIC }) {
            val silenced = machine.number(selected, "SILENCED")
            if (silenced !in 0..1) throw UnsupportedMechanic("发现的卡牌沉默状态无效：$silenced")
            work.instantiate(selected, definition.abilities).map { it.copy(enabled = silenced == 0, memory = emptyMap()) }
        } else emptyList()
        val copy = copyCurrentCard(source.copy(cardId = cardId, abilities = source.abilities + revealed), owner)
        work.replace(copy.copy(tags = copy.tags + mapOf("CONTROLLER" to owner.toString(), "ZONE" to "HAND",
            "ZONE_POSITION" to (hand.size + 1).toString(), "NUM_TURNS_IN_HAND" to "0")))
    }

    private fun weaponDurabilityTag(weapon: SimEntity) =
        if ("HEALTH" !in weapon.tags && "DURABILITY" in weapon.tags) "DURABILITY" else "HEALTH"

    private fun tavernSpellBonus(ref: SimEntityRef, definition: EnchantmentDefinition, context: AbilityContext): EnchantmentDefinition {
        if (work.entity(ref).tags["CARDTYPE"] != "MINION") return definition
        return minionStatSpellBonus(definition, context)
    }

    private fun minionStatSpellBonus(definition: EnchantmentDefinition, context: AbilityContext): EnchantmentDefinition {
        if (!work.isTavernPlayer(context.controllerId) || definition.modifiers.none { (tag, amount) -> tag in setOf("ATK", "HEALTH") && amount > 0 }) return definition
        val source = work.entity(context.source)
        if (TavernBloodGems.tavernSpellDbfId(source, machine.rules) == null) return definition
        val player = player(context.controllerId)
        val attack = Math.addExact((player.tags["TAVERN_SPELL_ATTACK_INCREASE"] ?: player.tags["3989"] ?: "0").toInt(),
            Math.addExact(source.number("TAVERN_SPELL_EXTRA_ATTACK") ?: 0, AuraResolver.tavernBonus(work, player.ref, "TAVERN_AURA_SPELL_ATTACK")))
        val health = Math.addExact((player.tags["TAVERN_SPELL_HEALTH_INCREASE"] ?: player.tags["3990"] ?: "0").toInt(),
            Math.addExact(source.number("TAVERN_SPELL_EXTRA_HEALTH") ?: 0, AuraResolver.tavernBonus(work, player.ref, "TAVERN_AURA_SPELL_HEALTH")))
        if (attack == 0 && health == 0) return definition
        val modifiers = definition.modifiers.toMutableMap()
        if (attack != 0) modifiers["ATK"] = Math.addExact(modifiers["ATK"] ?: 0, attack)
        if (health != 0) modifiers["HEALTH"] = Math.addExact(modifiers["HEALTH"] ?: 0, health)
        return EnchantmentDefinition(definition.id, modifiers, definition.abilities, definition.duration, definition.removableBySilence)
    }

    fun enchant(ref: SimEntityRef, definition: EnchantmentDefinition, source: SimEntityRef?,
                inheritedAbilities: List<AbilityInstance>? = null, cardCostUses: Int? = null) {
        val entity = work.entity(ref)
        val recruit = work.recruit
        if (definition.duration == EffectDurationEnum.UNTIL_NEXT_RECRUIT && !machine.options.skipUnsupported &&
            recruit != null && entity.controllerId == recruit.shopkeeperId) {
            val card = entity.cardId ?: throw RequiredInformation("card:$ref", "酒馆目标的增益持续时间需要卡牌身份")
            if (machine.rules.find(card) == null) throw UnsupportedMechanic("酒馆目标缺少增益结算规则：$card")
            unsupportedCardIssue(card, ref, machine.rules)?.let { throw UnsupportedCardRule(it) }
        }
        val id = work.nextAbilityId++
        val abilities = if (inheritedAbilities == null) {
            work.instantiate(ref, definition.abilities, AbilityOriginEnum.GRANTED, source).map { it.copy(enchantmentId = id) }
        } else inheritedAbilities.map { ability ->
            val order = work.nextAbilityId++
            ability.copy(id = order, owner = ref, source = source, acquiredOrder = order, enchantmentId = id)
        }
        val tags = entity.tags.toMutableMap()
        val applied = definition.modifiers.mapValues { (tag, amount) ->
            val current = if (tag == BattlecryAuras.additionalTag && entity.tags["CARDTYPE"] == "PLAYER")
                entity.number(tag) ?: entity.number("1126") ?: 0 else machine.rawNumber(ref, tag)
            val updated = when (tag) {
                "ATK", "HEALTH" -> (current.toLong() + amount).coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()
                "COST" -> {
                    val aura = work.auraContributions.filter { it.target == ref }.sumOf { it.modifiers["COST"] ?: 0 }
                    val costWithoutAuras = Math.subtractExact(current, aura)
                    Math.addExact(Math.addExact(costWithoutAuras, amount).coerceAtLeast(0), aura)
                }
                else -> Math.addExact(current, amount)
            }
            tags[tag] = updated.toString()
            updated - current
        }
        val crossesCombat = definition.duration == EffectDurationEnum.THROUGH_TAVERN_COMBAT
        val enchantment = if (applied == definition.modifiers && !crossesCombat) definition else EnchantmentDefinition(
            definition.id, applied, definition.abilities, if (crossesCombat) EffectDurationEnum.PERMANENT else definition.duration,
            definition.removableBySilence
        )
        val instance = EnchantmentInstance(id, source, enchantment, id, emptyMap(), cardCostUses)
        work.replace(entity.copy(tags = tags, abilities = entity.abilities + abilities,
            enchantments = entity.enchantments + instance,
            turnState = if ("FROZEN" in definition.modifiers) entity.turnState.copy(thawAtTurnEnd = null) else entity.turnState))
        if ("DIVINE_SHIELD" in definition.modifiers) emitShieldLoss(entity)
        if (crossesCombat) work.recordCombatEnchantment(ref, instance)
    }

    private fun doubleAttack(ref: SimEntityRef, source: SimEntityRef) {
        val entity = work.entity(ref)
        if (entity.zone != "PLAY" || entity.tags["CARDTYPE"] != "MINION" ||
            machine.number(ref, "DORMANT") != 0 || machine.number(ref, "UNTOUCHABLE") != 0) return
        val aura = work.auraContributions.filter { it.target == ref }.sumOf { it.modifiers["ATK"]?.toLong() ?: 0L }
        val attack = machine.rawNumber(ref, "ATK").toLong() - aura
        val lastAssignment = entity.enchantments.indexOfLast { "ATK" in it.assignedStats }
        val temporary = entity.enchantments.drop(lastAssignment + 1).filter {
            it.definition.duration != EffectDurationEnum.PERMANENT && "ATK" in it.definition.modifiers
        }.groupBy { it.definition.duration to it.source }.mapValues { (_, buffs) ->
            buffs.sumOf { it.definition.modifiers.getValue("ATK").toLong() }
        }
        fun doubled(value: Long) =
            (2L * value + aura).coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong())
        var underlying = attack - temporary.values.sum()
        val permanent = doubled(underlying) - underlying - aura
        for ((expiry, amount) in temporary) {
            val before = doubled(underlying)
            underlying += amount
            val gain = doubled(underlying) - before - amount
            enchant(ref, EnchantmentDefinition("double-attack", mapOf("ATK" to Math.toIntExact(gain)), duration = expiry.first), expiry.second)
        }
        enchant(ref, EnchantmentDefinition("double-attack", mapOf("ATK" to Math.toIntExact(permanent))), source)
    }

    private fun setStats(
        targets: List<SimEntityRef>,
        source: SimEntityRef,
        assignmentDefinition: EnchantmentDefinition? = null,
        valuesFor: (SimEntityRef) -> Map<String, Int>
    ) {
        val assignments = targets.mapNotNull { ref ->
            val entity = work.entity(ref)
            if (entity.zone != "PLAY" || entity.tags["CARDTYPE"] != "MINION" ||
                machine.number(ref, "DORMANT") != 0 || machine.number(ref, "UNTOUCHABLE") != 0
            ) null
            else ref to valuesFor(ref)
        }
        for ((ref, values) in assignments) {
            val definition = assignmentDefinition ?: EnchantmentDefinition("set-" + values.keys.joinToString("-"))
            assignStats(ref, definition, source, values)
        }
    }

    fun assignStats(ref: SimEntityRef, definition: EnchantmentDefinition, source: SimEntityRef?, values: Map<String, Int>) {
        val entity = work.entity(ref)
        val id = work.nextAbilityId++
        val assignment = EnchantmentInstance(id, source, definition, id, values)
        val auras = work.auraContributions.filter { it.target == ref }
        val tags = entity.tags.toMutableMap()
        for ((tag, value) in values) {
            val bonus = auras.sumOf { it.modifiers[tag] ?: 0 }
            tags[tag] = Math.addExact(value, bonus).toString()
        }
        if ("HEALTH" in values) tags["DAMAGE"] = "0"
        work.replace(entity.copy(tags = tags, enchantments = entity.enchantments + assignment))
    }

    fun consumeCardCostUses(owner: SimEntity, card: SimEntityRef) {
        if (owner.enchantments.none { it.remainingCardCostUses != null }) return
        val contributing = work.auraContributions.filter { it.target == card && it.source == owner.ref }.map { it.abilityId }.toSet()
        val applied = owner.abilities.filter { it.id in contributing }.mapNotNull { it.enchantmentId }.toSet()
        for (enchantment in owner.enchantments) {
            val uses = enchantment.remainingCardCostUses ?: continue
            if (enchantment.id !in applied) continue
            if (uses == 1) removeEnchantment(owner.ref, enchantment) else {
                val current = work.entity(owner.ref)
                val remaining = EnchantmentInstance(enchantment.id, enchantment.source, enchantment.definition,
                    enchantment.acquiredOrder, enchantment.assignedStats, uses - 1)
                work.replace(current.copy(enchantments = current.enchantments.map { if (it.id == enchantment.id) remaining else it }))
            }
        }
    }

    internal fun removeEnchantment(ref: SimEntityRef, enchantment: EnchantmentInstance) {
        val entity = work.entity(ref)
        val tags = entity.tags.toMutableMap()
        val later = entity.enchantments.dropWhile { it.id != enchantment.id }.drop(1)
        for ((tag, amount) in enchantment.definition.modifiers) {
            if (later.any { tag in it.assignedStats }) continue
            val current = machine.rawNumber(ref, tag)
            val removed = if (tag in setOf("STEALTH", "DIVINE_SHIELD", "VENOMOUS", "REBORN") && amount > 0) {
                val newer = later.sumOf { it.definition.modifiers[tag] ?: 0 }
                (current - newer).coerceIn(0, amount)
            } else amount
            tags[tag] = Math.subtractExact(current, removed).toString()
        }
        work.replace(entity.copy(tags = tags,
            abilities = entity.abilities.filter { it.enchantmentId != enchantment.id },
            enchantments = entity.enchantments.filter { it.id != enchantment.id },
            turnState = if ("FROZEN" in enchantment.definition.modifiers) entity.turnState.copy(thawAtTurnEnd = null) else entity.turnState))
        if ("DIVINE_SHIELD" in enchantment.definition.modifiers) emitShieldLoss(entity)
    }

    private fun returnToHand(ref: SimEntityRef, handEnchantment: EnchantmentDefinition?, source: SimEntityRef) {
        val entity = work.entity(ref)
        if (entity.zone != "PLAY" || entity.tags["CARDTYPE"] != "MINION") return
        if (machine.number(ref, "DORMANT") != 0 || machine.number(ref, "UNTOUCHABLE") != 0) return
        val controller = machine.controller(ref)
        val hand = work.zone(controller, "HAND")
        val limit = machine.number(player(controller).ref, "MAXHANDSIZE")
        if (hand.size >= limit) {
            machine.destroyed += ref
            return
        }
        val definition = machine.rules.find(entity.cardId)
            ?: throw UnsupportedMechanic("移回手牌目标缺少基础定义：${entity.cardId}")
        if (definition.unsupportedFeatures.isNotEmpty())
            throw UnsupportedMechanic(definition.unsupportedFeatures.joinToString("；"))
        if (definition.baseTags["CARDTYPE"] != "MINION")
            throw UnsupportedMechanic("移回手牌目标基础定义不是随从：${entity.cardId}")
        val tags = resetDefaults + definition.baseTags + entity.tags.filterKeys { it == "OWNER" } + mapOf(
            "CONTROLLER" to controller.toString(), "ZONE" to "HAND", "ZONE_POSITION" to (hand.size + 1).toString(),
            "NUM_TURNS_IN_HAND" to "0", "NUM_TURNS_IN_PLAY" to "0", "FROZEN" to "0")
        machine.destroyed.remove(ref)
        work.auraContributions = work.auraContributions.filter { it.target != ref }
        work.replace(SimEntity(ref, entity.cardId, tags, work.instantiate(ref, definition.abilities),
            races = definition.baseRaces))
        work.compact(controller, "PLAY")
        if (handEnchantment != null) enchant(ref, handEnchantment, source)
    }

    private fun silence(ref: SimEntityRef) {
        val entity = work.entity(ref)
        if (entity.zone != "PLAY") return
        val definition = machine.rules.find(entity.cardId) ?: throw UnsupportedMechanic("沉默目标缺少基础定义：${entity.cardId}")
        val kept = entity.enchantments.filter { !it.definition.removableBySilence }
        val removedIds = entity.enchantments.filter { it.definition.removableBySilence }.map { it.id }.toSet()
        val tags = entity.tags.toMutableMap()
        for (tag in listOf("ATK", "HEALTH")) {
            val base = definition.baseTags[tag]?.toInt()
                ?: throw UnsupportedMechanic("沉默目标基础属性缺失：${entity.cardId}/$tag")
            val permanent = kept.sumOf { it.definition.modifiers[tag] ?: 0 }
            val aura = work.auraContributions.filter { it.target == ref }.sumOf { it.modifiers[tag] ?: 0 }
            tags[tag] = (base + permanent + aura).toString()
            if (tag == "HEALTH") damageAfterSilencingSwap(entity, base)?.let { tags["DAMAGE"] = it.toString() }
        }
        for (tag in silenceKeywords) tags[tag] = "0"
        for (tag in AuraResolver.sourceTrackedKeywords) {
            tags[tag] = (kept.sumOf { it.definition.modifiers[tag] ?: 0 } +
                work.auraContributions.filter { it.target == ref }.sumOf { it.modifiers[tag] ?: 0 }).toString()
        }
        tags["SPELLPOWER"] = (kept.sumOf { it.definition.modifiers["SPELLPOWER"] ?: 0 } +
            work.auraContributions.filter { it.target == ref }.sumOf { it.modifiers["SPELLPOWER"] ?: 0 }).toString()
        tags["DEATHRATTLE"] = kept.sumOf { it.definition.modifiers["DEATHRATTLE"] ?: 0 }.toString()
        tags["SILENCED"] = "1"
        work.replace(entity.copy(tags = tags, enchantments = kept,
            abilities = entity.abilities.filter { it.enchantmentId !in removedIds }.map {
                if (it.origin == AbilityOriginEnum.INTRINSIC) it.copy(enabled = false) else it
            }))
        emitShieldLoss(entity)
    }

    private fun damageAfterSilencingSwap(entity: SimEntity, baseHealth: Int): Int? {
        val assignment = entity.enchantments.lastOrNull { "HEALTH" in it.assignedStats } ?: return null
        if (assignment.definition.id != swappedStats.id) return null
        val restored = entity.enchantments.takeWhile { it.id != assignment.id }
            .filterNot { it.definition.removableBySilence }
            .sumOf { it.definition.modifiers["HEALTH"]?.toLong() ?: 0L }
        val lostHealth = assignment.assignedStats.getValue("HEALTH").toLong() - baseHealth - restored
        if (lostHealth <= 0) return null
        return (machine.number(entity.ref, "DAMAGE") - lostHealth).coerceAtLeast(0L).toInt()
    }

    internal fun transform(ref: SimEntityRef, cardId: String, context: AbilityContext, offerTags: Map<String, String> = emptyMap()) {
        val entity = work.entity(ref)
        val definition = machine.rules[cardId] ?: throw UnsupportedMechanic("变形目标定义不存在：$cardId")
        val tags = resetDefaults + definition.baseTags + entity.tags.filterKeys {
            it in setOf("ZONE", "ZONE_POSITION", "CONTROLLER", "OWNER", "EXHAUSTED", "NUM_ATTACKS_THIS_TURN", "JUST_PLAYED")
        }
        val adjusted = (tags + offerTags).toMutableMap()
        work.auraContributions.filter { it.target == ref }.flatMap { it.modifiers.entries }.forEach { (tag, amount) ->
            val value = adjusted[tag]?.toInt() ?: throw UnsupportedMechanic("变形后缺少光环涉及属性：$tag")
            adjusted[tag] = Math.addExact(value, amount).toString()
        }
        val unknownKeywords = offerTags.keys.intersect(AuraResolver.sourceTrackedKeywords).filterTo(mutableSetOf()) {
            offerTags[it] != definition.baseTags.getOrDefault(it, "0") && offerTags[it] != "0"
        }
        work.replace(SimEntity(ref, cardId, adjusted, work.instantiate(ref, definition.abilities),
            enteredOrder = entity.enteredOrder, turnState = EntityTurnState(attackEntryRestricted = entity.turnState.attackEntryRestricted),
            races = definition.baseRaces, unknownKeywordOrigins = unknownKeywords))
        startDormancy(ref)
        machine.emit(EventKindEnum.TRANSFORMED, context.source, ref)
    }

    private fun makeRandomTavernMinionGolden(context: AbilityContext) {
        val recruit = work.recruit?.takeIf { it.playerId == context.controllerId }
            ?: throw UnsupportedMechanic("酒馆随从金色化需要己方招募阶段")
        val candidates = TavernShop.goods(work.freeze(), recruit).filter {
            it.tags["CARDTYPE"] == "MINION" && (it.number("DORMANT") ?: 0) == 0 &&
                (it.number("PREMIUM") ?: 0) == 0 && (it.number("BACON_TRIPLED_BASE_MINION_ID") ?: 0) == 0 &&
                machine.rules.find(it.cardId)?.baseTags?.containsKey("BACON_TRIPLED_BASE_MINION_ID") != true
        }
        if (candidates.isEmpty()) return
        val chosen = candidates.singleOrNull() ?: candidates[machine.randomOutcome(List(candidates.size) { 1.0 }, "随机金色酒馆随从")]
        makeGolden(chosen, context, tripleReward = true)
    }

    internal fun makeGolden(chosen: SimEntity, context: AbilityContext, tripleReward: Boolean) {
        val normal = machine.rules.find(chosen.cardId) ?: throw UnsupportedMechanic("缺少酒馆随从印刷规则：${chosen.cardId}")
        val golden = machine.rules.find(normal.tavernGoldenCardId)
            ?: throw UnsupportedMechanic("缺少酒馆随从的金色形态：${chosen.cardId}")
        if (golden.unsupportedFeatures.isNotEmpty()) throw UnsupportedMechanic(golden.unsupportedFeatures.joinToString("；"))
        replacePrintedForm(chosen, normal, golden)
        work.set(chosen.ref, "PREMIUM", 1)
        work.recruit?.let { recruit ->
            work.recruit = recruit.copy(tripleRewards = recruit.tripleRewards + (chosen.ref to
                if (tripleReward) FlagStateEnum.TRUE else FlagStateEnum.FALSE))
        }
        machine.emit(EventKindEnum.TRANSFORMED, context.source, chosen.ref)
    }

    private fun corrupt(ref: SimEntityRef, cardId: String) {
        val entity = work.entity(ref)
        if (entity.zone != "HAND") return
        val original = machine.rules.find(entity.cardId) ?: throw UnsupportedMechanic("腐蚀来源缺少卡牌定义")
        val form = machine.rules[cardId] ?: throw UnsupportedMechanic("缺少已腐蚀形态：$cardId")
        if (form.unsupportedFeatures.isNotEmpty()) throw UnsupportedMechanic(form.unsupportedFeatures.joinToString("；"))
        if (form.baseTags["CORRUPTED_CARD"] != "1" || form.baseTags["CARDTYPE"] != original.baseTags["CARDTYPE"])
            throw UnsupportedMechanic("腐蚀需要同类型的已腐蚀形态：$cardId")
        replacePrintedForm(entity, original, form)
        machine.emit(EventKindEnum.TRANSFORMED, ref, ref)
    }

    private fun replacePrintedForm(entity: SimEntity, original: CardRuleDefinition, form: CardRuleDefinition) {
        val tags = entity.tags.toMutableMap()
        for (key in original.baseTags.keys + form.baseTags.keys) {
            val before = original.baseTags[key]
            val after = form.baseTags[key]
            if (before == after) continue
            val numericDelta = key in setOf("ATK", "HEALTH", "COST") || key in AuraResolver.sourceTrackedKeywords ||
                    key in setOf("STEALTH", "DIVINE_SHIELD", "VENOMOUS", "REBORN", "LIFESTEAL")
            if (numericDelta) {
                if (entity.enchantments.none { key in it.assignedStats }) {
                    val delta = Math.subtractExact(after?.toInt() ?: 0, before?.toInt() ?: 0)
                    tags[key] = Math.addExact((tags[key] ?: before)?.toInt() ?: 0, delta).toString()
                }
            } else if (after == null) tags.remove(key) else tags[key] = after
        }
        val granted = entity.abilities.filter { it.origin == AbilityOriginEnum.GRANTED }
        work.replace(entity.copy(cardId = form.cardId, tags = tags, abilities = work.instantiate(entity.ref, form.abilities) + granted,
            races = form.baseRaces))
    }

    private fun copy(ref: SimEntityRef, playerId: Int, kind: CopyKindEnum, position: IntValue?, context: AbilityContext) {
        val source = work.entity(ref)
        if (source.tags["CARDTYPE"] != "MINION") throw UnsupportedMechanic("复制目前仅支持随从")
        if (!hasSummonSpace(playerId, board(playerId).size, source.cardId, source.races.takeUnless { kind == CopyKindEnum.BASE_CARD })) return
        val index = position?.let { machine.query(context).value(it) }
        if (index != null && index !in 0..board(playerId).size) throw UnsupportedMechanic("复制目标战场位置不合法：$index")
        if (kind == CopyKindEnum.BASE_CARD) { summon(source.cardId ?: throw RequiredInformation("card:$ref", "复制需要卡牌身份"), playerId, index?.let(IntValue::Constant), context); return }
        val copied = copyCurrentCard(source, playerId)
        work.replace(copied)
        place(copied, playerId, index, true)
    }

    internal fun copyCurrentCard(source: SimEntity, playerId: Int, removeExternalAuras: Boolean = true): SimEntity {
        val ref = source.ref
        val newRef = work.newReference()
        val idMap = source.enchantments.associate { it.id to work.nextAbilityId++ }
        val abilities = source.abilities.map { ability ->
            val id = work.nextAbilityId++
            ability.copy(id = id, owner = newRef, acquiredOrder = id,
                source = if (ability.source == ref) newRef else ability.source,
                enchantmentId = ability.enchantmentId?.let(idMap::getValue))
        }
        val enchantments = source.enchantments.map {
            EnchantmentInstance(
                idMap.getValue(it.id),
                if (it.source == ref) newRef else it.source,
                it.definition,
                idMap.getValue(it.id),
                it.assignedStats
            )
        }
        val tags = source.tags.toMutableMap()
        // 当前属性包含外部光环，复制时先去掉其旧来源贡献，入场后由新战场重新计算。
        for (aura in work.auraContributions.filter { removeExternalAuras && it.target == ref }) for ((tag, amount) in aura.modifiers)
            tags[tag] = (requireNotNull(tags[tag]).toInt() - amount).toString()
        tags["ZONE"] = "SETASIDE"
        tags["ZONE_POSITION"] = "0"
        tags["OWNER"] = playerId.toString()
        tags["NUM_ATTACKS_THIS_TURN"] = "0"
        return source.copy(ref = newRef, tags = tags, abilities = abilities, enchantments = enchantments, enteredOrder = null)
    }

    private fun changeController(ref: SimEntityRef, playerId: Int, context: AbilityContext) {
        val entity = work.entity(ref)
        if (entity.zone != "PLAY" || entity.tags["CARDTYPE"] != "MINION") throw UnsupportedMechanic("控制权变化目前仅支持场上随从")
        if (entity.controllerId == playerId) return
        if (board(playerId).size >= 7) {
            machine.destroyImmediately(ref)
            return
        }
        val previous = machine.controller(ref)
        work.replace(entity.copy(tags = entity.tags + mapOf("CONTROLLER" to playerId.toString(),
            "ZONE_POSITION" to (board(playerId).size + 1).toString(), "EXHAUSTED" to "1"),
            turnState = EntityTurnState(attackEntryRestricted = true)))
        work.compact(previous, "PLAY")
        machine.emit(EventKindEnum.CONTROLLER_CHANGED, context.source, ref)
    }

    fun expireTurn(duration: EffectDurationEnum = EffectDurationEnum.END_OF_TURN) {
        val expiring = work.entities.values.flatMap { entity ->
            entity.enchantments.filter { it.definition.duration == duration }.map { entity.ref to it }
        }
        expiring.forEach { (ref, enchantment) -> removeEnchantment(ref, enchantment) }
    }

    fun expireSources(): Boolean {
        val expired = work.entities.values.flatMap { entity ->
            entity.enchantments.filter {
                it.definition.duration == EffectDurationEnum.WHILE_SOURCE_IN_PLAY && work.entities[it.source]?.zone != "PLAY"
            }.map { entity.ref to it }
        }
        expired.forEach { (ref, enchantment) -> removeEnchantment(ref, enchantment) }
        return expired.isNotEmpty()
    }

    private fun player(id: Int): SimEntity = work.freeze().player(id)
        ?: throw RequiredInformation("player:$id", "缺少玩家实体：$id")
    private fun hero(id: Int): SimEntity = work.zone(id, "PLAY").singleOrNull { it.tags["CARDTYPE"] == "HERO" }
        ?: throw RequiredInformation("hero:$id", "缺少玩家英雄：$id")
    fun hasSummonSpace(playerId: Int, boardSize: Int, cardId: String? = null, races: Set<CardRaceEnum>? = null): Boolean {
        if (boardSize < 7) return true
        if (work.isTavernPlayer(playerId)) machine.emit(EventKindEnum.EXCESS_SUMMON, player(playerId).ref, null,
            excessSummonRaces = races ?: machine.rules.find(cardId)?.baseRaces)
        machine.record("召唤没有空位，未产生实体")
        return false
    }

    private fun board(id: Int) = work.zone(id, "PLAY").filter { it.tags["CARDTYPE"] in setOf("MINION", "LOCATION") }
        .sortedBy { it.position ?: throw RequiredInformation(ResolutionQuery.attributeKey(it.ref, "ZONE_POSITION"), "战场位置缺失") }

    companion object {
        private val sizeForms = listOf("MINIATURIZE" to "MINI_CARD_ID", "GIGANTIFY" to "GIGANTIC_CARD_ID")
        private val swappedStats = EnchantmentDefinition("swap-attack-health")
        private val resetDefaults = mapOf("DAMAGE" to "0", "ARMOR" to "0", "NUM_ATTACKS_THIS_TURN" to "0", "CANT_ATTACK" to "0", "CANT_ATTACK_HEROES" to "0",
            "SILENCED" to "0", "EXHAUSTED" to "0", "LOCATION_ACTION_COOLDOWN" to "0", "JUST_PLAYED" to "0")
        val generatedDefaults = resetDefaults + mapOf("DORMANT" to "0", "UNTOUCHABLE" to "0")
        private val silenceKeywords = listOf("TAUNT", "DIVINE_SHIELD", "STEALTH", "WINDFURY", "MEGA_WINDFURY", "CLEAVE",
            "CHARGE", "RUSH", "POISONOUS", "VENOMOUS", "LIFESTEAL", "REBORN", "DEATHRATTLE", "TRIGGER_VISUAL", "AURA", "SPELLPOWER",
            "ECHO", "ELUSIVE", "IMMUNE", "CANT_BE_TARGETED_BY_SPELLS", "CANT_BE_TARGETED_BY_HERO_POWERS",
            "CANT_ATTACK_HEROES", "EXTRA_MINION_BATTLECRIES_BASE", "SPELLBURST", "FRENZY", "KEYWORD_RESILIENT"
        )
    }
}
