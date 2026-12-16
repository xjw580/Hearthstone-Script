package club.xiaojiawei.hs.generator

import club.xiaojiawei.hs.api.CardRaceEnum
import club.xiaojiawei.hs.sdk.cards.*

/**
 * 酒馆战队随从的发动与触发规则
 * @author 肖嘉威
 * @date 2026/12/2 17:55
 */
internal object TavernWarbandGrammar {
    private val markup = Regex("</?[bi]>|\\s+")
    private val friendly = EntitySelector.Minions(SideEnum.FRIENDLY)
    private val chosen = EntitySelector.Chosen("target")
    private val otherFriendly = EntitySelector.Except(friendly, EntitySelector.Self)
    private const val repeatForGolden = "。每有一个友方金色随从，重复一次。"
    private val controllerPlay = equalValues(
        IntValue.Tag(EntitySelector.EventSource, "CONTROLLER"),
        IntValue.Tag(EntitySelector.Self, "CONTROLLER")
    )

    fun parse(card: DatabaseCard, catalogue: CardReferenceCatalog): ParsedCard? {
        if (card.type != "MINION" || card.cardSet != "1453") return null
        val text = card.text?.replace(markup, "") ?: return null
        val gold = card.tavernPremium == 1
        val times = if (gold) 2 else 1
        val tags = cardKeywordTags.values.associateWith { "0" }.toMutableMap()
        tags.putAll(card.printedMinionStates)
        tags.putAll(card.scriptStats.mapValues { it.value.toString() })
        val abilities = mutableListOf<ParsedAbility>()
        var dependencies = emptySet<String>()
        fun active(effect: Effect, candidates: EntitySelector? = null) {
            val targets = candidates?.let { listOf(TargetSpec("target", it)) }.orEmpty()
            abilities += ParsedAbility(
                "activated",
                AbilityDefinition("activate", AbilityKindEnum.ACTIVATED, targets, EffectProgram(listOf(effect)))
            )
        }

        fun death(effect: Effect) {
            tags["DEATHRATTLE"] = "1"
            abilities += ParsedAbility(
                "deathrattle",
                AbilityDefinition("deathrattle", AbilityKindEnum.DEATHRATTLE, program = EffectProgram(listOf(effect)))
            )
        }

        fun trigger(event: EventKindEnum, condition: RuleCondition, vararg effects: Effect) {
            tags["TRIGGER_VISUAL"] = "1"
            abilities += ParsedAbility(
                "triggered", AbilityDefinition(
                    "on-${event.name}", AbilityKindEnum.TRIGGER,
                    trigger = TriggerSpec(event, condition), program = EffectProgram(effects.toList())
                )
            )
        }
        when (text) {
            "在你的回合结束时，使相邻的随从获得+{0}攻击力${repeatForGolden}@在你的回合结束时，使相邻的随从获得+{0}/+{1}${repeatForGolden}" -> {
                val self = EntitySelector.Self
                val golden = EntitySelector.Filtered(friendly, RuleCondition.HasTag(self, "PREMIUM", "1"))
                val count = IntValue.Add(IntValue.Constant(1), IntValue.Count(golden))
                tags.putIfAbsent("TAG_SCRIPT_DATA_NUM_2", "0")
                val buff = Effect.ModifyStats(
                    EntitySelector.Adjacent(self),
                    IntValue.Tag(self, "TAG_SCRIPT_DATA_NUM_1"), IntValue.Tag(self, "TAG_SCRIPT_DATA_NUM_2")
                )
                trigger(
                    EventKindEnum.TURN_ENDED,
                    RuleCondition.ControllerTurn(),
                    Effect.Repeat(count, EffectProgram(listOf(buff)))
                )
            }

            "在你触发一个亡语后，永久获得+{0}/+{1}。" -> {
                val attack = card.scriptStats["TAG_SCRIPT_DATA_NUM_1"] ?: return null
                val health = card.scriptStats["TAG_SCRIPT_DATA_NUM_2"] ?: return null
                trigger(
                    EventKindEnum.TAVERN_DEATHRATTLE_RESOLVED, RuleCondition.EventTargetIsFriendly,
                    Effect.ModifyStats(
                        EntitySelector.Self, IntValue.Constant(attack), IntValue.Constant(health),
                        EffectDurationEnum.THROUGH_TAVERN_COMBAT
                    )
                )
            }

            "每当你召唤野兽时，使其获得+{1}攻击力并永久提升此效果。" -> {
                val friendlyBeast = RuleCondition.All(
                    listOf(
                        controllerPlay, RuleCondition.Not(RuleCondition.SourceIsEventSource),
                        RuleCondition.HasRace(EntitySelector.EventSource, CardRaceEnum.BEAST)
                    )
                )
                trigger(
                    EventKindEnum.SUMMONED, friendlyBeast, Effect.ModifyStats(
                        EntitySelector.EventSource,
                        attack = IntValue.Tag(EntitySelector.Self, "TAG_SCRIPT_DATA_NUM_2")
                    ), TavernWarbandEffect.ImproveSummonAttack
                )
            }

            "烈毒。战斗开始时：你每有一个随从类型，获得+{0}/+{1}和一个随机额外关键词${if (gold) "，触发两次" else ""}。" -> {
                tags["VENOMOUS"] = "1"
                trigger(
                    EventKindEnum.TAVERN_COMBAT_STARTED,
                    RuleCondition.Always,
                    *Array(times) { TavernWarbandEffect.GainStatsAndKeywordPerType })
            }

            "圣盾。风怒。进击：移除目标的所有额外关键词。" -> {
                listOf("DIVINE_SHIELD", "WINDFURY", "BACON_RALLY").forEach { tags[it] = "1" }
                trigger(
                    EventKindEnum.ATTACK_DECLARED,
                    RuleCondition.Rally,
                    TavernWarbandEffect.StripAttackTargetKeywords
                )
            }

            "同时对其攻击目标相邻的随从造成伤害。进击：如果你控制着其他金色随从，获得圣盾。" -> {
                tags["CLEAVE"] = "1"
                tags["BACON_RALLY"] = "1"
                val golden =
                    EntitySelector.Filtered(otherFriendly, RuleCondition.HasTag(EntitySelector.Self, "PREMIUM", "1"))
                val hasGolden = RuleCondition.GreaterThan(IntValue.Count(golden), IntValue.Constant(0))
                val shield = Effect.Enchant(
                    EntitySelector.Self,
                    EnchantmentDefinition("divine-shield", mapOf("DIVINE_SHIELD" to 1))
                )
                trigger(
                    EventKindEnum.ATTACK_DECLARED,
                    RuleCondition.Rally,
                    Effect.Conditional(hasGolden, EffectProgram(listOf(shield)))
                )
            }

            "在回合结束时，使每个类型的各一个友方随从获得+{0}/+{1}。（在本回合中，你每施放过一个酒馆法术都会提升！）" ->
                trigger(
                    EventKindEnum.TURN_ENDED,
                    RuleCondition.ControllerTurn(),
                    TavernWarbandEffect.BuffEachType(EffectDurationEnum.PERMANENT, growsWithTurnSpells = true)
                )

            "发动（{0}）：直到下回合，使另一个随从获得{1}个随机额外关键词。" -> {
                val count = card.scriptStats["TAG_SCRIPT_DATA_NUM_2"] ?: return null
                active(
                    Effect.GainTavernBonusKeywords(count, chosen),
                    EntitySelector.Except(EntitySelector.Minions(), EntitySelector.Self)
                )
            }

            "在你的回合结束时，使每个类型的各一个友方随从获得+{0}/+{1}并提升此效果。" ->
                trigger(
                    EventKindEnum.TURN_ENDED,
                    RuleCondition.ControllerTurn(true),
                    TavernWarbandEffect.BuffEachType(EffectDurationEnum.PERMANENT),
                    Effect.ImproveDisplayedTavernStats
                )

            "发动（{0}）：消灭另一个友方随从。直到下回合，获得“亡语：召唤该随从${if (gold) "的2个复制" else ""}”。" ->
                active(TavernWarbandEffect.SacrificeForDeathrattle(times), otherFriendly)

            "发动（{0}）：获取一个随机友方随从的${if (gold) "2张" else "一张"}原始版复制（时空扭曲随从除外）。" ->
                active(TavernWarbandEffect.GainPlainCopies(times))

            "发动（{0}）：使你攻击力最低的两个随从的属性值${if (gold) "变为三倍" else "翻倍"}。" ->
                active(TavernWarbandEffect.MultiplyLowestAttackStats(if (gold) 3 else 2))

            "亡语：使每个类型的各一个友方随从永久获得+{0}/+{1}。在你使用没有类型的随从牌后提升此效果。" -> {
                death(TavernWarbandEffect.BuffEachType(EffectDurationEnum.THROUGH_TAVERN_COMBAT))
                trigger(
                    EventKindEnum.CARD_RESOLVED, RuleCondition.All(
                        listOf(
                            controllerPlay,
                            RuleCondition.HasTag(EntitySelector.EventSource, "CARDTYPE", "MINION"),
                            RuleCondition.HasNoRace(EntitySelector.EventSource)
                        )
                    ), Effect.ImproveDisplayedTavernStats
                )
            }

            "在你对一个友方随从施放酒馆法术后，本随从对其左边的随从施放该法术${if (gold) "，触发两次" else ""}。" ->
                trigger(
                    EventKindEnum.CARD_RESOLVED,
                    RuleCondition.All(listOf(controllerPlay, RuleCondition.EventIsTavernSpell)),
                    *Array(times) { TavernWarbandEffect.RepeatSpellOnLeft })

            "圣盾。嘲讽。风怒。烈毒。亡语：召唤${if (gold) "四" else "两"}个1/1的植物。" -> {
                val plant = catalogue.tavernMinionIdsNamed("植物").singleOrNull { id ->
                    catalogue.cardById(id)?.let { it.attack == 1 && it.health == 1 && it.tavernPremium != 1 } == true
                } ?: return null
                dependencies = setOf(plant)
                listOf("DIVINE_SHIELD", "TAUNT", "WINDFURY", "VENOMOUS").forEach { tags[it] = "1" }
                death(Effect.Summon(plant, position = IntValue.DeathrattleSummonPosition, count = 2 * times))
            }

            "发动（{0}）：使一个不同的友方随从获得本随从的${if (gold) "双倍" else ""}属性值。" -> {
                val atk = IntValue.Tag(EntitySelector.Self, "ATK")
                val hp = IntValue.Add(
                    IntValue.Tag(EntitySelector.Self, "HEALTH"),
                    IntValue.Multiply(IntValue.Constant(-1), IntValue.Tag(EntitySelector.Self, "DAMAGE"))
                )
                active(
                    Effect.ModifyStats(
                        chosen,
                        IntValue.Multiply(IntValue.Constant(times), atk),
                        IntValue.Multiply(IntValue.Constant(times), hp)
                    ), otherFriendly
                )
            }

            "每当你使用一张牌时，使等级与其相同或更高的友方随从获得+{0}/+{1}。" -> {
                val tier = IntValue.Tag(EntitySelector.EventSource, "TECH_LEVEL")
                val candidates = EntitySelector.Filtered(
                    friendly,
                    RuleCondition.Not(RuleCondition.LessThan(IntValue.Tag(EntitySelector.Self, "TECH_LEVEL"), tier))
                )
                trigger(
                    EventKindEnum.CARD_PLAYED, controllerPlay, Effect.ModifyStats(
                        candidates,
                        IntValue.Tag(EntitySelector.Self, "TAG_SCRIPT_DATA_NUM_1"),
                        IntValue.Tag(EntitySelector.Self, "TAG_SCRIPT_DATA_NUM_2")
                    )
                )
            }

            else -> return null
        }
        return ParsedCard(tags, abilities, emptyList(), dependencies = dependencies, syntaxParsed = true)
    }
}
