package club.xiaojiawei.hs.generator

import club.xiaojiawei.hs.api.CardRaceEnum
import club.xiaojiawei.hs.sdk.cards.*

/**
 * 酒馆亡灵的亡语、召唤与发动规则。
 * @author 肖嘉威
 * @date 2026/12/2 18:13
 */
internal object TavernUndeadGrammar {
    private val markup = Regex("</?[bi]>|\\s+")
    private val nightmare = Regex("亡语：使一个不同的友方亡灵获得“亡语：召唤一个(?:金色的?)?(.+?)”。")

    fun parse(card: DatabaseCard, catalogue: CardReferenceCatalog): ParsedCard? {
        if (card.cardSet != "1453" || card.type !in setOf("MINION", "BATTLEGROUND_SPELL")) return null
        val body = card.text?.replace(markup, "") ?: return null
        val self = EntitySelector.Self
        val friendly = EntitySelector.Minions(SideEnum.FRIENDLY)
        val other = EntitySelector.Except(friendly, self)
        val undead = RuleCondition.HasRace(self, CardRaceEnum.UNDEAD)
        val target = EntitySelector.Chosen("target")
        val zero = IntValue.Constant(0)
        val tags = card.scriptStats.mapValues { it.value.toString() }.toMutableMap()
        val abilities = mutableListOf<ParsedAbility>()
        val dependencies = mutableSetOf<String>()
        fun slot(index: Int) = IntValue.Tag(self, "TAG_SCRIPT_DATA_NUM_$index")
        fun printed(index: Int) = card.scriptStats["TAG_SCRIPT_DATA_NUM_$index"]?.let(IntValue::Constant)
        fun add(kind: String, type: AbilityKindEnum, effects: List<Effect>, candidates: EntitySelector? = null) {
            val targets = candidates?.let { listOf(TargetSpec("target", it)) }.orEmpty()
            abilities += ParsedAbility(kind, AbilityDefinition(kind, type, targets, EffectProgram(effects)))
        }

        fun trigger(event: EventKindEnum, condition: RuleCondition, vararg effects: Effect) {
            abilities += ParsedAbility(
                "triggered", AbilityDefinition(
                    "on-${event.name}", AbilityKindEnum.TRIGGER,
                    program = EffectProgram(effects.toList()), trigger = TriggerSpec(event, condition)
                )
            )
        }

        fun grantSummon(recipients: EntitySelector, summoned: String, count: Int): Effect {
            val effect = Effect.Summon(summoned, count = count, position = IntValue.DeathrattleSummonPosition)
            return Effect.GrantAbility(
                recipients, AbilityDefinition(
                    "summon-$summoned", AbilityKindEnum.DEATHRATTLE,
                    program = EffectProgram(listOf(effect))
                )
            )
        }

        fun skeleton(): String? = catalogue.tavernMinionIdsNamed("骷髅").singleOrNull {
            catalogue.cardById(it)?.let { token -> token.attack == 1 && token.health == 1 } == true
        }?.also(dependencies::add)

        val copies = if (card.cardId.endsWith("_G")) 2 else 1
        val quantity = if (copies == 2) "两个" else "一个"
        val skeletonTrigger = "每当你对本随从施放法术，召唤${quantity}1/1的骷髅"
        when {
            body == "亡语：召唤${if (copies == 2) "十" else "五"}个1/1的骷髅。每有一个放不下的骷髅，使你的亡灵在本局对战中获得+{0}攻击力（无论它们在哪）。" -> {
                val summoned = skeleton() ?: return null
                val reward = Effect.IncreaseTavernTribeStats(CardRaceEnum.UNDEAD, printed(1) ?: return null, zero)
                val attempt = Effect.SummonWithOverflow(
                    summoned,
                    IntValue.DeathrattleSummonPosition,
                    EffectProgram(listOf(reward))
                )
                add("deathrattle", AbilityKindEnum.DEATHRATTLE, List(5 * copies) { attempt })
                tags["DEATHRATTLE"] = "1"
            }

            body == "使一个亡灵获得“亡语：召唤两个1/1的骷髅。”" -> {
                val summoned = skeleton() ?: return null
                add(
                    "onPlay", AbilityKindEnum.PLAY, listOf(grantSummon(target, summoned, 2)),
                    EntitySelector.Filtered(EntitySelector.Minions(), undead)
                )
            }

            nightmare.matchEntire(body)?.groupValues?.get(1) == card.name && card.name != null -> {
                val normal = card.cardId.removeSuffix("_G")
                val conditions = listOf(
                    undead, RuleCondition.Not(RuleCondition.CardIs(self, normal)),
                    RuleCondition.Not(RuleCondition.CardIs(self, "${normal}_G"))
                )
                val recipients = EntitySelector.Random(EntitySelector.Filtered(other, RuleCondition.All(conditions)))
                add("deathrattle", AbilityKindEnum.DEATHRATTLE, listOf(grantSummon(recipients, card.cardId, 1)))
                tags["DEATHRATTLE"] = "1"
            }

            body == "发动（{0}）：消灭一个其他友方亡灵以获得{1}枚铸币。" ||
                    body == "发动（{0}）：对另一个亡灵施放邪恶仪式${if (copies == 2) "，触发两次" else ""}。" -> {
                tags["INTERACTABLE_OBJECT"] = "1"
                tags["INTERACTABLE_OBJECT_COST"] = card.scriptStats["TAG_SCRIPT_DATA_NUM_1"]?.toString() ?: return null
                if (body.contains("消灭")) {
                    add(
                        "activated",
                        AbilityKindEnum.ACTIVATED,
                        listOf(Effect.Destroy(target), Effect.GainGold(printed(2) ?: return null)),
                        EntitySelector.Filtered(other, undead)
                    )
                } else {
                    val spell = "BG37_900".also(dependencies::add)
                    add(
                        "activated", AbilityKindEnum.ACTIVATED, List(copies) { Effect.CastTavernSpell(spell, target) },
                        EntitySelector.Filtered(EntitySelector.Except(EntitySelector.Minions(), self), undead)
                    )
                }
            }

            body == "$skeletonTrigger（每回合限{1}次。）@$skeletonTrigger（还剩{0}次！）" -> {
                val summoned = skeleton() ?: return null
                val eligible = RuleCondition.All(
                    listOf(
                        RuleCondition.FriendlySpellCastOnSelf,
                        RuleCondition.GreaterThan(slot(1), zero)
                    )
                )
                trigger(
                    EventKindEnum.TAVERN_SPELL_CAST,
                    eligible,
                    Effect.SetTavernCounter(IntValue.Add(slot(1), IntValue.Constant(-1))),
                    Effect.Summon(summoned, count = copies)
                )
                trigger(
                    EventKindEnum.TURN_STARTED,
                    RuleCondition.ControllerTurn(),
                    Effect.SetTavernCounter(printed(2) ?: return null)
                )
            }

            body == "每当你即将召唤放不下的随从，使你生命值最高的随从获得+{0}/+{1}。" -> {
                trigger(
                    EventKindEnum.EXCESS_SUMMON, RuleCondition.ControllerIsEventSource,
                    Effect.ModifyStats(
                        EntitySelector.HighestHealth(friendly),
                        printed(1) ?: return null,
                        printed(2) ?: return null
                    )
                )
            }

            body == "每当你即将召唤放不下的随从，使你的随从永久获得+{0}/+{1}。" -> {
                trigger(
                    EventKindEnum.EXCESS_SUMMON, RuleCondition.ControllerIsEventSource, Effect.ModifyStats(
                        friendly,
                        printed(1) ?: return null, printed(2) ?: return null, EffectDurationEnum.THROUGH_TAVERN_COMBAT
                    )
                )
            }

            body == "每当你召唤一个亡灵，永久获得+{0}/+{1}。（如果放不下，改为+{2}/+{3}！）" -> {
                val summoned = EntitySelector.EventTarget
                trigger(
                    EventKindEnum.SUMMONED, RuleCondition.All(
                        listOf(
                            RuleCondition.Not(RuleCondition.SourceIsEventTarget),
                            equalValues(IntValue.Tag(summoned, "CONTROLLER"), IntValue.Tag(self, "CONTROLLER")),
                            RuleCondition.HasRace(summoned, CardRaceEnum.UNDEAD)
                        )
                    ),
                    Effect.ModifyStats(
                        self,
                        printed(1) ?: return null,
                        printed(2) ?: return null,
                        EffectDurationEnum.THROUGH_TAVERN_COMBAT
                    )
                )
                trigger(
                    EventKindEnum.EXCESS_SUMMON, RuleCondition.All(
                        listOf(
                            RuleCondition.ControllerIsEventSource,
                            RuleCondition.ExcessSummonHasRace(CardRaceEnum.UNDEAD)
                        )
                    ), Effect.ModifyStats(
                        self, printed(3) ?: return null,
                        printed(4) ?: return null, EffectDurationEnum.THROUGH_TAVERN_COMBAT
                    )
                )
            }

            body == "每当一个友方亡语随从死亡，你的亡灵在本局对战中拥有+{0}攻击力（无论它们在哪）。" -> {
                trigger(
                    EventKindEnum.DIED, RuleCondition.FriendlyDeathrattleMinionDied,
                    Effect.IncreaseTavernTribeStats(CardRaceEnum.UNDEAD, printed(1) ?: return null, zero)
                )
            }

            body == "亡语：使你的其他随从获得+{0}生命值。（在本随从获得攻击力后永久提升！）" -> {
                add("deathrattle", AbilityKindEnum.DEATHRATTLE, listOf(Effect.ModifyStats(other, health = slot(1))))
                tags["DEATHRATTLE"] = "1"
                trigger(
                    EventKindEnum.MINION_ATTACK_CHANGED, RuleCondition.All(
                        listOf(
                            RuleCondition.SourceIsEventTarget,
                            RuleCondition.GreaterThan(IntValue.EventAmount, IntValue.LastKnownTargetTag("ATK"))
                        )
                    ), Effect.ImproveDeathrattleHealth
                )
            }

            else -> return null
        }
        return ParsedCard(tags, abilities, emptyList(), dependencies = dependencies, syntaxParsed = true)
    }
}
