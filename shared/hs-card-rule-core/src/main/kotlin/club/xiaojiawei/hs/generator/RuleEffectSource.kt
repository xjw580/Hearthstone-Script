package club.xiaojiawei.hs.generator

import club.xiaojiawei.hs.sdk.cards.AbilityContext
import club.xiaojiawei.hs.sdk.cards.DamageKindEnum
import club.xiaojiawei.hs.sdk.cards.Effect
import club.xiaojiawei.hs.sdk.cards.EffectComputation
import club.xiaojiawei.hs.sdk.cards.EffectProgram
import club.xiaojiawei.hs.sdk.cards.EnchantmentDefinition
import club.xiaojiawei.hs.sdk.cards.EntitySelector
import club.xiaojiawei.hs.sdk.cards.FatigueReward
import club.xiaojiawei.hs.sdk.cards.IntValue
import club.xiaojiawei.hs.sdk.cards.SideEnum
import club.xiaojiawei.hs.sdk.cards.TavernMinionDiscoveryEnum
import club.xiaojiawei.hs.sdk.cards.WeightedProgram
import club.xiaojiawei.hs.sdk.cards.TavernWarbandEffect

/**
 * 将卡牌规则的效果程序导出为 Kotlin 源码。
 * @author 肖嘉威
 * @date 2026/11/18 11:56
 */
internal fun EffectProgram.sourceLines(): List<String> = effects.flatMap { it.sourceLines() }

private fun IntValue.argument(): String = if (this is IntValue.Constant) value.toString() else source()

internal fun EnchantmentDefinition.source(): String {
    check(abilities.isEmpty() && removableBySilence)
    val stats = modifiers.entries.joinToString { (tag, value) -> "${kotlinString(tag)} to $value" }
    return "EnchantmentDefinition(${kotlinString(id)}, mapOf($stats), duration = EffectDurationEnum.$duration)"
}

private fun List<String>.indented(): List<String> = map { "    $it" }

private fun block(header: String, body: List<String>, end: String = "}"): List<String> = buildList {
    add("$header {")
    addAll(body.indented())
    add(end)
}

private fun Effect.sourceLines(): List<String> = when (this) {
    Effect.ImproveTavernCounter -> listOf("emit(Effect.ImproveTavernCounter)")
    Effect.DiscoverTavernHeroPower -> listOf("emit(Effect.DiscoverTavernHeroPower)")
    is Effect.AdvanceTavernPurchaseTiers -> listOf("emit(Effect.AdvanceTavernPurchaseTiers($requiredTiers))")
    Effect.CopyTavernKiller -> listOf("emit(Effect.CopyTavernKiller)")
    Effect.StealTavernStock -> listOf("emit(Effect.StealTavernStock)")
    is Effect.DiscountTavernSpellsThisTurn -> listOf("emit(Effect.DiscountTavernSpellsThisTurn(${amount.source()}))")
    is Effect.SetSecondTavernPower -> listOf("emit(Effect.SetSecondTavernPower(${kotlinString(cardId)}))")
    Effect.RollTavernGoldDie -> listOf("emit(Effect.RollTavernGoldDie)")
    Effect.RestoreTavernGoldDie -> listOf("emit(Effect.RestoreTavernGoldDie)")
    Effect.InvestNextChronum -> listOf("emit(Effect.InvestNextChronum)")
    is Effect.OpenTavernPowerShop -> listOf("emit(Effect.OpenTavernPowerShop($turn, $trinkets))")
    Effect.ImproveDeathrattleHealth -> listOf("emit(Effect.ImproveDeathrattleHealth)")
    is TavernWarbandEffect -> listOf("emit(TavernWarbandEffect." + when (this) {
        is TavernWarbandEffect.BuffEachType -> "BuffEachType(EffectDurationEnum.${duration.name}, $growsWithTurnSpells)"
        TavernWarbandEffect.GainStatsAndKeywordPerType -> "GainStatsAndKeywordPerType"
        TavernWarbandEffect.StripAttackTargetKeywords -> "StripAttackTargetKeywords"
        TavernWarbandEffect.ImproveSummonAttack -> "ImproveSummonAttack"
        is TavernWarbandEffect.MultiplyLowestAttackStats -> "MultiplyLowestAttackStats($factor)"
        is TavernWarbandEffect.GainPlainCopies -> "GainPlainCopies($count)"
        is TavernWarbandEffect.SacrificeForDeathrattle -> "SacrificeForDeathrattle($count)"
        is TavernWarbandEffect.SummonSacrificed -> error("亡语的随从快照由发动效果在对局中产生")
        TavernWarbandEffect.RepeatSpellOnLeft -> "RepeatSpellOnLeft"
    } + ")")
    is TavernMinionDiscoveryEnum -> listOf("emit(TavernMinionDiscoveryEnum.$name)")
    Effect.UpdatePurchaseDiscoverTier -> listOf("emit(Effect.UpdatePurchaseDiscoverTier)")
    Effect.BuffPiratesAfterDiscovery -> listOf("emit(Effect.BuffPiratesAfterDiscovery)")
    Effect.GainMajorityTavernMinion -> listOf("emit(Effect.GainMajorityTavernMinion)")
    is Effect.AdvanceLockbox -> listOf("emit(Effect.AdvanceLockbox(${turns.source()}))")
    is Effect.DiscoverGoldenTavernMinion -> listOf("emit(Effect.DiscoverGoldenTavernMinion(${tier.source()}))")
    is Effect.DiscountTavernGoods -> listOf("emit(Effect.DiscountTavernGoods(${amount.source()}, $count))")
    is Effect.GrantTavernBattlecryDiscount -> listOf("emit(Effect.GrantTavernBattlecryDiscount(${amount.source()}, $uses))")
    is Effect.Damage -> {
        val method = if (simultaneous) "damageSimultaneously" else "damage"
        listOf("$method(${targets.source()}, ${amount.argument()}, DamageKindEnum.$kind)")
    }
    is Effect.DamageBatch -> {
        val arguments = hits.joinToString { "Effect.Damage(${it.targets.source()}, ${it.amount.argument()}, DamageKindEnum.${it.kind})" }
        listOf("damageBatch($arguments)")
    }
    is Effect.DamageRange -> listOf("emit(Effect.DamageRange(${targets.source()}, $minimum, $maximum, DamageKindEnum.$kind))")

    is Effect.SetAttack -> listOf("setAttack(${targets.source()}, $value)")
    is Effect.SetHealth -> listOf("setHealth(${targets.source()}, $value)")
    is Effect.SetStats -> listOf("setStats(${targets.source()}, $attack, $health)")
    is Effect.SwapAttackHealth -> listOf("swapAttackHealth(${targets.source()})")
    is Effect.DoubleAttack -> listOf("emit(Effect.DoubleAttack(${targets.source()}))")
    is Effect.DamageUntilDeath -> if (amount is IntValue.Constant) {
        listOf("damageUntilDeath(${targets.source()}, ${amount.argument()}, DamageKindEnum.$kind)")
    } else {
        listOf("emit(Effect.DamageUntilDeath(${targets.source()}, ${amount.source()}, DamageKindEnum.$kind))")
    }

    is Effect.Heal -> listOf("heal(${targets.source()}, ${amount.argument()})")
    is Effect.HealFully -> listOf("healFully(${targets.source()})")
    Effect.RewindHeroDamage -> listOf("emit(Effect.RewindHeroDamage)")
    is Effect.GainArmor -> listOf("gainArmor(${targets.source()}, ${amount.argument()})")
    is Effect.SetArmor -> listOf("emit(Effect.SetArmor($amount, SideEnum.$side))")
    is Effect.ArmorForKills -> listOf("emit(Effect.ArmorForKills(${targets.source()}, ${damage?.source()}, $armorPerMinion))")
    is Effect.SpendArmorForDamage -> listOf("emit(Effect.SpendArmorForDamage(${targets.source()}, $armorCost, $damagePerArmor))")
    is Effect.ConvertHealthToArmor -> listOf("emit(Effect.ConvertHealthToArmor($healthToKeep, $maximumAmount))")
    is Effect.GainTemporaryMana -> listOf("temporaryMana(${amount.argument()}, SideEnum.$side)")
    is Effect.RefreshTavern -> listOf("emit(Effect.RefreshTavern($extraSpells, $discount${bountyCost?.let { ", bountyCost = $it" }.orEmpty()}))")
    is Effect.GainFreeRefreshes -> listOf("emit(Effect.GainFreeRefreshes(${count.source()}))")
    is Effect.GainGold -> if (afterRecruits == 0) listOf("gainGold(${amount.argument()})")
        else listOf("emit(Effect.GainGold(${amount.source()}, afterRecruits = $afterRecruits))")
    is Effect.RaiseTavernGoldCap -> listOf("emit(Effect.RaiseTavernGoldCap(${amount.source()}))")
    is Effect.IncreaseBloodGems -> listOf("emit(Effect.IncreaseBloodGems(${attack.source()}, ${health.source()}))")
    is Effect.IncreaseTavernMinionStats -> listOf("emit(Effect.IncreaseTavernMinionStats(${race?.let { "CardRaceEnum.${it.name}" }}, ${attack.source()}, ${health.source()}))")
    is Effect.IncreaseTavernSpellStats -> listOf("emit(Effect.IncreaseTavernSpellStats(${attack.source()}, ${health.source()}))")
    is Effect.PlayBloodGems -> listOf("emit(Effect.PlayBloodGems(${targets.source()}, ${count.source()}))")
    is Effect.GainMana -> listOf("gainMana(${amount.argument()}, empty = $empty, side = SideEnum.$side)")
    is Effect.RefreshMana -> {
        val amountArgument = amount?.let { "${it.argument()}, " }.orEmpty()
        listOf("refreshMana(${amountArgument}side = SideEnum.$side)")
    }

    is Effect.Draw -> {
        val draw = "draw($count, SideEnum.$side)"
        if (afterDraw.effects.isEmpty()) listOf(draw) else block(draw, afterDraw.sourceLines())
    }
    is Effect.DrawFiltered -> {
        val discovery = if (discover) ", discover = true" else ""
        val rank = costRank?.let { ", costRank = DrawCostRankEnum.$it" }.orEmpty()
        val deck = if (deckSide == side) "" else ", deckSide = SideEnum.$deckSide"
        val draw = "drawFiltered(${condition.source()}, SideEnum.$side$discovery$rank$deck)"
        if (afterDraw.effects.isEmpty()) listOf(draw) else block(draw, afterDraw.sourceLines())
    }
    is Effect.DiscoverDeckCopy -> listOf("emit(Effect.DiscoverDeckCopy(${condition.source()}))")
    is Effect.AddToHand -> if (triggerBattlecry)
        listOf("emit(Effect.AddToHand(${kotlinString(cardId)}, $count, SideEnum.$side, triggerBattlecry = true))")
    else listOf("addToHand(${kotlinString(cardId)}, count = $count, side = SideEnum.$side)")
    is Effect.ShuffleIntoDeck -> listOf("shuffleIntoDeck(${kotlinString(cardId)}, count = $count, side = SideEnum.$side)")
    is Effect.Fatigue -> {
        val bonus = when (val effect = reward) {
            null -> ""
            FatigueReward.GainStats -> ", reward = FatigueReward.GainStats"
            FatigueReward.DamageEnemies -> ", reward = FatigueReward.DamageEnemies"
            is FatigueReward.Summon -> ", reward = FatigueReward.Summon(${kotlinString(effect.minionId)})"
        }
        listOf("fatigue(SideEnum.$side, times = $times$bonus)")
    }
    is Effect.GainSpellcraft -> {
        val tier = if (copyTier) ", copyTier = true" else ""
        listOf("emit(Effect.GainSpellcraft(${kotlinString(cardId)}$tier))")
    }
    Effect.AdvanceDormancy -> listOf("emit(Effect.AdvanceDormancy)")
    is Effect.BuffTavernDeity -> listOf("emit(Effect.BuffTavernDeity(${attack.source()}, ${health.source()}))")
    is Effect.DiscardHandNeighbors -> listOf("emit(Effect.DiscardHandNeighbors(${center.source()}, $goldPerCard))")
    is Effect.DiscardHandForStats -> listOf("emit(Effect.DiscardHandForStats(${attack.source()}, ${health.source()}))")
    is Effect.RebornLeftmostAberrations -> listOf("emit(Effect.RebornLeftmostAberrations($count, EffectDurationEnum.${duration.name}))")
    is Effect.GainDiscardedStatsAndKeywords -> listOf("emit(Effect.GainDiscardedStatsAndKeywords($multiplier))")
    Effect.CopyDiscardedCardToHand -> listOf("emit(Effect.CopyDiscardedCardToHand)")
    Effect.GrowOoze -> listOf("emit(Effect.GrowOoze)")
    is Effect.GainLinkedTavernSpells -> listOf("emit(Effect.GainLinkedTavernSpells($count, $casts))")
    is Effect.BuffAfterTavernDiscards -> listOf("emit(Effect.BuffAfterTavernDiscards($deity))")
    is Effect.SummonWithAttack -> listOf("emit(Effect.SummonWithAttack(${kotlinString(cardId)}, ${attack.source()}))")
    is Effect.ShareAwakenedStats -> listOf("emit(Effect.ShareAwakenedStats($multiplier))")
    is Effect.SummonFallenAberrations -> listOf("emit(Effect.SummonFallenAberrations($count))")
    is Effect.ReturnDeityToSleep -> listOf("emit(Effect.ReturnDeityToSleep($deaths))")
    Effect.UpgradeSpellcraftTier -> listOf("emit(Effect.UpgradeSpellcraftTier)")
    Effect.AdvanceTavernMission -> listOf("emit(Effect.AdvanceTavernMission)")
    Effect.GainGoldenTavernDemon -> listOf("emit(Effect.GainGoldenTavernDemon)")
    Effect.RefreshMinionActivation -> listOf("emit(Effect.RefreshMinionActivation)")
    Effect.ImproveDragonStatReward -> listOf("emit(Effect.ImproveDragonStatReward)")
    Effect.TriggerFriendlyTurnEnd -> listOf("emit(Effect.TriggerFriendlyTurnEnd)")
    is Effect.GrantTurnEndStats -> listOf("emit(Effect.GrantTurnEndStats(${targets.source()}, ${attack.source()}, ${health.source()}))")
    is Effect.IncreaseTavernTribeStats -> listOf("emit(Effect.IncreaseTavernTribeStats(CardRaceEnum.${race.name}, ${attack.source()}, ${health.source()}))")
    Effect.CastLeftmostTavernSpellCopy -> listOf("emit(Effect.CastLeftmostTavernSpellCopy)")
    is Effect.MakeTavernMinionsGolden -> listOf("emit(Effect.MakeTavernMinionsGolden(${targets.source()}))")
    Effect.TriggerAdjacentBattlecries -> listOf("emit(Effect.TriggerAdjacentBattlecries)")
    is Effect.TriggerDeathrattleAndRally -> listOf("emit(Effect.TriggerDeathrattleAndRally(${target.source()}))")
    Effect.DiscoverAndCopyDeathrattle -> listOf("emit(Effect.DiscoverAndCopyDeathrattle)")
    is Effect.DiscoverAndTeachTavernSpell -> listOf("emit(Effect.DiscoverAndTeachTavernSpell(${kotlinString(apprenticeCardId)}))")
    Effect.CastLearnedTavernSpell -> listOf("emit(Effect.CastLearnedTavernSpell)")
    is Effect.SummonWithTavernSpellGrowth -> listOf("emit(Effect.SummonWithTavernSpellGrowth(${kotlinString(cardId)}, ${kotlinString(sourceCardId)}))")
    is Effect.BuffWithTurnSpellGrowth -> listOf("emit(Effect.BuffWithTurnSpellGrowth(${target.source()}, ${kotlinString(sourceCardId)}))")
    is Effect.GuessOpponentMinion -> listOf("emit(Effect.GuessOpponentMinion($copies))")
    is Effect.ImproveTavernSpell -> listOf("emit(Effect.ImproveTavernSpell(${target.source()}, ${attack.source()}, ${health.source()}))")
    is Effect.ScheduleDemonFodder -> listOf("emit(Effect.ScheduleDemonFodder($refreshes, $count))")
    is Effect.ConsumeChosenTavernMinion -> listOf("emit(Effect.ConsumeChosenTavernMinion(${target.source()}, $multiplier))")
    is Effect.ConsumeFriendlyMinion -> listOf("emit(Effect.ConsumeFriendlyMinion(${target.source()}, $multiplier, $gold))")
    is Effect.MultiplyTavernMinionStats -> listOf("emit(Effect.MultiplyTavernMinionStats($multiplier))")
    is Effect.TavernGoldMilestone -> block("emit(Effect.TavernGoldMilestone($interval, effectProgram", reward.sourceLines(), "}))")
    is Effect.GainTavernBonusKeywords -> listOf("emit(Effect.GainTavernBonusKeywords($count, ${targets.source()}, EffectDurationEnum.$duration))")
    is Effect.GainTavernSpellGems -> listOf("emit(Effect.GainTavernSpellGems($count))")
    is Effect.CastRandomTavernSpell -> listOf("emit(Effect.CastRandomTavernSpell(${preferredTarget.source()}))")
    is Effect.SetTavernCounter -> listOf("emit(Effect.SetTavernCounter(${amount.source()}))")
    is Effect.BuffPerSpellsCast -> listOf("emit(Effect.BuffPerSpellsCast(${targets.source()}, $interval, $amount))")
    is Effect.CastDeepBlues -> listOf("emit(Effect.CastDeepBlues(${targets.source()}, $attack, $health))")
    is Effect.GainRandomCard -> {
        val tribe = race?.let { ", race = CardRaceEnum.${it.name}" }.orEmpty()
        val printedCost = cost?.let { ", cost = $it" }.orEmpty()
        val rarity = if (legendary) ", legendary = true" else ""
        val source = "emit(Effect.GainRandomCard(${cardType?.let { "CardTypeEnum.${it.name}" }}, $cardClass, $spellSchool$tribe$printedCost$rarity"
        if (afterGain.effects.isEmpty()) listOf("$source))")
        else block("$source, afterGain = effectProgram", afterGain.sourceLines(), "}))")
    }
    is Effect.DiscoverCard -> {
        val keywords = requiredKeywords.joinToString(", ", transform = ::kotlinString)
        val raceName = race?.let { "CardRaceEnum.${it.name}" }
        val classFilter = cardClass?.let { ", cardClass = $it" }.orEmpty()
        val fixed = fixedPool?.joinToString(", ", prefix = ", fixedPool = setOf(", postfix = ")", transform = ::kotlinString).orEmpty()
        val rarity = if (legendary) ", legendary = true" else ""
        val classes = if (classCardsOnly) ", classCardsOnly = true" else ""
        val other = if (otherClass) ", otherClass = true" else ""
        val source = "emit(Effect.DiscoverCard(${cardType?.let(::kotlinString) ?: "null"}, setOf($keywords), cost = $cost, race = $raceName, spellSchool = $spellSchool$classFilter$fixed$rarity$classes$other"
        if (afterDiscover.effects.isEmpty()) listOf("$source))")
        else block("$source, afterDiscover = effectProgram", afterDiscover.sourceLines(), "}))")
    }
    is Effect.DiscoverTavernSpell -> listOf("emit(Effect.DiscoverTavernSpell($upToTier))")
    is Effect.StealTavernCard -> listOf("emit(Effect.StealTavernCard($highestTier))")
    is Effect.ConsumeTavernMinion -> listOf("emit(Effect.ConsumeTavernMinion(${consumer.source()}, $multiplier, $highestHealth))")
    is Effect.StealRandomTavernMinion -> listOf("emit(Effect.StealRandomTavernMinion(${race?.let { "CardRaceEnum.${it.name}" }}))")
    is Effect.GainRandomTavernCard -> {
        val tribe = race?.let { "CardRaceEnum.${it.name}" }
        val keyword = requiredKeyword?.let { ", requiredKeyword = ${kotlinString(it)}" }.orEmpty()
        val currentTier = if (currentTierOnly) ", currentTierOnly = true" else ""
        val stats = if (grantsMinionStats) ", grantsMinionStats = true" else ""
        val cost = printedCost?.let { ", printedCost = $it" }.orEmpty()
        listOf("emit(Effect.GainRandomTavernCard(CardTypeEnum.${cardType.name}, ${tier?.source()}, $tribe$keyword$currentTier$stats$cost))")
    }
    is Effect.DiscoverTavernMinion -> {
        val filter = if (upToTier || requiredKeyword != null)
            ", upToTier = $upToTier, requiredKeyword = ${requiredKeyword?.let(::kotlinString)}" else ""
        val tribe = race?.let { ", race = CardRaceEnum.${it.name}" }.orEmpty()
        listOf("emit(Effect.DiscoverTavernMinion(${tier?.source()}, ${emptyReward?.let(::kotlinString) ?: "null"}$filter$tribe))")
    }
    is Effect.DestroyAndReplaceMinion -> listOf("emit(Effect.DestroyAndReplaceMinion(${target.source()}, $count))")
    is Effect.Destroy -> listOf("destroy(${targets.source()}, simultaneous = $simultaneous)")
    is Effect.Discard -> listOf("emit(Effect.Discard(${card.source()}))")
    is Effect.CopyLastTavernSpell -> listOf("emit(Effect.CopyLastTavernSpell(${count.source()}))")
    is Effect.DestroyWeapon -> listOf("emit(Effect.DestroyWeapon(${weapon.source()}, WeaponDestructionRewardEnum.$reward))")
    is Effect.LoseWeaponDurability -> listOf("emit(Effect.LoseWeaponDurability(${weapon.source()}, $amount))")
    is Effect.EquipWeapon -> listOf("equipWeapon(${kotlinString(cardId)}, SideEnum.$side)")
    is Effect.RecruitMinion -> {
        val origin = if (fromHand) ", fromHand = true" else ""
        listOf("emit(Effect.RecruitMinion(${condition.source()}, ${position?.source()}, $count$origin))")
    }
    is Effect.CastDeckSpell -> listOf("emit(Effect.CastDeckSpell(secretOnly = $secretOnly, discover = $discover))")
    is Effect.CastTavernSpell -> listOf("emit(Effect.CastTavernSpell(${kotlinString(cardId)}, ${target?.source()}))")
    is Effect.BuffNextPurchasedMinion -> listOf("emit(Effect.BuffNextPurchasedMinion(${attack.source()}, ${health.source()}, $multiplier))")
    is Effect.ReinforceAdjacentShields -> listOf("emit(Effect.ReinforceAdjacentShields(${extraHits.source()}))")
    Effect.ImproveDisplayedTavernStats -> listOf("emit(Effect.ImproveDisplayedTavernStats)")
    Effect.GainSoldMinionSatellite -> listOf("emit(Effect.GainSoldMinionSatellite)")
    is Effect.TriggerFriendlyEndOfTurn -> listOf("emit(Effect.TriggerFriendlyEndOfTurn(${target.source()}))")
    is Effect.SummonHighestAttackHandMurlocs -> listOf("emit(Effect.SummonHighestAttackHandMurlocs($count))")
    is Effect.SummonPrototype -> listOf("emit(Effect.SummonPrototype(${kotlinString(automaton)}))")
    is Effect.SellForStatsAndKeywords -> listOf("emit(Effect.SellForStatsAndKeywords(${target.source()}, $multiplier))")
    is Effect.CastRandomSpell -> {
        val last = if (filter.costRange.last == Int.MAX_VALUE) "Int.MAX_VALUE" else filter.costRange.last.toString()
        val pool = "RandomSpellFilter(${filter.costRange.first}..$last, ${filter.cardClass}, ${filter.secretOnly})"
        listOf("emit(Effect.CastRandomSpell(${cost?.source()}, $pool, $count))")
    }
    is Effect.SpendAllMana -> block("emit(Effect.SpendAllMana(effectProgram", program.sourceLines(), "}))")
    is Effect.SpendManaForSummon -> {
        val token = minionId?.let { ", minionId = ${kotlinString(it)}" }.orEmpty()
        listOf("emit(Effect.SpendManaForSummon(${position?.source()}$token))")
    }
    is Effect.SummonRandomMinion -> {
        val tribe = race?.let { ", race = CardRaceEnum.${it.name}" }.orEmpty()
        val quality = if (legendary) ", legendary = true" else ""
        val quantity = if (count == 1) "" else ", count = $count"
        val range = costRange?.let { ", costRange = ${it.first}..${if (it.last == Int.MAX_VALUE) "Int.MAX_VALUE" else it.last}" }.orEmpty()
        val required = keyword?.let { ", keyword = ${kotlinString(it)}" }.orEmpty()
        val dynamic = costValue?.let { ", costValue = ${it.source()}" }.orEmpty()
        val printed = printedCostOf?.let { ", printedCostOf = ${it.source()}" }.orEmpty()
        val owner = if (side == SideEnum.FRIENDLY) "" else ", side = SideEnum.$side"
        listOf("emit(Effect.SummonRandomMinion($cost, ${position?.source()}$tribe$quality$quantity$range$required$dynamic$printed$owner))")
    }
    is Effect.Summon -> {
        val positionArgument = position?.let { ", position = ${it.source()}" }.orEmpty()
        listOf("summon(${kotlinString(cardId)}, count = $count, side = SideEnum.$side$positionArgument)")
    }
    is Effect.SummonWithOverflow -> block(
        "emit(Effect.SummonWithOverflow(${kotlinString(cardId)}, ${position?.source()}, effectProgram",
        whenFull.sourceLines(), "}))"
    )

    is Effect.Enchant -> listOf("enchant(${targets.source()}, ${enchantment.source()})")
    is Effect.NextCardCost -> listOf("emit(Effect.NextCardCost(${filter.source()}, $adjustment, $uses, $untilTurnEnd))")
    is Effect.ModifyStats -> {
        val weapon = durability?.let { ", durability = ${it.source()}" }.orEmpty()
        listOf("emit(Effect.ModifyStats(${targets.source()}, ${attack?.source()}, ${health?.source()}, EffectDurationEnum.$duration$weapon))")
    }
    is Effect.GrantAbility -> block(
        "grant(${targets.source()}, AbilityDefinition(${kotlinString(ability.id)}, AbilityKindEnum.${ability.kind}, program = effectProgram",
        ability.program.sourceLines(),
        "}), duration = EffectDurationEnum.$duration)",
    )

    is Effect.ReturnToHand -> {
        val modifier = handEnchantment?.let { ", ${it.source()}" }.orEmpty()
        listOf("returnToHand(${targets.source()}$modifier)")
    }
    is Effect.Silence -> listOf("silence(${targets.source()})")
    is Effect.TriggerTavernBattlecry -> listOf("emit(Effect.TriggerTavernBattlecry(${target.source()}))")
    is Effect.TriggerDeathrattles -> listOf("triggerDeathrattles(${targets.source()})")
    is Effect.ChangeController -> listOf("changeController(${targets.source()}, SideEnum.$side)")
    is Effect.Transform -> listOf("transform(${targets.source()}, ${kotlinString(cardId)})")
    is Effect.Corrupt -> listOf("emit(Effect.Corrupt(${kotlinString(cardId)}))")
    is Effect.Evolve -> listOf("emit(Effect.Evolve(${targets.source()}, $costChange))")
    is Effect.TransformTavernMinions -> listOf("emit(Effect.TransformTavernMinions(${typeSource.source()}))")
    Effect.MakeRandomTavernMinionGolden -> listOf("emit(Effect.MakeRandomTavernMinionGolden)")
    is Effect.AddMatchingTavernMinion -> listOf("emit(Effect.AddMatchingTavernMinion(${target.source()}))")
    is Effect.GainTavernCopy -> listOf("emit(Effect.GainTavernCopy(${target.source()}))")
    is Effect.Copy -> {
        val positionArgument = position?.let { ", position = ${it.source()}" }.orEmpty()
        listOf("copy(${target.source()}, side = SideEnum.$side, kind = CopyKindEnum.$kind$positionArgument)")
    }

    is Effect.Conditional -> if (elseProgram.effects.isEmpty()) {
        block("conditional(${condition.source()})", thenProgram.sourceLines())
    } else {
        buildList {
            addAll(
                block(
                    "conditional(${condition.source()}, effectProgram",
                    thenProgram.sourceLines(),
                    "}, effectProgram {"
                )
            )
            addAll(elseProgram.sourceLines().indented())
            add("})")
        }
    }

    is Effect.Repeat -> block("repeat(${times.argument()})", program.sourceLines())
    is Effect.BindTargets -> block("bindTargets(${kotlinString(key)}, ${targets.source()})", program.sourceLines())
    is Effect.Choose -> block("choose(${kotlinString(key)})", options.flatMap { option ->
        block("option(${kotlinString(option.id)}, ${kotlinString(option.label)})", option.program.sourceLines())
    })

    is Effect.ForcedAttackSequence ->
        listOf("forcedAttacks(${attacker.source()}, ${targets.source()}, randomOrder = $randomOrder)")

    is Effect.Unsupported -> listOf("unsupported(${kotlinString(feature)})")
    is Effect.Compute -> (computation as GeneratedComputation).sourceLines()
    is Effect.RandomChoice -> block("randomChoice", outcomes.flatMap { outcome ->
        block("outcome(${outcome.weight})", outcome.program.sourceLines())
    })

    is Effect.SetMemory -> listOf("setMemory(${kotlinString(key)}, ${value.source()})")
    is Effect.DrawType, is Effect.IncrementMemory, is Effect.Sequence ->
        error("卡牌生成器尚未导出该效果：${javaClass.simpleName}")
}

internal sealed interface GeneratedComputation : EffectComputation {
    fun sourceLines(): List<String>
}

internal class SplitSpellDamage(val total: IntValue, val candidates: EntitySelector) : GeneratedComputation {
    override fun evaluate(context: AbilityContext): EffectProgram {
        val spellPower = context.state.entities.values
            .filter { it.controllerId == context.controllerId && it.zone == "PLAY" }
            .sumOf { it.number("SPELLPOWER") ?: 0 }
        val hit = Effect.Damage(EntitySelector.Random(candidates), 1, DamageKindEnum.ABILITY)
        val times = IntValue.Add(total, IntValue.Constant(spellPower))
        return EffectProgram(listOf(Effect.Repeat(times, EffectProgram(listOf(hit)))))
    }

    override fun sourceLines() = listOf(
        "compute { context ->",
        "    val spellPower = context.state.entities.values.filter { it.controllerId == context.controllerId && it.zone == \"PLAY\" }.sumOf { it.number(\"SPELLPOWER\") ?: 0 }",
        "    effectProgram {",
        "        repeat(IntValue.Add(${total.source()}, IntValue.Constant(spellPower))) {",
        "            damage(EntitySelector.Random(${candidates.source()}), 1, DamageKindEnum.ABILITY)",
        "        }",
        "    }",
        "}",
    )
}

internal data object ResummonDeathrattleBearer : GeneratedComputation {
    override fun evaluate(context: AbilityContext): EffectProgram {
        val cardId = context.lastKnown?.entity?.cardId
        val summon = if (cardId == null) Effect.Unsupported("再次召唤需要亡语所属随从的卡牌身份")
        else Effect.Summon(cardId, position = IntValue.DeathrattleSummonPosition)
        return EffectProgram(listOf(summon))
    }

    override fun sourceLines() = listOf(
        "compute { context ->",
        "    val cardId = context.lastKnown?.entity?.cardId",
        "    val summon = if (cardId == null) Effect.Unsupported(\"再次召唤需要亡语所属随从的卡牌身份\")",
        "    else Effect.Summon(cardId, position = IntValue.DeathrattleSummonPosition)",
        "    EffectProgram(listOf(summon))",
        "}",
    )
}

internal class AvailableTotems(cardIds: List<String>) : GeneratedComputation {
    private val pool = cardIds.toList()

    override fun evaluate(context: AbilityContext): EffectProgram {
        val existing = context.state.entities.values
            .filter { it.zone == "PLAY" && it.controllerId == context.controllerId }
            .map { it.cardId }.toSet()
        val available = pool.filterNot { it in existing }
        if (available.isEmpty()) return EffectProgram.EMPTY
        val outcomes = available.map { WeightedProgram(1.0, EffectProgram(listOf(Effect.Summon(it)))) }
        return EffectProgram(listOf(Effect.RandomChoice(outcomes)))
    }

    override fun sourceLines() = listOf(
        "compute { context ->",
        "    val existing = context.state.entities.values.filter { it.zone == \"PLAY\" && it.controllerId == context.controllerId }.map { it.cardId }.toSet()",
        "    val available = listOf(${pool.joinToString(transform = ::kotlinString)}).filterNot { it in existing }",
        "    if (available.isEmpty()) EffectProgram.EMPTY else EffectProgram(listOf(Effect.RandomChoice(available.map {",
        "        WeightedProgram(1.0, EffectProgram(listOf(Effect.Summon(it))))",
        "    })))",
        "}",
    )
}
