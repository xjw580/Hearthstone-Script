package club.xiaojiawei.hs.generator

import club.xiaojiawei.hs.api.CardRaceEnum
import club.xiaojiawei.hs.api.CardTypeEnum
import club.xiaojiawei.hs.sdk.cards.*

/**
 * 酒馆野兽与鱼人的施法、亡语和战吼规则
 * @author 肖嘉威
 * @date 2026/12/2 18:08
 */
internal object TavernBeastMurlocGrammar {
    private val markup = Regex("""</?[bi]>|\[x]|\s+""")
    private val damagedHandBuff = Regex("""嘲讽。每当本随从受到伤害，使你手牌中的一张随从牌获得\+(\d+)/\+(\d+)。""")
    private val self = EntitySelector.Self
    private val friends = EntitySelector.Minions(SideEnum.FRIENDLY)
    private val other = EntitySelector.Except(friends, self)
    private fun slot(index: Int) = IntValue.Tag(self, "TAG_SCRIPT_DATA_NUM_$index")
    private fun oneOf(entity: EntitySelector, candidates: EntitySelector) = RuleCondition.All(listOf(
        RuleCondition.GreaterThan(IntValue.Count(entity), IntValue.Constant(0)),
        RuleCondition.LessThan(IntValue.Count(EntitySelector.Except(entity, candidates)), IntValue.Constant(1))
    ))

    fun parse(card: DatabaseCard, catalogue: CardReferenceCatalog): ParsedCard? {
        if (card.cardSet != "1453") return null
        val body = card.text?.replace(markup, "") ?: return null
        val golden = card.cardId.endsWith("_G")
        val copies = if (golden) 2 else 1
        val twice = if (golden) "，触发两次" else ""
        val dependencies = mutableSetOf<String>()
        val tags = card.scriptStats.mapValues { it.value.toString() }.toMutableMap()
        fun repeat(effect: Effect) = if (golden) Effect.Repeat(IntValue.Constant(2), EffectProgram(listOf(effect))) else effect
        fun ability(kind: String, type: AbilityKindEnum, effect: Effect, trigger: TriggerSpec? = null, targets: List<TargetSpec> = emptyList()) =
            ParsedAbility(kind, AbilityDefinition(trigger?.event?.name ?: kind, type, targets, EffectProgram(listOf(effect)), trigger = trigger))
        fun triggered(event: EventKindEnum, condition: RuleCondition, effect: Effect) =
            ability("triggered", AbilityKindEnum.TRIGGER, effect, TriggerSpec(event, condition))
        val tribeBuff = Effect.IncreaseTavernTribeStats(CardRaceEnum.BEAST, slot(1), slot(2))
        val abilities = mutableListOf<ParsedAbility>()
        val ability = when (card.cardId.removeSuffix("_G")) {
            "BG29_300" -> {
                val stats = damagedHandBuff.matchEntire(body)?.groupValues ?: return null
                tags["TAUNT"] = "1"
                val hand = EntitySelector.Filtered(EntitySelector.InZone("HAND"), RuleCondition.HasTag(self, "CARDTYPE", "MINION"))
                triggered(EventKindEnum.DAMAGED, RuleCondition.SourceIsEventTarget,
                    Effect.ModifyStats(EntitySelector.Random(hand), IntValue.Constant(stats[1].toInt()), IntValue.Constant(stats[2].toInt())))
            }
            "BGS_078", "TB_BaconUps_135" -> {
                val goldenMacaw = card.cardId == "TB_BaconUps_135"
                val extra = if (goldenMacaw) "，触发两次" else ""
                if (body != "进击：触发你最左边的亡语（本随从的除外）${extra}。") return null
                tags["BACON_RALLY"] = "1"
                val deathrattles = EntitySelector.Filtered(other, RuleCondition.GreaterThan(IntValue.Tag(self, "DEATHRATTLE"), IntValue.Constant(0)))
                val trigger = Effect.TriggerDeathrattles(EntitySelector.Edge(deathrattles, rightmost = false))
                triggered(EventKindEnum.ATTACK_DECLARED, RuleCondition.Rally,
                    if (goldenMacaw) Effect.Repeat(IntValue.Constant(2), EffectProgram(listOf(trigger))) else trigger)
            }
            "BG31_149" -> {
                val quantity = if (golden) "2个" else "一个"
                if (body != "战吼：获得${quantity}随机额外关键词。") return null
                tags.putAll(CardTextParser.parse(card.copy(text = ""), catalogue).tags)
                tags["BATTLECRY"] = "1"
                ability("battlecry", AbilityKindEnum.BATTLECRY, Effect.GainTavernBonusKeywords(copies, duration = EffectDurationEnum.PERMANENT))
            }
            "BG27_556" -> {
                val number = if (golden) "2个" else ""
                if (body != "每场战斗中，一旦你有空位，召唤你手牌中攻击力最高的${number}鱼人，其登场仅限本场战斗。") return null
                triggered(EventKindEnum.TAVERN_COMBAT_STARTED, RuleCondition.SourceIsEventTarget,
                    Effect.SummonHighestAttackHandMurlocs(copies))
            }
            "BGS_018", "TB_BaconUps_085" -> {
                if (body != "亡语：在本局对战中，你的野兽拥有+{0}/+{1}（无论它们在哪）。") return null
                tags["DEATHRATTLE"] = "1"
                ability("deathrattle", AbilityKindEnum.DEATHRATTLE, tribeBuff)
            }
            "BG34_Giant_362" -> {
                val count = if (golden) "四" else "两"
                if (body != "亡语：施放戈德林的祝福，触发${count}次。") return null
                tags["DEATHRATTLE"] = "1"
                val spell = "BG37_320".also(dependencies::add)
                ability("deathrattle", AbilityKindEnum.DEATHRATTLE,
                    Effect.Repeat(IntValue.Constant(2 * copies), EffectProgram(listOf(Effect.CastTavernSpell(spell)))))
            }
            "BG33_893" -> {
                if (body != "在你使用一张等级{2}或以下的牌后，使你的鱼人获得+{0}/+{1}。") return null
                val murlocs = EntitySelector.Filtered(friends, RuleCondition.HasRace(self, CardRaceEnum.MURLOC))
                triggered(EventKindEnum.CARD_RESOLVED, RuleCondition.FriendlyCardPlayedAtMostTier(slot(3)),
                    Effect.ModifyStats(murlocs, slot(1), slot(2)))
            }
            "BG34_Giant_319" -> {
                if (body != "在你的回合结束时，使你的随从获得+{0}/+{1}。在你使用一张等级3或以下的牌后提升此效果。") return null
                abilities += triggered(EventKindEnum.CARD_RESOLVED, RuleCondition.FriendlyCardPlayedAtMostTier(IntValue.Constant(3)),
                    Effect.ImproveDisplayedTavernStats)
                triggered(EventKindEnum.TURN_ENDED, RuleCondition.ControllerTurn(), Effect.ModifyStats(friends, slot(1), slot(2)))
            }
            "BG37_320" -> {
                if (body != "在本局对战中，你的野兽拥有+{0}/+{1}（无论它们在哪）。") return null
                ability("onPlay", AbilityKindEnum.PLAY, tribeBuff)
            }
            "BG37_328" -> {
                if (body != "每当你对本随从施放法术，使你的野兽在本局对战中获得+{0}/+{1}（无论它们在哪）。") return null
                triggered(EventKindEnum.TAVERN_SPELL_CAST, RuleCondition.FriendlySpellCastOnSelf, tribeBuff)
            }
            "BG37_Giant_303" -> {
                if (body != "每当另一只友方野兽攻击时，施放戈德林的祝福${twice}。") return null
                val beasts = EntitySelector.Filtered(other, RuleCondition.HasRace(self, CardRaceEnum.BEAST))
                val spell = "BG37_320".also(dependencies::add)
                triggered(EventKindEnum.ATTACK_DECLARED, oneOf(EntitySelector.EventSource, beasts), repeat(Effect.CastTavernSpell(spell)))
            }
            "BG37_Giant_500" -> {
                if (body != "每当你使用一张亡语或进击随从牌，触发其亡语和进击效果${twice}。") return null
                triggered(EventKindEnum.CARD_RESOLVED, oneOf(EntitySelector.EventSource, other),
                    repeat(Effect.TriggerDeathrattleAndRally(EntitySelector.EventSource)))
            }
            "BG37_Giant_300" -> {
                if (body != "嘲讽。亡语：触发相邻随从的战吼${twice}。") return null
                tags["TAUNT"] = "1"
                tags["DEATHRATTLE"] = "1"
                ability("deathrattle", AbilityKindEnum.DEATHRATTLE, repeat(Effect.TriggerAdjacentBattlecries))
            }
            "BG37_Giant_801" -> {
                val quantity = if (golden) "两个其他" else "另一个"
                if (body != "战吼：使${quantity}鱼人变为金色。") return null
                tags["BATTLECRY"] = "1"
                val eligible = EntitySelector.Filtered(EntitySelector.Except(EntitySelector.TavernMinionsWithGoldenForm, self),
                    RuleCondition.HasRace(self, CardRaceEnum.MURLOC))
                ability("battlecry", AbilityKindEnum.BATTLECRY, Effect.MakeTavernMinionsGolden(EntitySelector.Chosen("murlocs")),
                    targets = listOf(TargetSpec("murlocs", eligible, minCount = copies, maxCount = copies, allowFewerWhenInsufficient = true)))
            }
            "BG37_022" -> {
                val quantity = if (golden) "两" else "一"
                if (body != "在你使用{1}张随从牌后，随机获取${quantity}张等级{2}的酒馆法术牌。（还剩{0}张！）") return null
                val reward = Effect.GainRandomTavernCard(CardTypeEnum.BATTLEGROUND_SPELL, slot(3))
                val progress = Effect.Conditional(RuleCondition.LessThan(slot(1), IntValue.Constant(2)),
                    EffectProgram(listOf(Effect.SetTavernCounter(slot(2)), repeat(reward))),
                    EffectProgram(listOf(Effect.SetTavernCounter(IntValue.Add(slot(1), IntValue.Constant(-1))))))
                triggered(EventKindEnum.CARD_RESOLVED, RuleCondition.AnotherFriendlyMinionPlayed, progress)
            }
            "BG37_023" -> {
                if (body != "在你的回合结束时，施放你手牌中最左边的酒馆法术牌的一张复制${twice}（尽可能以本随从为目标）。") return null
                triggered(EventKindEnum.TURN_ENDED, RuleCondition.ControllerTurn(), repeat(Effect.CastLeftmostTavernSpellCopy))
            }
            "BG37_321" -> {
                val quantity = if (golden) "2" else "一"
                if (body != "发动（{0}）：发现${quantity}张亡语随从牌。直到下回合，复制其亡语。") return null
                tags["DEATHRATTLE"] = "0"
                ability("activated", AbilityKindEnum.ACTIVATED, repeat(Effect.DiscoverAndCopyDeathrattle))
            }
            "BG37_330" -> {
                if (body != "亡语：召唤一只{0}/{1}的猿猴。（在本局对战中你每施放一个酒馆法术都会提升！）") return null
                val token = (if (golden) "BG37_330_Gt" else "BG37_330t").also(dependencies::add)
                tags["DEATHRATTLE"] = "1"
                ability("deathrattle", AbilityKindEnum.DEATHRATTLE, Effect.SummonWithTavernSpellGrowth(token, card.cardId))
            }
            "BG37_864" -> {
                if (body != "战吼：使你手牌中的一张随从牌获得+{0}/+{1}。（在本回合中你每施放过一个酒馆法术都会提升！）") return null
                tags["BATTLECRY"] = "1"
                val hand = EntitySelector.Filtered(EntitySelector.InZone("HAND"), RuleCondition.HasTag(self, "CARDTYPE", "MINION"))
                val target = TargetSpec("hand-minion", hand, optionalWhenNoCandidates = true)
                ability("battlecry", AbilityKindEnum.BATTLECRY, Effect.BuffWithTurnSpellGrowth(EntitySelector.Chosen(target.key), card.cardId), targets = listOf(target))
            }
            "BG37_862" -> {
                if (body != "发动（{2}）：选择你手牌中一张使随从获得属性值的酒馆法术牌，使其额外获得+{0}/+{1}。") return null
                val target = TargetSpec("spell", EntitySelector.TavernStatSpellsInHand)
                ability("activated", AbilityKindEnum.ACTIVATED, Effect.ImproveTavernSpell(EntitySelector.Chosen(target.key), slot(1), slot(2)), targets = listOf(target))
            }
            "BG37_Giant_805" -> {
                val end = if (golden) "触发两次。" else ""
                if (body != "发动（{0}）：发现一张酒馆法术牌，获取一张1/1的鱼人并教会它该法术。$end") return null
                val apprentice = "BG33_890t".also(dependencies::add)
                ability("activated", AbilityKindEnum.ACTIVATED, repeat(Effect.DiscoverAndTeachTavernSpell(apprentice)))
            }
            "BG33_890t" -> {
                if (body != "战吼：本随从施放{0}。（本随从无法三连。）") return null
                tags["BATTLECRY"] = "1"
                ability("battlecry", AbilityKindEnum.BATTLECRY, Effect.CastLearnedTavernSpell)
            }
            "BG37_Giant_910" -> {
                val reward = if (golden) "一张该随从的2张复制" else "一张该随从的复制"
                if (body != "发动（0）：猜中来自你下一个对手战队的随从，获取${reward}。") return null
                dependencies += setOf("BG37_Giant_910t", "BG37_Giant_910t2")
                ability("activated", AbilityKindEnum.ACTIVATED, Effect.GuessOpponentMinion(copies))
            }
            "BG37_Giant_910t" -> {
                if (body != "（你猜对手在上一场战斗中没有随从。如果猜对，获取一张小袋钱币）") return null
                return ParsedCard(tags, emptyList(), emptyList(), syntaxParsed = true)
            }
            else -> return null
        }
        val missing = dependencies.filter { catalogue.cardById(it) == null }
        if (missing.isNotEmpty()) return ParsedCard(emptyMap(), emptyList(), listOf("酒馆卡库缺少：${missing.joinToString()}"))
        return ParsedCard(tags, abilities + ability, emptyList(), dependencies = dependencies, syntaxParsed = true)
    }
}
