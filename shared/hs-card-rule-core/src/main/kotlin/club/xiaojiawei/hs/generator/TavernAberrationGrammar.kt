package club.xiaojiawei.hs.generator

import club.xiaojiawei.hs.api.CardRaceEnum
import club.xiaojiawei.hs.sdk.cards.*

/**
 * 酒馆畸变怪的祭献、亡语和弃牌效果
 * @author 肖嘉威
 * @date 2026/12/2 18:02
 */
internal object TavernAberrationGrammar {
    private val markup = Regex("</?[bi]>|\\s+")
    private val self = EntitySelector.Self
    private val target = EntitySelector.EventTarget
    private val chosen = EntitySelector.Chosen("card")
    private val hand = EntitySelector.InZone("HAND")
    private val allies = EntitySelector.Minions(SideEnum.FRIENDLY)
    private val sigil =
        EntitySelector.Filtered(EntitySelector.InZone("SECRET"), RuleCondition.CardIs(self, "BG_OldGod"))
    private val friendlyEvent = equalValues(IntValue.Tag(target, "CONTROLLER"), IntValue.Tag(self, "CONTROLLER"))
    private val alliedSummon =
        RuleCondition.All(listOf(friendlyEvent, RuleCondition.HasRace(target, CardRaceEnum.ABERRATION)))

    fun parse(card: DatabaseCard): ParsedCard? {
        if (card.cardSet != "1453" || card.type != "MINION" || CardRaceEnum.ABERRATION !in card.races.orEmpty()) return null
        val text = card.text?.replace(markup, "") ?: return null
        val copies = if (card.cardId.endsWith("_G")) 2 else 1
        val tags = card.scriptStats.mapValues { it.value.toString() }.toMutableMap()
        val dependencies = mutableSetOf<String>()
        val abilities = mutableListOf<ParsedAbility>()
        fun stat(slot: Int) = IntValue.Tag(self, "TAG_SCRIPT_DATA_NUM_$slot")
        fun times(value: IntValue) = IntValue.Multiply(IntValue.Constant(copies), value)
        fun death(vararg effects: Effect) {
            tags["DEATHRATTLE"] = "1"
            abilities += ParsedAbility(
                "deathrattle",
                AbilityDefinition("deathrattle", AbilityKindEnum.DEATHRATTLE, program = EffectProgram(effects.toList()))
            )
        }

        fun trigger(event: EventKindEnum, condition: RuleCondition, vararg effects: Effect) {
            tags["TRIGGER_VISUAL"] = "1"
            abilities += ParsedAbility(
                "triggered", AbilityDefinition(
                    event.name.lowercase(), AbilityKindEnum.TRIGGER,
                    trigger = TriggerSpec(event, condition), program = EffectProgram(effects.toList())
                )
            )
        }

        fun activate(targets: List<TargetSpec>, vararg effects: Effect) {
            abilities += ParsedAbility(
                "activated",
                AbilityDefinition("activate", AbilityKindEnum.ACTIVATED, targets, EffectProgram(effects.toList()))
            )
        }

        fun avenge(): RuleCondition? = card.scriptStats["TAG_SCRIPT_DATA_NUM_1"]?.takeIf { it > 0 }?.let {
            RuleCondition.LessThan(IntValue.Remainder(IntValue.EventAmount, it), IntValue.Constant(1))
        }

        fun limited(event: EventKindEnum, condition: RuleCondition, effect: Effect) {
            val charges = stat(1)
            val allowed = RuleCondition.All(listOf(condition, RuleCondition.GreaterThan(charges, IntValue.Constant(0))))
            trigger(event, allowed, Effect.SetTavernCounter(IntValue.Add(charges, IntValue.Constant(-1))), effect)
            trigger(EventKindEnum.TURN_STARTED, RuleCondition.ControllerTurn(), Effect.SetTavernCounter(stat(2)))
        }

        val attack = IntValue.Tag(self, "ATK")
        val health = IntValue.Tag(self, "HEALTH")
        when (text) {
            "每当你弃掉一张牌，使你的神明获得+{0}/+{1}并提升此效果。" ->
                trigger(EventKindEnum.DISCARDED, friendlyEvent, Effect.BuffTavernDeity(stat(1), stat(2)), Effect.ImproveDisplayedTavernStats)
            "嘲讽。复生。亡语：使你的神明获得+{0}/+{1}。" -> {
                tags["TAUNT"] = "1"
                tags["REBORN"] = "1"
                death(Effect.BuffTavernDeity(stat(1), stat(2)))
            }

            "当你出售本随从时，随机获取2张酒馆法术牌。当你施放其中一张时，弃掉另一张。@当你出售本随从时，随机获取2张酒馆法术牌。当你施放或传递其中一张时，弃掉另一张。",
            "当你出售本随从时，随机获取4张酒馆法术牌。当你施放其中两张时，弃掉另两张。@当你出售本随从时，随机获取4张酒馆法术牌。当你施放或传递其中两张时，弃掉另两张。" ->
                trigger(
                    EventKindEnum.MINION_SOLD,
                    RuleCondition.SourceIsEventTarget,
                    Effect.GainLinkedTavernSpells(2 * copies, copies)
                )

            "每当你召唤一个畸变怪，使其获得+{0}攻击力。（在本局对战中你每弃掉一张牌都会提升！）" ->
                trigger(EventKindEnum.SUMMONED, alliedSummon, Effect.BuffAfterTavernDiscards(false))

            "亡语：使你的神明获得+{0}/+{1}。（在本局对战中你每弃掉一张牌都会提升！）" ->
                death(Effect.BuffAfterTavernDiscards(true))

            "在本局对战中，你每弃掉一张牌，便拥有+{0}/+{1}（无论本随从在哪）。" -> {
                val atk = card.scriptStats["TAG_SCRIPT_DATA_NUM_1"] ?: return null
                val hp = card.scriptStats["TAG_SCRIPT_DATA_NUM_2"] ?: return null
                val number = IntValue.Add(
                    IntValue.Tag(EntitySelector.Controller, "SIM_TAVERN_DISCARDS_AT_IMPORT"),
                    IntValue.Tag(EntitySelector.Controller, "SIM_TAVERN_DISCARDS_SINCE_IMPORT")
                )
                val aura = AuraDefinition(
                    self,
                    EnchantmentDefinition("BG37_Giant_523e", mapOf("ATK" to atk, "HEALTH" to hp)),
                    multiplier = number
                )
                return ParsedCard(
                    tags + ("AURA" to "1"), emptyList(), emptyList(), auras = listOf(
                        AbilityDefinition(
                            "discarded-cards",
                            AbilityKindEnum.AURA,
                            aura = aura,
                            activeZones = setOf("PLAY", "HAND", "DECK")
                        )
                    ), syntaxParsed = true
                )
            }

            "每当你召唤一个畸变怪，使本随从和你的神明获得+{0}/+{1}。" -> trigger(
                EventKindEnum.SUMMONED, alliedSummon,
                Effect.ModifyStats(self, stat(1), stat(2)), Effect.BuffTavernDeity(stat(1), stat(2))
            )

            "每当本随从获得属性值，使你的神明获得等量属性值。", "每当本随从获得属性值，使你的神明获得双倍的属性值。" -> {
                val previous = IntValue.LastKnownTargetTag("ATK")
                val delta = IntValue.Add(IntValue.EventAmount, IntValue.Multiply(IntValue.Constant(-1), previous))
                val increased = RuleCondition.All(
                    listOf(
                        RuleCondition.SourceIsEventTarget,
                        RuleCondition.GreaterThan(IntValue.EventAmount, previous)
                    )
                )
                trigger(
                    EventKindEnum.MINION_ATTACK_CHANGED,
                    increased,
                    Effect.BuffTavernDeity(times(delta), IntValue.Constant(0))
                )
                trigger(
                    EventKindEnum.TAVERN_HEALTH_GAINED,
                    RuleCondition.SourceIsEventTarget,
                    Effect.BuffTavernDeity(IntValue.Constant(0), times(IntValue.EventAmount))
                )
            }

            "复仇（{0}）：使你的神明获得+{1}/+{2}。" -> trigger(
                EventKindEnum.TAVERN_FRIENDLY_MINION_DIED, avenge() ?: return null,
                Effect.BuffTavernDeity(stat(2), stat(3))
            )

            "亡语：使你的神明获得本随从的最大属性值。", "亡语：使你的神明获得本随从的双倍最大属性值。" ->
                death(Effect.BuffTavernDeity(times(attack), times(health)))

            "战斗开始时：获得你的神明的属性值。", "战斗开始时：获得你的神明的双倍属性值。" -> {
                val hasDeity = RuleCondition.GreaterThan(IntValue.Count(sigil), IntValue.Constant(0))
                trigger(
                    EventKindEnum.TAVERN_COMBAT_STARTED, hasDeity, Effect.ModifyStats(
                        self,
                        times(IntValue.Tag(sigil, "BACON_EVOLUTION_CARD_OVERWRITE_ATK")),
                        times(IntValue.Tag(sigil, "BACON_EVOLUTION_CARD_OVERWRITE_HEALTH"))
                    )
                )
            }

            "亡语：召唤两个1/1的触手，并使其获得本随从的攻击力。",
            "亡语：召唤四个1/1的触手，并使其获得本随从的攻击力。" -> {
                dependencies += "BGFYM_002t"
                death(*Array(2 * copies) { Effect.SummonWithAttack("BGFYM_002t", attack) })
            }

            "复仇（{0}）：对生命值最高的敌方随从造成等同于本随从攻击力的伤害。",
            "复仇（{0}）：对生命值最高的敌方随从造成等同于本随从攻击力的伤害，触发两次。" -> {
                val enemies = EntitySelector.Filtered(
                    EntitySelector.Minions(SideEnum.ENEMY),
                    RuleCondition.InPlay(self, requireAlive = true)
                )
                trigger(
                    EventKindEnum.TAVERN_FRIENDLY_MINION_DIED, avenge() ?: return null,
                    *Array(copies) { Effect.Damage(EntitySelector.HighestHealth(enemies), attack) })
            }

            "亡语：弃掉你最右边的{0}张牌以召唤一个时空扭曲复制者。",
            "亡语：弃掉你最右边的{0}张牌以召唤一个金色时空扭曲复制者。" -> {
                val required = card.scriptStats["TAG_SCRIPT_DATA_NUM_1"]?.takeIf { it > 0 } ?: return null
                val enough = RuleCondition.GreaterThan(IntValue.Count(hand), IntValue.Constant(required - 1))
                death(
                    Effect.Conditional(
                        enough,
                        EffectProgram(List(required) { Effect.Discard(EntitySelector.Edge(hand, true)) } +
                                Effect.Summon(card.cardId, position = IntValue.DeathrattleSummonPosition))))
            }

            "发动（0）：弃一张牌以及相邻的牌。每弃掉一张，获得1枚铸币。",
            "发动（0）：弃一张牌以及相邻的牌。每弃掉一张，获得2枚铸币。" ->
                activate(listOf(TargetSpec("card", hand)), Effect.DiscardHandNeighbors(chosen, copies))

            "发动（0）：弃掉你的所有手牌。每弃掉一张，使你的随从获得+{0}/+{1}。" ->
                activate(emptyList(), Effect.DiscardHandForStats(stat(1), stat(2)))

            "发动（{0}）：随机获取{1}张酒馆法术牌，在你施放其中一个后，弃掉其余的。@发动（{0}）：随机获取{1}张酒馆法术牌，在你施放或传递其中一个后，弃掉其余的。",
            "发动（{0}）：随机获取{1}张酒馆法术牌，在你施放其中两个后，弃掉其余的。@发动（{0}）：随机获取{1}张酒馆法术牌，在你施放或传递其中两个后，弃掉其余的。" -> {
                val count = card.scriptStats["TAG_SCRIPT_DATA_NUM_2"]?.takeIf { it > copies } ?: return null
                activate(emptyList(), Effect.GainLinkedTavernSpells(count, copies))
            }

            "复生。发动（{0}）：弃掉一张牌，使你最左边的畸变怪获得直到下回合的复生。",
            "复生。发动（{0}）：弃掉一张牌，使你最左边的2个畸变怪获得直到下回合的复生。",
            "复生。发动（{0}）：弃掉一张牌，使你最左边的畸变怪获得复生。",
            "复生。发动（{0}）：弃掉一张牌，使你最左边的2个畸变怪获得复生。" -> {
                tags["REBORN"] = "1"
                val duration =
                    if ("直到下回合" in text) EffectDurationEnum.UNTIL_NEXT_RECRUIT else EffectDurationEnum.PERMANENT
                activate(
                    listOf(TargetSpec("card", hand)),
                    Effect.Discard(chosen),
                    Effect.RebornLeftmostAberrations(copies, duration)
                )
            }

            "每当你弃掉一张随从牌，获得其额外关键词和属性值。", "每当你弃掉一张随从牌，获得其额外关键词和双倍属性值。" ->
                trigger(
                    EventKindEnum.DISCARDED,
                    RuleCondition.All(listOf(friendlyEvent, RuleCondition.HasTag(target, "CARDTYPE", "MINION"))),
                    Effect.GainDiscardedStatsAndKeywords(copies)
                )

            "在你弃掉一张牌后，获取一张该牌的复制。（每回合限{1}次。）@在你弃掉一张牌后，获取一张该牌的复制。（还剩{0}次！）" ->
                limited(EventKindEnum.DISCARDED, friendlyEvent, Effect.CopyDiscardedCardToHand)

            "如果你弃掉本牌，使你的随从和神明获得+{0}/+{1}。提升此后成长软泥怪的效果。（无法三连。）" -> {
                abilities += ParsedAbility(
                    "triggered", AbilityDefinition(
                        "discarded", AbilityKindEnum.TRIGGER,
                        trigger = TriggerSpec(EventKindEnum.DISCARDED, RuleCondition.SourceIsEventTarget),
                        program = EffectProgram(listOf(Effect.GrowOoze)), activeZones = setOf("HAND")
                    )
                )
            }

            "战吼，亡语：获取一张成长软泥怪。", "战吼，亡语：获取2张成长软泥怪。" -> {
                dependencies += "BG36_305"
                tags["BATTLECRY"] = "1"
                val add = Effect.AddToHand("BG36_305", copies)
                abilities += ParsedAbility(
                    "battlecry",
                    AbilityDefinition("battlecry", AbilityKindEnum.BATTLECRY, program = EffectProgram(listOf(add)))
                )
                death(add)
            }

            "进击：获取一张成长软泥怪。", "进击：获取2张成长软泥怪。" -> {
                dependencies += "BG36_305"
                tags["BACON_RALLY"] = "1"
                trigger(EventKindEnum.ATTACK_DECLARED, RuleCondition.Rally, Effect.AddToHand("BG36_305", copies))
            }

            "在你对本随从施放法术后，获取一张成长软泥怪。（每回合限{1}次。）@在你对本随从施放法术后，获取一张成长软泥怪。（还剩{0}次！）",
            "在你对本随从施放法术后，获取2张成长软泥怪。（每回合限{1}次。）@在你对本随从施放法术后，获取2张成长软泥怪。（还剩{0}次！）" -> {
                dependencies += "BG36_305"
                val caster = equalValues(
                    IntValue.Tag(EntitySelector.EventSource, "CONTROLLER"),
                    IntValue.Tag(self, "CONTROLLER")
                )
                limited(
                    EventKindEnum.TAVERN_SPELL_CAST,
                    RuleCondition.All(listOf(RuleCondition.SourceIsEventTarget, caster)),
                    Effect.AddToHand("BG36_305", copies)
                )
            }

            else -> return null
        }
        return ParsedCard(tags, abilities, emptyList(), dependencies = dependencies, syntaxParsed = true)
    }
}
