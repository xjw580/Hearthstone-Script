package club.xiaojiawei.hs.generator

import club.xiaojiawei.hs.sdk.SpellTypeEnum
import club.xiaojiawei.hs.sdk.cards.IntValue

/**
 * 法术描述的效果分类
 * @author 肖嘉威
 * @date 2026/11/7 02:36
 */
internal object SpellClassifier {
    fun classify(card: DatabaseCard): SpellTypeEnum = classify(card.type, card.text)

    fun classify(type: String?, text: String?): SpellTypeEnum {
        if (type == "BATTLEGROUND_SPELL") {
            return if (isBattlegroundsMinionBuff(type, text)) SpellTypeEnum.BUFF else SpellTypeEnum.UNKNOWN
        }
        if (type != "SPELL") return SpellTypeEnum.NOT_SPELL
        if (text.isNullOrBlank()) return SpellTypeEnum.UNKNOWN
        val syntax = try {
            CardTextGrammar(CardTextLexer.tokenize(text), "SPELL").parse()
        } catch (_: CardSyntaxException) {
            return SpellTypeEnum.UNKNOWN
        }
        if (syntax.abilities.isEmpty() || syntax.abilities.any { it.kind !in setOf("onPlay", "outcast", "finale", "combo", "withoutCombo") }) return SpellTypeEnum.UNKNOWN
        var buff = false
        var damage = false
        var unknown = false
        fun visit(effects: List<EffectSyntax>) {
            for (effect in effects) {
                when (effect) {
                    is EffectSyntax.ArmorForKills -> if (effect.damage != null) damage = true
                    is EffectSyntax.Damage, is EffectSyntax.DamageIfPresent, is EffectSyntax.DamageWithAdjacent,
                    is EffectSyntax.DamageWithHero, is EffectSyntax.Fatigue,
                    is EffectSyntax.SpendArmorForDamage, is EffectSyntax.DamageRange, is EffectSyntax.SplitDamage, is EffectSyntax.DamageUntilDeath -> damage = true
                    is EffectSyntax.IncreaseTavernMinionStats -> buff = true
                    is EffectSyntax.Buff -> if (effect.stats.values.any { it > 0 }) buff = true
                    is EffectSyntax.GainStatsPerTarget -> if ((effect.attack ?: 0) > 0 || (effect.health ?: 0) > 0) buff = true
                    is EffectSyntax.ScriptStatBuff, is EffectSyntax.CastDeepBlues, is EffectSyntax.BuffPerSpellsCast, is EffectSyntax.AttackBuff,
                    is EffectSyntax.DoubleAttack, is EffectSyntax.DoubleHealth -> buff = true
                    is EffectSyntax.Keyword -> when (effect.name) {
                        "嘲讽", "圣盾", "潜行", "冲锋", "突袭", "风怒", "超级风怒", "剧毒", "烈毒", "吸血", "扰魔", "免疫", "复生", "顺劈" -> buff = true
                        "FROZEN", "无法攻击" -> Unit
                        else -> unknown = true
                    }
                    is EffectSyntax.Draw -> visit(effect.afterDraw)
                    is EffectSyntax.DrawFiltered -> visit(effect.afterDraw)
                    is EffectSyntax.UntilNextRecruit -> visit(effect.effects)
                    is EffectSyntax.PermanentTavernGain -> visit(effect.effects)
                    is EffectSyntax.CastRandomSpell, is EffectSyntax.CastDeckSpell -> unknown = true
                    is EffectSyntax.SpendAllMana -> visit(listOf(effect.effect))
                    is EffectSyntax.BindTargets -> visit(effect.effects)
                    is EffectSyntax.Conditional -> visit(effect.effects)
                    is EffectSyntax.CountConditional -> visit(effect.effects)
                    is EffectSyntax.TavernGoldConditional -> visit(effect.effects)
                    is EffectSyntax.RaceConditional -> {
                        visit(effect.effects)
                        visit(effect.otherwise)
                    }
                    is EffectSyntax.TurnConditional -> visit(effect.effects)
                    is EffectSyntax.ArmorHistoryConditional -> {
                        visit(effect.effects)
                        visit(effect.otherwise)
                    }
                    is EffectSyntax.StatConditional -> visit(effect.effects)
                    is EffectSyntax.PresenceConditional -> visit(effect.effects)
                    is EffectSyntax.HandPresenceConditional -> visit(effect.effects)
                    is EffectSyntax.NoMinionsInDeckConditional -> visit(listOf(effect.effect))
                    is EffectSyntax.EmptyHandConditional -> visit(effect.effects)
                    is EffectSyntax.Repeat -> if (effect.count > 0) visit(listOf(effect.effect))
                    is EffectSyntax.RepeatEffects -> visit(effect.effects)
                    is EffectSyntax.RepeatPerTarget -> visit(listOf(effect.effect))
                    is EffectSyntax.Choose -> effect.branches.forEach { visit(it.effects) }
                    is EffectSyntax.GrantDeathrattle, is EffectSyntax.TriggerTavernBattlecry, is EffectSyntax.TriggerDeathrattles -> unknown = true
                    is EffectSyntax.ConsumeTavernMinion, is EffectSyntax.SetStat, is EffectSyntax.SwapAttackHealth -> unknown = true
                    is EffectSyntax.Heal, is EffectSyntax.HealFully, EffectSyntax.RewindHeroDamage, is EffectSyntax.SetArmor, is EffectSyntax.ConvertHealthToArmor,
                    EffectSyntax.DrawToOpponentHandSize, is EffectSyntax.AddToHand, is EffectSyntax.ShuffleIntoDeck, is EffectSyntax.GainLackeys, is EffectSyntax.GainRandomCard, is EffectSyntax.Armor,
                    is EffectSyntax.TemporaryMana, is EffectSyntax.GainMana, is EffectSyntax.RefreshMana, is EffectSyntax.GainGold, is EffectSyntax.GainFreeRefreshes,
                    is EffectSyntax.RefreshTavern, is EffectSyntax.RaiseTavernGoldCap, is EffectSyntax.IncreaseBloodGems, is EffectSyntax.IncreaseTavernSpellStats, is EffectSyntax.PlayBloodGems,
                    is EffectSyntax.CopyLastTavernSpell, is EffectSyntax.GainTavernCopy,
                    is EffectSyntax.AddMatchingTavernMinion, is EffectSyntax.TransformTavernMinions, EffectSyntax.MakeRandomTavernMinionGolden,
                    is EffectSyntax.Destroy, is EffectSyntax.DestroyAndReplaceMinion, is EffectSyntax.DestroyExceptRandom, is EffectSyntax.SummonTotem, is EffectSyntax.SummonCompanion,
                    EffectSyntax.SummonAllAnimalCompanions, EffectSyntax.ResummonBearer, is EffectSyntax.SummonDormantSeed,
                    is EffectSyntax.TakeControl, is EffectSyntax.DestroyWeapon, is EffectSyntax.LoseDurability, is EffectSyntax.ForcedAttacks,
                    is EffectSyntax.DiscardRandom, is EffectSyntax.ReturnToHand, is EffectSyntax.Silence, EffectSyntax.SelfCopy, EffectSyntax.RecruitSelfFromDeck, is EffectSyntax.CopyTarget,
                    is EffectSyntax.Summon, is EffectSyntax.SpendManaForSummon, is EffectSyntax.SummonRandomMinion, is EffectSyntax.RecruitMinion, is EffectSyntax.EquipWeapon, is EffectSyntax.Transform, is EffectSyntax.Select,
                    is EffectSyntax.Evolve, is EffectSyntax.Discover, is EffectSyntax.DiscoverDeckCopy, is EffectSyntax.DiscoverCurrentTier, is EffectSyntax.DiscoverTier, is EffectSyntax.DiscoverTavernSpell,
                    is EffectSyntax.GainRandomTavernCard, is EffectSyntax.GainInvocations, is EffectSyntax.StealRandomTavernMinion, is EffectSyntax.StealTavernCard,
                    is EffectSyntax.NextCardCost -> Unit
                }
            }
        }
        syntax.abilities.forEach { visit(it.effects) }
        return when {
            unknown -> SpellTypeEnum.UNKNOWN
            buff && damage -> SpellTypeEnum.BUFF_AND_DAMAGE
            buff -> SpellTypeEnum.BUFF
            damage -> SpellTypeEnum.DAMAGE
            else -> SpellTypeEnum.OTHER
        }
    }

    private val positiveStatSlot = Regex("""\+\{[0-9]+\}""")

    fun isBattlegroundsMinionBuff(type: String?, text: String?): Boolean {
        if (type !in setOf("BATTLEGROUND_SPELL", "SPELL") || text.isNullOrBlank()) return false
        return text.split('@').all { variant ->
            // 属性模板的加号足以判断增益方向。
            val tokens = CardTextLexer.tokenize(variant.replace(positiveStatSlot, "+1"))
            if (friendlyBuffSpell(tokens)) return@all true
            // 酒馆法术直接强化指定随从时，追加效果不改变施放目标。
            if (type != "BATTLEGROUND_SPELL" || tokens.first().kind != TokenKindEnum.MAKE ||
                tokens.getOrNull(1)?.number != 1) return@all false
            val end = tokens.indexOfFirst { it.kind == TokenKindEnum.PERIOD || it.kind == TokenKindEnum.COMMA }
            end in 1 until tokens.lastIndex - 1 && friendlyBuffSpell(tokens.take(end) + tokens.last())
        }
    }

    private fun friendlyBuffSpell(tokens: List<CardToken>): Boolean {
        val syntax = try {
            CardTextGrammar(tokens, "SPELL", battlegrounds = true).parse()
        } catch (_: CardSyntaxException) {
            return false
        }
        return syntax.overload == null && syntax.auras.isEmpty() && syntax.keywords.isEmpty() &&
                syntax.abilities.isNotEmpty() && syntax.abilities.all { ability ->
            ability.kind == "onPlay" && ability.condition == null &&
                    ability.effects.isNotEmpty() && ability.effects.all(::friendlyMinionBuff)
        }
    }

    // 成长计数只描述后续升级，不改变本次使用的目标或效果。
    private val progress = Regex("""(?<=。)在[^。@，：；]+后提升。\s*(?:<i>（还剩\{\d+\}[^（）]*）</i>)?$""")

    fun isTargetedHeroPowerStatBuff(text: String?): Boolean {
        if (text.isNullOrBlank()) return false
        return text.trim().split('@').all { variant ->
            val description = variant.replace(progress, "").replace(positiveStatSlot, "+1")
            val syntax = try {
                CardTextGrammar(CardTextLexer.tokenize(description), "HERO_POWER").parse()
            } catch (_: CardSyntaxException) {
                return@all false
            }
            val ability = syntax.abilities.singleOrNull() ?: return@all false
            ability.kind == "activated" && ability.condition == null && syntax.auras.isEmpty() &&
                    syntax.keywords.isEmpty() && syntax.overload == null && ability.effects.isNotEmpty() &&
                    ability.effects.all { it is EffectSyntax.Buff && it.target.mode == TargetModeEnum.CHOSEN && friendlyMinionBuff(it) }
        }
    }

    private fun friendlyMinionBuff(effect: EffectSyntax): Boolean {
        val target = when (effect) {
            is EffectSyntax.UntilNextRecruit -> return effect.effects.isNotEmpty() && effect.effects.all(::friendlyMinionBuff)
            is EffectSyntax.DoubleHealth -> effect.target
            is EffectSyntax.DoubleAttack -> effect.target
            is EffectSyntax.ScriptStatBuff -> {
                if (effect.attack != IntValue.CurrentTavernTier || effect.health != IntValue.CurrentTavernTier) return false
                effect.target
            }
            is EffectSyntax.Choose -> return effect.branches.isNotEmpty() && effect.branches.all { branch ->
                branch.effects.isNotEmpty() && branch.effects.all(::friendlyMinionBuff)
            }
            is EffectSyntax.Buff -> {
                if (effect.stats.isEmpty() || effect.stats.any { (stat, amount) ->
                        stat !in setOf("ATK", "HEALTH") || amount <= 0
                    }) return false
                effect.target
            }
            is EffectSyntax.Keyword -> {
                if (effect.name !in setOf("嘲讽", "圣盾", "风怒", "复生", "剧毒", "烈毒")) return false
                effect.target
            }
            else -> return false
        }
        if (target.type != TargetTypeEnum.MINION || target.zones != setOf("PLAY") || target.side == TextSideEnum.ENEMY) return false
        return target.mode == TargetModeEnum.CHOSEN ||
                target == TargetSyntax(TargetTypeEnum.MINION, side = TextSideEnum.FRIENDLY)
    }
}
