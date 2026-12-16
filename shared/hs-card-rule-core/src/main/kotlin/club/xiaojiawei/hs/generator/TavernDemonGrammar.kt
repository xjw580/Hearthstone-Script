package club.xiaojiawei.hs.generator

import club.xiaojiawei.hs.api.CardRaceEnum
import club.xiaojiawei.hs.api.GameTags
import club.xiaojiawei.hs.sdk.cards.*

/**
 * 酒馆恶魔的饲料、吞食与强化规则。
 * @author 肖嘉威
 * @date 2026/12/2 17:58
 */
internal object TavernDemonGrammar {
    private val markup = Regex("</?[bi]>|\\s+")

    fun parse(card: DatabaseCard): ParsedCard? {
        if (card.type != "MINION" || card.cardSet != "1453") return null
        val body = card.text?.replace(markup, "") ?: return null
        val golden = card.cardId.endsWith("_G")
        val first = card.scriptStats["TAG_SCRIPT_DATA_NUM_1"]
        val second = card.scriptStats["TAG_SCRIPT_DATA_NUM_2"]
        val abilities = mutableListOf<ParsedAbility>()
        val tags = card.scriptStats.mapValues { it.value.toString() }.toMutableMap()
        val dependencies = mutableSetOf<String>()
        fun activate(cost: Int, effects: List<Effect>, candidates: EntitySelector? = null) {
            tags["INTERACTABLE_OBJECT"] = "1"
            tags["INTERACTABLE_OBJECT_COST"] = cost.toString()
            val targets = candidates?.let { listOf(TargetSpec("target", it)) }.orEmpty()
            abilities += ParsedAbility(
                "activated",
                AbilityDefinition("activated", AbilityKindEnum.ACTIVATED, targets, EffectProgram(effects))
            )
        }

        fun trigger(event: EventKindEnum, condition: RuleCondition, effect: Effect) {
            abilities += ParsedAbility(
                "triggered", AbilityDefinition(
                    "on-${event.name}", AbilityKindEnum.TRIGGER,
                    program = EffectProgram(listOf(effect)), trigger = TriggerSpec(event, condition)
                )
            )
        }

        val target = EntitySelector.Chosen("target")
        val demons = EntitySelector.Filtered(
            EntitySelector.Minions(), RuleCondition.HasRace(EntitySelector.Self, CardRaceEnum.DEMON)
        )
        when (card.cardId.removeSuffix("_G")) {
            "BG34_PreMadeChamp_013" -> {
                if (first == null || body != "在你花掉{4}枚铸币后，使酒馆中的随从在本局对战中获得+{2}/+{3}。（还剩{0}枚！）") return null
                val interval = card.scriptStats["TAG_SCRIPT_DATA_NUM_5"]?.takeIf { it > 0 } ?: return null
                val attack = card.scriptStats["TAG_SCRIPT_DATA_NUM_3"] ?: return null
                val health = card.scriptStats["TAG_SCRIPT_DATA_NUM_4"] ?: return null
                val reward =
                    Effect.IncreaseTavernMinionStats(null, IntValue.Constant(attack), IntValue.Constant(health))
                trigger(
                    EventKindEnum.TAVERN_GOLD_SPENT, RuleCondition.ControllerIsEventSource,
                    Effect.TavernGoldMilestone(interval, EffectProgram(listOf(reward)))
                )
            }

            "BG26_523" -> {
                if (first == null || second == null || body != "在你的英雄受到伤害后，使你的恶魔获得+{0}/+{1}。在你的回合结束时，提升此效果。") return null
                val hero = RuleCondition.All(
                    listOf(
                        RuleCondition.HasTag(EntitySelector.EventTarget, "CARDTYPE", "HERO"),
                        equalValues(
                            IntValue.Tag(EntitySelector.EventTarget, "CONTROLLER"),
                            IntValue.Tag(EntitySelector.Self, "CONTROLLER")
                        )
                    )
                )
                trigger(
                    EventKindEnum.DAMAGED, hero, Effect.ModifyStats(
                        demons, IntValue.Tag(EntitySelector.Self, "TAG_SCRIPT_DATA_NUM_1"),
                        IntValue.Tag(EntitySelector.Self, "TAG_SCRIPT_DATA_NUM_2")
                    )
                )
                trigger(
                    EventKindEnum.TURN_ENDED,
                    RuleCondition.ControllerTurn(true),
                    Effect.ImproveDisplayedTavernStats
                )
            }

            "BG34_Giant_583" -> {
                if (first == null || card.tavernActivationCost == null || body != "发动（{1}）：吞食另一个友方随从以获得其${if (golden) "双倍" else ""}属性值和{0}枚铸币。") return null
                activate(
                    card.tavernActivationCost,
                    listOf(Effect.ConsumeFriendlyMinion(target, if (golden) 2 else 1, first)),
                    EntitySelector.Except(EntitySelector.Minions(), EntitySelector.Self)
                )
            }

            "BG37_007" -> {
                if (first == null || second == null || body != "在本局对战中，你的英雄每受到过一点伤害，便拥有+{0}/+{1}（无论本随从在哪）。") return null
                val bonus = EnchantmentDefinition("BG37_007e", mapOf("ATK" to first, "HEALTH" to second))
                val amount = IntValue.Tag(EntitySelector.Controller, GameTags.TAVERN_HERO_DAMAGE_TAKEN.name)
                val aura = AuraDefinition(EntitySelector.Self, bonus, multiplier = amount)
                return ParsedCard(
                    tags + ("AURA" to "1"), emptyList(), emptyList(), auras = listOf(
                        AbilityDefinition(
                            "hero-damage-taken",
                            AbilityKindEnum.AURA,
                            aura = aura,
                            activeZones = setOf("PLAY", "HAND", "DECK")
                        )
                    ), syntaxParsed = true
                )
            }

            "BG37_Giant_305" -> {
                if (first == null || body != "发动（{0}）：选择酒馆中的一个随从，吞食该随从并获得其额外关键词和${if (golden) "双倍" else ""}属性值。") return null
                activate(
                    card.tavernActivationCost ?: return null,
                    listOf(Effect.ConsumeChosenTavernMinion(target, if (golden) 2 else 1)),
                    EntitySelector.TavernMinions
                )
            }

            "BG37_Giant_502" -> {
                if (first == null || second == null || body != "坚韧。发动（{0}）：使另一个恶魔获得+{1}生命值和坚韧。") return null
                tags["KEYWORD_RESILIENT"] = "1"
                activate(
                    card.tavernActivationCost ?: return null,
                    listOf(
                        Effect.Enchant(
                            target,
                            EnchantmentDefinition(card.cardId, mapOf("HEALTH" to second, "KEYWORD_RESILIENT" to 1))
                        )
                    ),
                    EntitySelector.Except(demons, EntitySelector.Self)
                )
            }

            "BG37_Giant_831" -> {
                if (first == null || body != "发动（{0}）：酒馆中的随从属性值${if (golden) "变为三倍" else "翻倍"}。") return null
                activate(
                    card.tavernActivationCost ?: return null,
                    listOf(Effect.MultiplyTavernMinionStats(if (golden) 3 else 2))
                )
            }

            "BG37_Giant_304" -> {
                if (first !in 1..3 || body != "战吼，进击：在你的下{0}次刷新中各添加${if (golden) "2个" else "一个"}恶魔饲料。") return null
                val effect = Effect.ScheduleDemonFodder(requireNotNull(first), if (golden) 2 else 1)
                abilities += ParsedAbility(
                    "battlecry",
                    AbilityDefinition("battlecry", AbilityKindEnum.BATTLECRY, program = EffectProgram(listOf(effect)))
                )
                trigger(EventKindEnum.ATTACK_DECLARED, RuleCondition.Rally, effect)
                dependencies += "BG35_150t"
            }

            "BG37_Giant_503" -> {
                if (first == null || body != "在你施放一个酒馆法术后，在你的下一次刷新中添加{0}个恶魔饲料。") return null
                trigger(
                    EventKindEnum.TAVERN_SPELL_CAST, RuleCondition.All(
                        listOf(
                            RuleCondition.EventIsTavernSpell,
                            equalValues(
                                IntValue.Tag(EntitySelector.EventSource, "CONTROLLER"),
                                IntValue.Tag(EntitySelector.Self, "CONTROLLER")
                            )
                        )
                    ), Effect.ScheduleDemonFodder(1, first)
                )
                dependencies += "BG35_150t"
            }

            "BG35_150t" -> {
                val text = if (golden) "使其获得双倍属性值" else ""
                if (body != "当本随从在酒馆中时，会将自身随机喂给一个友方恶魔${text}，并填补空位。" &&
                    body != "当本随从在酒馆中时，会将自身随机喂给一个友方恶魔${text}并填补空位。"
                ) return null
            }

            else -> return null
        }
        return ParsedCard(tags, abilities, emptyList(), dependencies = dependencies, syntaxParsed = true)
    }
}
