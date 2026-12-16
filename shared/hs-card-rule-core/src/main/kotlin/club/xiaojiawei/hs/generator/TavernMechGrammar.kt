package club.xiaojiawei.hs.generator

import club.xiaojiawei.hs.api.CardRaceEnum
import club.xiaojiawei.hs.sdk.cards.*

/**
 * 酒馆机械的圣盾、磁力和发动卡文规则
 * @author 肖嘉威
 * @date 2026/12/2 18:03
 */
internal object TavernMechGrammar {
    private val markup = Regex("""</?[bi]>|\[x]|\s+""")
    private val cards = setOf(
        "BG34_Giant_209", "BG34_175",
        "BG33_817", "BG_TTN_401", "BG37_018", "BG37_019", "BG37_173", "BG37_176",
        "BG37_178", "BG37_181", "BG37_182", "BG37_Giant_170", "BG37_Giant_171", "BG37_Giant_172", "BG37_Giant_533"
    )
    private val self = EntitySelector.Self
    private val warband = EntitySelector.Minions(SideEnum.FRIENDLY)
    private val shield = EnchantmentDefinition("divine-shield", mapOf("DIVINE_SHIELD" to 1))
    private val shielded = EntitySelector.Filtered(
        warband,
        RuleCondition.GreaterThan(IntValue.Tag(self, "DIVINE_SHIELD"), IntValue.Constant(0))
    )

    private fun contained(entity: EntitySelector, candidates: EntitySelector) = RuleCondition.All(
        listOf(
            RuleCondition.GreaterThan(IntValue.Count(entity), IntValue.Constant(0)),
            RuleCondition.LessThan(IntValue.Count(EntitySelector.Except(entity, candidates)), IntValue.Constant(1))
        )
    )

    fun parse(card: DatabaseCard): ParsedCard? {
        val id = card.cardId.removeSuffix("_G")
        if (card.cardSet != "1453" || id !in cards) return null
        val body = card.text?.replace(markup, "") ?: return null
        val tags = cardKeywordTags.values.associateWith { "0" }.toMutableMap()
        tags += card.printedMinionStates
        tags += card.scriptStats.mapValues { it.value.toString() }
        val abilities = mutableListOf<ParsedAbility>()
        val dependencies = mutableSetOf<String>()
        val golden = card.cardId.endsWith("_G")
        val multiplier = if (golden) 2 else 1
        val friendlyTarget = contained(EntitySelector.EventTarget, warband)
        fun parameter(slot: Int) = IntValue.Tag(self, "TAG_SCRIPT_DATA_NUM_$slot")
        for (slot in 0..1) if ("{$slot}" in body && parameter(slot + 1).name !in card.scriptStats) {
            val reason = "机械卡牌缺少印刷参数：${parameter(slot + 1).name}"
            return ParsedCard(
                emptyMap(), emptyList(), listOf(reason), failureStage = "lowering", catalogueIssues = listOf(reason)
            )
        }
        fun printed(slot: Int) = IntValue.Constant(card.scriptStats.getValue(parameter(slot).name))
        fun trigger(event: EventKindEnum, condition: RuleCondition, effect: Effect) {
            abilities += ParsedAbility(
                "triggered", AbilityDefinition(
                    event.name, AbilityKindEnum.TRIGGER,
                    trigger = TriggerSpec(event, condition), program = EffectProgram(listOf(effect))
                )
            )
        }

        fun castSanctify(times: IntValue): Effect {
            dependencies += "BG33_817"
            return Effect.Repeat(times, EffectProgram(listOf(Effect.CastTavernSpell("BG33_817"))))
        }
        when (id) {
            "BG34_175" -> {
                if (body != "在你磁力吸附一个随从后，使你的随从获得+{0}/+{1}。") return null
                trigger(EventKindEnum.MAGNETIZED, friendlyTarget, Effect.ModifyStats(warband, printed(1), printed(2)))
            }

            "BG34_Giant_209" -> {
                val twice = if (golden) "，触发两次" else ""
                if (body != "在你的回合结束时，对相邻的机械施放维修作业${twice}。") return null
                val repair = "BG36_624"
                dependencies += repair
                val casts = listOf(-1, 1).map { offset ->
                    val neighbor = EntitySelector.RelativePositions(self, offset..offset)
                    val mech = EntitySelector.Filtered(neighbor, RuleCondition.HasRace(self, CardRaceEnum.MECHANICAL))
                    Effect.CastTavernSpell(repair, mech)
                }
                trigger(
                    EventKindEnum.TURN_ENDED, RuleCondition.ControllerTurn(true),
                    Effect.Repeat(IntValue.Constant(multiplier), EffectProgram(casts))
                )
            }

            "BG33_817" -> {
                if (body != "使你具有圣盾的随从获得+{0}攻击力。@使你具有圣盾的随从获得+{0}/+{1}。") return null
                val buff = Effect.ModifyStats(shielded, printed(1), printed(2))
                abilities += ParsedAbility(
                    "onPlay", AbilityDefinition(
                        "play", AbilityKindEnum.PLAY,
                        program = EffectProgram(listOf(buff))
                    )
                )
            }

            "BG_TTN_401" -> {
                val attack = 3 * multiplier
                val health = 2 * multiplier
                if (body != "在本局对战中，你每召唤过一个其他星元自动机，便拥有+${attack}/+${health}（无论本随从在哪）。") return null
                val aura = AuraDefinition(
                    self, EnchantmentDefinition("BG_TTN_401e", mapOf("ATK" to attack, "HEALTH" to health)),
                    multiplier = IntValue.OtherAutomatonsSummoned
                )
                return ParsedCard(
                    tags + ("AURA" to "1"), emptyList(), emptyList(), auras = listOf(
                        AbilityDefinition(
                            "automaton",
                            AbilityKindEnum.AURA,
                            aura = aura,
                            activeZones = setOf("PLAY", "HAND", "DECK")
                        )
                    ), syntaxParsed = true
                )
            }

            "BG37_018" -> {
                val form = if (golden) "金色" else ""
                if (body != "每场战斗中，一旦你有空位，召唤一个${form}星元自动机，并使其获得本随从的额外关键词。") return null
                val token = if (golden) "BG_TTN_401_G" else "BG_TTN_401"
                dependencies += token
                for (event in listOf(
                    EventKindEnum.TAVERN_COMBAT_STARTED,
                    EventKindEnum.TAVERN_FRIENDLY_MINION_DIED,
                    EventKindEnum.SUMMONED
                ))
                    trigger(
                        event,
                        if (event == EventKindEnum.TAVERN_FRIENDLY_MINION_DIED) RuleCondition.SourceIsEventSource else RuleCondition.SourceIsEventTarget,
                        Effect.SummonPrototype(token)
                    )
            }

            "BG37_019" -> {
                if (body != "在一个友方随从失去圣盾后，使你的随从获得+{0}/+{1}。在你磁力吸附后，提升此效果。") return null
                trigger(
                    EventKindEnum.DIVINE_SHIELD_LOST,
                    friendlyTarget,
                    Effect.ModifyStats(warband, parameter(1), parameter(2))
                )
                trigger(EventKindEnum.MAGNETIZED, friendlyTarget, Effect.ImproveDisplayedTavernStats)
            }

            "BG37_173" -> {
                val twice = if (golden) "，触发两次" else ""
                if (body != "在你对本随从施放法术后，施放圣洁庇护${twice}。") return null
                trigger(
                    EventKindEnum.TAVERN_SPELL_CAST, RuleCondition.SourceIsEventTarget,
                    castSanctify(IntValue.Constant(multiplier))
                )
            }

            "BG37_176" -> {
                val gain = if (golden) "伤害量两倍" else "与伤害等量"
                if (body != "圣盾。在一个友方圣盾防止伤害后，获得${gain}的攻击力。") return null
                tags["DIVINE_SHIELD"] = "1"
                trigger(
                    EventKindEnum.DIVINE_SHIELD_PREVENTED_DAMAGE,
                    contained(EntitySelector.EventTarget, EntitySelector.Characters(SideEnum.FRIENDLY)),
                    Effect.ModifyStats(self, IntValue.Multiply(IntValue.EventAmount, IntValue.Constant(multiplier)))
                )
            }

            "BG37_178" -> {
                if (body != "在一个友方随从失去圣盾后，你的酒馆法术在本局对战中使随从额外获得+${multiplier}攻击力。") return null
                trigger(
                    EventKindEnum.DIVINE_SHIELD_LOST, friendlyTarget,
                    Effect.IncreaseTavernSpellStats(IntValue.Constant(multiplier), IntValue.Constant(0))
                )
            }

            "BG37_181" -> {
                if (body != "圣盾。在另一个友方随从失去圣盾后，获得圣盾。") return null
                tags["DIVINE_SHIELD"] = "1"
                trigger(
                    EventKindEnum.DIVINE_SHIELD_LOST, RuleCondition.All(
                        listOf(
                            friendlyTarget,
                            RuleCondition.Not(RuleCondition.SourceIsEventTarget)
                        )
                    ), Effect.Enchant(self, shield)
                )
            }

            "BG37_182" -> {
                val count = if (golden) "2" else "一"
                if (body != "嘲讽。每当本随从被攻击，使${count}个不同的友方随从获得圣盾。") return null
                tags["TAUNT"] = "1"
                trigger(
                    EventKindEnum.ATTACK_DECLARED, RuleCondition.SourceIsEventTarget,
                    Effect.Enchant(EntitySelector.Random(EntitySelector.Except(warband, self), multiplier), shield)
                )
            }

            "BG37_Giant_170" -> {
                val count = if (golden) "2" else "一"
                if (body != "当你出售本随从，获取${count}张具有本随从额外关键词和属性值的磁力卫星。") return null
                dependencies += setOf("BG31_171t", "BG34_Giant_610t")
                trigger(
                    EventKindEnum.MINION_SOLD, RuleCondition.SourceIsEventTarget,
                    Effect.Repeat(IntValue.Constant(multiplier), EffectProgram(listOf(Effect.GainSoldMinionSatellite)))
                )
            }

            "BG37_Giant_171" -> {
                val twice = if (golden) "，触发两次" else ""
                if (body != "在你的回合结束时，施放圣洁庇护${twice}。每有一个友方圣盾随从，重复一次。") return null
                val count = IntValue.Multiply(
                    IntValue.Constant(multiplier),
                    IntValue.Add(IntValue.Constant(1), IntValue.Count(shielded))
                )
                trigger(EventKindEnum.TURN_ENDED, RuleCondition.ControllerTurn(), castSanctify(count))
            }

            "BG37_Giant_172" -> {
                if (body != "战斗开始时：使相邻的随从获得圣盾。如果相邻随从已有圣盾，该圣盾多承受{0}次伤害才会破灭。") return null
                trigger(
                    EventKindEnum.TAVERN_COMBAT_STARTED,
                    RuleCondition.SourceIsEventTarget,
                    Effect.ReinforceAdjacentShields(printed(1))
                )
            }

            "BG37_Giant_533" -> {
                if (body != "发动（{0}）：发现{1}张磁力机械牌。") return null
                val discover = Effect.DiscoverTavernMinion(
                    null,
                    upToTier = true,
                    requiredKeyword = "MAGNETIC",
                    race = CardRaceEnum.MECHANICAL
                )
                abilities += ParsedAbility(
                    "activated", AbilityDefinition(
                        "activate", AbilityKindEnum.ACTIVATED,
                        program = EffectProgram(listOf(Effect.Repeat(printed(2), EffectProgram(listOf(discover)))))
                    )
                )
            }

            else -> return null
        }
        return ParsedCard(tags, abilities, emptyList(), dependencies = dependencies, syntaxParsed = true)
    }
}
