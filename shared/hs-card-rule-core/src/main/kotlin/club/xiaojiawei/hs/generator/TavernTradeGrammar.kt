package club.xiaojiawei.hs.generator

import club.xiaojiawei.hs.api.CardRaceEnum
import club.xiaojiawei.hs.sdk.cards.*

/**
 * 酒馆购买、折扣和英雄技能的卡文规则
 * @author 肖嘉威
 * @date 2026/12/2 17:54
 */
internal object TavernTradeGrammar {
    private val markup = Regex("""</?[bi]>|\[x]|\s+""")
    private val parameter = Regex("""\{(\d+)\}""")
    private val bounties = setOf("BG33_811", "BG33_812", "BG33_813", "BG33_814", "BG33_815")

    fun parse(card: DatabaseCard): ParsedCard? {
        if (card.cardSet != "1453") return null
        val text = card.text?.replace(markup, "") ?: return null
        val tags = card.scriptStats.mapValues { it.value.toString() }.toMutableMap()
        var dependencies: Set<String> = emptySet()
        val abilities = mutableListOf<ParsedAbility>()
        fun value(index: Int) = IntValue.Tag(EntitySelector.Self, "TAG_SCRIPT_DATA_NUM_${index + 1}")
        fun activate(effect: Effect) {
            abilities += ParsedAbility(
                "activated", AbilityDefinition(
                    "activate", AbilityKindEnum.ACTIVATED,
                    program = EffectProgram(listOf(effect))
                )
            )
        }

        fun trigger(event: EventKindEnum, condition: RuleCondition, effects: List<Effect>) {
            abilities += ParsedAbility(
                "triggered", AbilityDefinition(
                    event.name, AbilityKindEnum.TRIGGER,
                    trigger = TriggerSpec(event, condition), program = EffectProgram(effects)
                )
            )
        }

        val golden = card.cardId.endsWith("_G")
        when (card.cardId.removeSuffix("_G")) {
            "BG25_032" -> {
                val twice = if (golden) "，触发两次" else ""
                if (text != "每当一张卡牌被置入你的手牌，使另一个友方海盗获得+{0}/+{1}${twice}。") return null
                val otherPirates = EntitySelector.Except(
                    EntitySelector.Filtered(
                        EntitySelector.Minions(SideEnum.FRIENDLY),
                        RuleCondition.HasRace(EntitySelector.Self, CardRaceEnum.PIRATE)
                    ), EntitySelector.Self
                )
                val buff = Effect.ModifyStats(EntitySelector.Random(otherPirates), value(0), value(1))
                trigger(
                    EventKindEnum.HAND_CARD_ADDED,
                    RuleCondition.EventTargetIsFriendly,
                    List(if (golden) 2 else 1) { buff })
            }

            "BG31_301" -> {
                val twice = if (golden) "，触发两次" else ""
                if (text != "发动（{1}）：触发另一个友方随从的回合结束时效果${twice}。") return null
                val other = EntitySelector.Except(EntitySelector.Minions(SideEnum.FRIENDLY), EntitySelector.Self)
                val target = TargetSpec("target", other)
                val trigger = Effect.TriggerFriendlyEndOfTurn(EntitySelector.Chosen(target.key))
                abilities += ParsedAbility(
                    "activated", AbilityDefinition(
                        "activate", AbilityKindEnum.ACTIVATED,
                        targets = listOf(target), program = EffectProgram(List(if (golden) 2 else 1) { trigger })
                    )
                )
            }

            "BG36_344" -> {
                if (text != "在你发现一张牌后，使你的其他海盗获得+{0}/+{1}。（在本局对战中你每使用过一张金色随从牌都会提升！）") return null
                trigger(
                    EventKindEnum.TAVERN_CARD_DISCOVERED, RuleCondition.ControllerIsEventSource,
                    listOf(Effect.BuffPiratesAfterDiscovery)
                )
            }

            "BG33_811", "BG33_812" -> {
                val health = card.cardId == "BG33_811"
                val before = if (health) "+{1}生命值" else "+{0}攻击力"
                if (text != "使四个友方随从获得${before}。@使四个友方随从获得+{0}/+{1}。") return null
                tags.putIfAbsent(if (health) value(0).name else value(1).name, "0")
                val four = EntitySelector.Random(EntitySelector.Minions(SideEnum.FRIENDLY), count = 4)
                abilities += ParsedAbility(
                    "onPlay", AbilityDefinition(
                        "bounty", AbilityKindEnum.PLAY,
                        program = EffectProgram(listOf(Effect.ModifyStats(four, value(0), value(1))))
                    )
                )
            }

            "BG33_814" -> {
                if (text != "随机获取一张你的多数随从的类型的随从牌。") return null
                abilities += ParsedAbility(
                    "onPlay", AbilityDefinition(
                        "bounty", AbilityKindEnum.PLAY,
                        program = EffectProgram(listOf(Effect.GainMajorityTavernMinion))
                    )
                )
            }

            "BG36_520t" -> {
                if (text != "无法使用。5回合后，打开宝箱并随机获取一张具有类型的金色随从牌！（还剩{0}回合！）") return null
                tags["LITERALLY_UNPLAYABLE"] = "1"
                abilities += ParsedAbility(
                    "triggered", AbilityDefinition(
                        "countdown",
                        AbilityKindEnum.TRIGGER,
                        activeZones = setOf("HAND"),
                        trigger = TriggerSpec(EventKindEnum.TURN_STARTED, RuleCondition.ControllerTurn()),
                        program = EffectProgram(listOf(Effect.AdvanceLockbox(IntValue.Constant(1))))
                    )
                )
            }

            "BG37_Giant_230" -> {
                if (text != "战吼，亡语，进击：获取一张上锁宝箱。如果你已有宝箱，改为使其提前{0}回合打开。") return null
                val advance = listOf(Effect.AdvanceLockbox(value(0)))
                listOf(
                    "battlecry" to AbilityKindEnum.BATTLECRY,
                    "deathrattle" to AbilityKindEnum.DEATHRATTLE
                ).forEach { (id, kind) ->
                    abilities += ParsedAbility(id, AbilityDefinition(id, kind, program = EffectProgram(advance)))
                }
                trigger(EventKindEnum.ATTACK_DECLARED, RuleCondition.Rally, advance)
                tags["BACON_RALLY"] = "1"
                tags["DEATHRATTLE"] = "1"
                tags["BATTLECRY"] = "1"
                dependencies = setOf("BG36_520t")
            }

            "BG37_HERO_300p" -> {
                if (text != "发现一个等级{0}的随从。（在本回合中你每购买一个随从都会提升！）") return null
                activate(Effect.DiscoverTavernMinion(value(0)))
                trigger(
                    EventKindEnum.TAVERN_CARD_BOUGHT,
                    RuleCondition.HasTag(EntitySelector.EventTarget, "CARDTYPE", "MINION"),
                    listOf(Effect.UpdatePurchaseDiscoverTier)
                )
                trigger(
                    EventKindEnum.TURN_STARTED,
                    RuleCondition.ControllerTurn(),
                    listOf(Effect.UpdatePurchaseDiscoverTier)
                )
            }

            "BG37_HERO_301p" -> {
                val dawn = "跳过你的第一回合，改为前往大型时空扭曲。锁定你在其中购买的牌，直到你花掉45枚铸币才可以使用。"
                if (text != "${dawn}（还剩{0}枚！）@${dawn}（已完成！）") return null
                tags["BACON_FIRST_TURN_TIMEWARP"] = "1"
            }

            "BG37_031" -> {
                if (text != "在你的回合开始时，随机使酒馆中两张牌的消耗减少（{0}）枚。") return null
                trigger(
                    EventKindEnum.TURN_STARTED,
                    RuleCondition.ControllerTurn(),
                    listOf(Effect.DiscountTavernGoods(value(0), 2))
                )
            }

            "BG37_033" -> {
                val twice = if (golden) "，触发两次" else ""
                if (text != "每当你购买消耗为（2）或以下的牌，使你的海盗获得+{0}/+{1}${twice}。") return null
                val pirates = EntitySelector.Filtered(
                    EntitySelector.Minions(SideEnum.FRIENDLY),
                    RuleCondition.HasRace(EntitySelector.Self, CardRaceEnum.PIRATE)
                )
                val buff = Effect.ModifyStats(pirates, value(0), value(1))
                trigger(
                    EventKindEnum.TAVERN_CARD_BOUGHT, RuleCondition.LessThan(
                        IntValue.Tag(EntitySelector.EventTarget, "BACON_LAST_BUY_PRICE"), IntValue.Constant(3)
                    ),
                    List(if (golden) 2 else 1) { buff })
            }

            "BG37_231" -> {
                if (text != "发动（{0}）：酒馆中卡牌消耗的铸币减少（{1}）枚。") return null
                activate(Effect.DiscountTavernGoods(value(1)))
            }

            "BG37_238" -> {
                if (text != "嘲讽。本随从消耗的铸币为（2）枚。") return null
                tags["TAUNT"] = "1"
                tags["BACON_BUY_COST"] = "2"
            }

            "BG37_232" -> {
                val count = if (golden) "四张" else "两张"
                if (text != "当你出售本随从时，刷新酒馆，使其中额外加入${count}消耗为（1）的悬赏令。") return null
                trigger(
                    EventKindEnum.MINION_SOLD, RuleCondition.SourceIsEventTarget,
                    listOf(Effect.RefreshTavern(if (golden) 4 else 2, 0, bountyCost = 1))
                )
                dependencies = bounties
            }

            "BG37_Giant_233" -> {
                val tier = if (golden) 3 else 2
                if (text != "每当酒馆即将提供等级${tier}或以下的随从，改为提供悬赏令。") return null
                tags["BACON_BOUNTY_REPLACE_TIER"] = tier.toString()
                dependencies = bounties
            }

            "BG37_Giant_231" -> {
                if (text != "使随从获得属性值的酒馆法术消耗的铸币减少（{0}）枚。") return null
                val amount = card.scriptStats["TAG_SCRIPT_DATA_NUM_1"] ?: return null
                val aura = AuraDefinition(
                    EntitySelector.TavernStatSpellBuyButtons,
                    EnchantmentDefinition(card.cardId, mapOf("COST" to -amount))
                )
                return ParsedCard(
                    tags, emptyList(), emptyList(), auras = listOf(
                        AbilityDefinition(
                            "spell-price",
                            AbilityKindEnum.AURA, condition = RuleCondition.InFriendlyRecruit, aura = aura
                        )
                    ), syntaxParsed = true
                )
            }

            "BG37_Giant_232" -> {
                val count = if (golden) "两个" else "一个"
                if (text != "发动（{0}）：发现${count}等级{1}的金色随从。") return null
                val discover = Effect.DiscoverGoldenTavernMinion(value(1))
                activate(if (golden) Effect.Repeat(IntValue.Constant(2), EffectProgram(listOf(discover))) else discover)
            }

            else -> return null
        }
        val missing = parameter.findAll(text).map { value(it.groupValues[1].toInt()).name }.toSet() - tags.keys
        if (missing.isNotEmpty()) {
            val reason = "酒馆卡牌缺少印刷参数：${missing.joinToString()}"
            return ParsedCard(
                emptyMap(),
                emptyList(),
                listOf(reason),
                failureStage = "lowering",
                catalogueIssues = listOf(reason)
            )
        }
        return ParsedCard(tags, abilities, emptyList(), dependencies = dependencies, syntaxParsed = true)
    }
}
