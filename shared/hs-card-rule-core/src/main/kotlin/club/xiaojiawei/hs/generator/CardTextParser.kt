package club.xiaojiawei.hs.generator

import club.xiaojiawei.hs.api.CardRaceEnum
import club.xiaojiawei.hs.sdk.cards.*

/**
 * 卡牌描述语法树到插件规则的转换
 * @author 肖嘉威
 * @date 2026/11/5 22:15
 */
internal object CardTextParser {
    private val sizeKeyword = Regex("微缩|微型|扩大|大型")
    private val sizeHeading = Regex("""^\s*(?:\[x]\s*)?(?:(?:<b>(?:${sizeKeyword.pattern})</b>|(?:${sizeKeyword.pattern})(?=[\s，。]|$))[\s，。]*)+""")

    val types = setOf("MINION", "SPELL", "BATTLEGROUND_SPELL", "BATTLEGROUND_TRINKET", "WEAPON", "HERO_POWER", "LOCATION")
    fun supportsType(cardId: String?, type: String?) = type in types || type == "ENCHANTMENT" && cardId == "BG37_009e"
    fun parse(card: DatabaseCard, catalogue: CardReferenceCatalog = CardReferenceCatalog(emptyList())): ParsedCard {
        CatalogueIssue.fromDescription(card.cardId, card.name, card.type, card.text)?.let { issue ->
            return ParsedCard(emptyMap(), emptyList(), issue.reasons, failureStage = "input", catalogueIssues = issue.reasons)
        }
        if (!supportsType(card.cardId, card.type)) return ParsedCard(emptyMap(), emptyList(), listOf("未支持的卡牌类型：${card.type}"), failureStage = "input")
        if (card.type == "MINION" && card.cardSet == "1453" && card.text.orEmpty().endsWith("可以与任意元素三连。")) {
            val intrinsic = parse(card.copy(text = card.text.orEmpty().removeSuffix("可以与任意元素三连。")), catalogue)
            return intrinsic.copy(tags = intrinsic.tags + ("3062" to "18"))
        }
        DarkmoonPrizeGrammar.parse(card, catalogue)?.let { return it }
        TimewarpedDiscoverGrammar.parse(card, catalogue)?.let { return it }
        TavernWarbandGrammar.parse(card, catalogue)?.let { return it }
        TavernUndeadGrammar.parse(card, catalogue)?.let { return it }
        TavernDeityGrammar.parse(card, catalogue)?.let { return it }
        TavernSpecialSpellGrammar.parse(card, catalogue)?.let { return it }
        TavernAberrationGrammar.parse(card)?.let { return it }
        TavernMechGrammar.parse(card)?.let { return it }
        TavernElementalGrammar.parse(card, catalogue)?.let { return it }
        TavernMissionGrammar.parse(card, catalogue)?.let { return it }
        TavernDragonGrammar.parse(card, catalogue)?.let { return it }
        TavernBeastMurlocGrammar.parse(card, catalogue)?.let { return it }
        TavernQuilboarGrammar.parse(card, catalogue)?.let { return it }
        TavernDemonGrammar.parse(card)?.let { return it }
        TavernTradeGrammar.parse(card)?.let { return it }
        TavernPowerGrammar.parse(card, catalogue)?.let { return it }
        TavernDragonDiscountGrammar.parse(card, catalogue)?.let { return it }
        if (card.cardId == "BG34_HERO_002p" && card.type == "HERO_POWER" && card.cardSet == "1453" &&
            card.text == "你只需2个复制即可将随从变为金色。使用金色随从不会获取三连奖励，改为获取酒馆币。") {
            val coin = "BG28_810"
            if (catalogue.cardById(coin) == null) {
                val reason = "双倍速缺少酒馆币卡牌定义"
                return ParsedCard(emptyMap(), emptyList(), listOf(reason), failureStage = "lowering", catalogueIssues = listOf(reason))
            }
            return ParsedCard(mapOf("BACON_DOUBLES" to "1"),
                emptyList(), emptyList(), dependencies = setOf(coin), syntaxParsed = true)
        }
        val forms = if (card.type == "MINION" && card.cardSet != "1453") sizeHeading.find(card.text.orEmpty()) else null
        val tokens = abilityTokens(card).dropWhile { forms != null && it.kind != TokenKindEnum.EOF && it.offset <= forms.range.last }
        val syntax = try {
            val type = if (card.type == "BATTLEGROUND_SPELL") "SPELL" else card.type
            mercenaryDeathrattle(card, tokens) ?: SpellCountGrammar.parse(card, tokens) ?: spellStatVariant(card, tokens) ?:
                CardTextGrammar(tokens, type, battlegrounds = card.type == "BATTLEGROUND_SPELL" || card.cardSet == "1453").parse()
        } catch (failure: CardSyntaxException) {
            val token = failure.token
            val context = card.text.orEmpty().drop(token.offset).take(32)
            return ParsedCard(emptyMap(), emptyList(), listOf(
                "位置 ${token.offset}，词元 ${token.kind}“${token.text}”：${failure.message}；后文：$context"), failureStage = "syntax")
        }
        val tags = linkedMapOf<String, String>().apply {
            if (card.cardId == "BG20_GEM") card.dbfId?.let { put("DBF_ID", it.toString()) }
            cardKeywordTags.values.forEach { put(it, "0") }
            put("COMBO", "0")
            put("OUTCAST", "0")
            if (card.type == "MINION") put("CLEAVE", "0")
            putAll(card.printedMinionStates)
        }
        val reasons = mutableListOf<String>()
        val catalogueIssues = linkedSetOf<String>()
        fun catalogueIssue(reason: String) {
            reasons += reason
            catalogueIssues += reason
        }
        fun registerScriptValue(value: IntValue?) {
            if (value !is IntValue.Tag || value.target != EntitySelector.Self) return
            val printed = card.scriptStats[value.name]
            if (printed == null) catalogueIssue("酒馆属性参数缺少印刷数值：${value.name}")
            else tags[value.name] = printed.toString()
        }
        if (syntax.allMinionTypes && CardRaceEnum.ALL !in card.races.orEmpty()) {
            catalogueIssue("全部随从类型需要卡库确认 ALL 种族")
        }
        syntax.overload?.let { tags["OVERLOAD"] = it.toString() }
        syntax.sellValue?.let { tags["BACON_SELL_VALUE"] = it.toString() }
        syntax.heroPowerUsesPerTurn?.let { tags["HERO_POWER_USES_PER_TURN"] = it.toString() }
        val dependencies = linkedSetOf<String>()
        if (forms != null) for (keyword in sizeKeyword.findAll(forms.value).map { it.value }) {
            val giant = keyword == "扩大" || keyword == "大型"
            if (keyword == "微型" || keyword == "大型") {
                tags[if (giant) "GIGANTIC" else "MINI"] = "1"
                continue
            }
            val size = if (giant) 8 else 1
            val marker = if (giant) "大型" else "微型"
            val form = card.relatedCardIds.mapNotNull(catalogue::cardById).singleOrNull {
                it.type == "MINION" && it.name == card.name && it.cost == size && it.attack == size && it.health == size &&
                    sizeHeading.find(it.text.orEmpty())?.value?.contains(marker) == true
            }
            if (form == null) catalogueIssue("$keyword 缺少唯一的 $size/$size 关联随从") else {
                dependencies += form.cardId
                tags[if (giant) "GIGANTIFY" else "MINIATURIZE"] = "1"
                tags[if (giant) "GIGANTIC_CARD_ID" else "MINI_CARD_ID"] = form.cardId
            }
        }
        val spellcraftAbilities = syntax.spellcraftBody?.let { body ->
            val upgradesTier = body.takeLast(tierUpgradeSuffix.size) == tierUpgradeSuffix && ("等级" to "@") in body.zipWithNext()
            val spellBody = if (upgradesTier) body.dropLast(tierUpgradeSuffix.size) else body
            val spell = card.spellcraft?.let(catalogue::cardById)
            if (spell == null || spell.type != "SPELL" || spell.cardSet != "1453" || spell.spellSchool != 10) {
                catalogueIssue("缺少唯一的塑造法术关联卡牌")
                emptyList()
            } else if (!matchesSpellcraftBody(spellBody, spell, card.name)) {
                reasons += "塑造法术来源与关联法术的描述存在差异"
                emptyList()
            } else {
                dependencies += spell.cardId
                val program = EffectProgram(listOf(Effect.GainSpellcraft(spell.cardId, upgradesTier)))
                buildList {
                    add(ParsedAbility("onPlay", AbilityDefinition("spellcraft-play", AbilityKindEnum.PLAY, program = program)))
                    add(ParsedAbility("triggered", AbilityDefinition("spellcraft-start", AbilityKindEnum.TRIGGER, program = program,
                        trigger = TriggerSpec(EventKindEnum.TURN_STARTED, RuleCondition.ControllerTurn()))))
                    if (upgradesTier) {
                        registerScriptValue(IntValue.Tag(EntitySelector.Self, "TAG_SCRIPT_DATA_NUM_1"))
                        if ("END_OF_TURN_TRIGGER" !in card.printedTavernAbilities || (card.scriptStats["TAG_SCRIPT_DATA_NUM_1"] ?: 0) < 1)
                            catalogueIssue("逐回合提升的塑造法术需要来源的初始等级和回合结束触发标签")
                        add(ParsedAbility("triggered", AbilityDefinition("spellcraft-upgrade", AbilityKindEnum.TRIGGER,
                            program = EffectProgram(listOf(Effect.UpgradeSpellcraftTier)),
                            trigger = TriggerSpec(EventKindEnum.TURN_ENDED, RuleCondition.ControllerTurn()))))
                    }
                }
            }
        }.orEmpty()
        fun reference(spec: CardReferenceSpec): String? {
            val candidates = catalogue.candidates(spec, card.cardId)
            val name = spec.name
            if (candidates.size != 1) {
                val reason = if (candidates.isEmpty()) "已解析卡牌引用“$name”，数据库没有符合属性的卡牌"
                else "卡牌引用“$name”存在多个候选：${candidates.joinToString { it.cardId }}"
                if (candidates.isNotEmpty() || spec.requiresRelatedCard || spec.dormantTurns != null) catalogueIssue(
                    reason
                ) else reasons += reason
                return null
            }
            return candidates.single().cardId.also { dependencies += it }
        }
        fun generatedReference(spec: CardReferenceSpec, candidates: List<DatabaseCard>, destination: String): String? {
            if (candidates.size != 1) {
                val name = spec.bloodGemKeyword?.let { "${spec.name}（赋予野猪人$it）" } ?: spec.name
                val reason = if (candidates.isEmpty()) "${destination}引用“$name”缺少与来源兼容的明确卡牌"
                    else "${destination}引用“$name”存在多个候选：${candidates.joinToString { it.cardId }}"
                if (candidates.isNotEmpty() || spec.requiresRelatedCard || spec.bloodGemKeyword != null || spec.printedAbility != null)
                    catalogueIssue(reason) else reasons += reason
                return null
            }
            return candidates.single().cardId.also { dependencies += it }
        }
        var twinspellCopy: String? = null
        val corrupt = syntax.corruptUpgrade?.let { upgrade ->
            val form = card.relatedCardIds.mapNotNull(catalogue::cardById).singleOrNull { upgrade.matches(card, syntax, it) }
            if (form == null) {
                catalogueIssue("腐蚀缺少与费用、属性和关键字声明一致的唯一关联形态")
                null
            } else {
                dependencies += form.cardId
                tags["CORRUPT"] = "1"
                val condition = RuleCondition.All(listOf(RuleCondition.ControllerTurn(),
                    RuleCondition.GreaterThan(IntValue.Tag(EntitySelector.EventSource, "COST"), IntValue.Tag(EntitySelector.Self, "COST"))))
                ParsedAbility("triggered", AbilityDefinition("corrupt", AbilityKindEnum.TRIGGER,
                    program = EffectProgram(listOf(Effect.Corrupt(form.cardId))),
                    trigger = TriggerSpec(EventKindEnum.CARD_RESOLVED, condition, sourcePolicy = TriggerSourcePolicyEnum.REQUIRE_ACTIVE),
                    activeZones = setOf("HAND")))
            }
        }
        fun lackeyPool(): List<String>? {
            val pool = catalogue.lackeys()
            if (pool == null) {
                catalogueIssue("跟班池缺少完整的七张随从定义")
                return null
            }
            return pool.map { it.cardId }.also { dependencies += it }
        }
        fun gainFromHandPool(ids: List<String>, count: IntValue): List<Effect> {
            val roll = Effect.RandomChoice(ids.map { id ->
                WeightedProgram(1.0, EffectProgram(listOf(Effect.AddToHand(id))))
            })
            val room = RuleCondition.LessThan(IntValue.Count(EntitySelector.InZone("HAND", SideEnum.FRIENDLY)),
                IntValue.Tag(EntitySelector.Controller, "MAXHANDSIZE"))
            val gain = Effect.Conditional(room, EffectProgram(listOf(roll)))
            return listOf(if (count == IntValue.Constant(1)) gain else Effect.Repeat(count, EffectProgram(listOf(gain))))
        }
        val dormancy = syntax.keywords["休眠"]?.let { turns ->
            tags["DORMANT_FOR_TURNS"] = turns.toString()
            ParsedAbility("triggered", AbilityDefinition("dormant-countdown", AbilityKindEnum.TRIGGER,
                program = EffectProgram(listOf(Effect.AdvanceDormancy)),
                trigger = TriggerSpec(EventKindEnum.TURN_STARTED, RuleCondition.All(listOf(
                    RuleCondition.ControllerTurn(), RuleCondition.HasTag(EntitySelector.Self, "DORMANT", "1"))))))
        }
        for ((name, amount) in syntax.keywords) {
            if (name == "休眠") continue
            if (name == "双生法术") {
                if (card.type != "SPELL" || card.cardSet == "1453") {
                    reasons += "双生法术需要构筑法术来源"
                } else {
                    val copies = catalogue.twinspellCopies(card)
                    twinspellCopy = copies.singleOrNull()?.cardId
                    if (twinspellCopy == null) {
                        catalogueIssue(if (copies.isEmpty()) "双生法术缺少对应的印刷副本"
                            else "双生法术印刷副本存在多个候选：${copies.joinToString { it.cardId }}")
                    } else dependencies += twinspellCopy
                }
                continue
            }
            val tag = if (name == "可交易") "TRADEABLE" else printedCardKeywordTags[name]
            if (tag == null) reasons += "已解析关键字“$name”，SDK 缺少对应结算机制"
            else if (tag == "ECHO" && card.type !in setOf("MINION", "SPELL", "WEAPON")) reasons += "回响需要从手牌打出的卡牌"
            else if (tag == "REBORN" && card.type != "MINION") reasons += "复生需要随从来源"
            else if (tag == "MAGNETIC" && card.type != "MINION") reasons += "磁力需要随从来源"
            else tags[tag] = amount.toString()
            if (tag == "TRADEABLE") card.deckActionCost?.let { tags["DECK_ACTION_COST"] = it.toString() }
        }
        val abilities = syntax.abilities.mapIndexed { index, ability ->
            if (ability.kind == "combo") {
                tags["COMBO"] = "1"
            }
            if (ability.kind == "finale") tags["FINALE"] = "1"
            if (ability.kind == "outcast") tags["OUTCAST"] = "1"
            if (ability.kind == "battlecry") tags["BATTLECRY"] = "1"
            if (ability.kind == "deathrattle") tags["DEATHRATTLE"] = "1"
            ability.consumedKeyword?.let { tags[it] = "1" }
            if (ability.effects.any { it is EffectSyntax.ReturnToHand && it.target.type == TargetTypeEnum.SELF }) {
                tags.putIfAbsent("DORMANT", "0")
                tags.putIfAbsent("UNTOUCHABLE", "0")
            }
            val selections = linkedMapOf<TargetSyntax, TargetSpec>()
            val recruitsSelfFromDeck = ability.effects.singleOrNull() == EffectSyntax.RecruitSelfFromDeck
            var grantedAbility = 0
            var grantedDepth = 0
            fun damageKind() = when {
                grantedDepth != 0 -> DamageKindEnum.ABILITY
                card.type == "SPELL" -> DamageKindEnum.SPELL
                card.type == "HERO_POWER" && ability.kind == "activated" && card.cardSet != "1453" -> DamageKindEnum.HERO_POWER
                else -> DamageKindEnum.ABILITY
            }
            var enchantment = 0
            var choice = 0
            var binding = 0
            val memory = mutableMapOf<String, Int>()
            var presenceConditionDepth = 0
            var turnConditionDepth = 0
            val boundTargets = mutableMapOf<TargetSyntax, EntitySelector>()
            fun target(value: TargetSyntax, enchantment: Boolean = false): EntitySelector {
                val bound = boundTargets[value]
                var source = bound ?: selector(value)
                fun inZone(selector: EntitySelector) = EntitySelector.Filtered(
                    selector, RuleCondition.HasTag(EntitySelector.Self, "ZONE", value.zones.single())
                )
                if (enchantment && (bound != null || value.type in receivedHandCardTargets)) source = inZone(source)
                if (enchantment && value.type == TargetTypeEnum.EVENT_TARGET &&
                    (ability.event == "CARD_RESOLVED" ||
                            ability.event == "DAMAGED" && ability.condition == RuleCondition.SourceIsEventSource)
                ) {
                    source = EntitySelector.Filtered(source, RuleCondition.InPlay(EntitySelector.Self))
                }
                value.excludedCardName?.let { name ->
                    val character = value.type == TargetTypeEnum.CHARACTER && name == "伊瑟拉"
                    val ids = if (character) catalogue.yseraMinionIds else catalogue.tavernMinionIdsNamed(name)
                    if (ids.isEmpty()) catalogueIssue(if (character) "卡库缺少伊瑟拉随从的印刷身份标签" else "卡库缺少目标排除的酒馆随从：$name")
                    val candidate = if (character) EntitySelector.Filtered(
                        EntitySelector.Self,
                        RuleCondition.HasTag(EntitySelector.Self, "CARDTYPE", "MINION")
                    ) else EntitySelector.Self
                    for (id in ids) source = EntitySelector.Filtered(
                        source,
                        RuleCondition.Not(RuleCondition.CardIs(candidate, id))
                    )
                }
                if (value.mode != TargetModeEnum.CHOSEN) return source
                selections.getOrPut(value) {
                    TargetSpec("target", source, optionalWhenNoCandidates = ability.kind == "battlecry" || ability.kind == "combo" && card.type != "SPELL" ||
                        ability.kind in setOf("outcast", "finale") && card.type == "MINION")
                }
                val chosen = EntitySelector.Chosen("target")
                return if (enchantment && ability.effects.any { it is EffectSyntax.Damage && it.target == value })
                    inZone(chosen) else chosen
            }

            fun amount(value: AmountSyntax): IntValue = when (value) {
                AmountSyntax.FriendlyHandSize -> IntValue.Count(EntitySelector.InZone("HAND", SideEnum.FRIENDLY))
                AmountSyntax.SpentMana -> IntValue.SpentMana
                AmountSyntax.EventAmount -> IntValue.EventAmount
                is AmountSyntax.Constant -> IntValue.Constant(value.value)
                is AmountSyntax.Attribute -> IntValue.Tag(target(value.target), value.name)
                is AmountSyntax.CurrentHealth -> {
                    val recipient = target(value.target)
                    IntValue.Add(
                        IntValue.Tag(recipient, "HEALTH"),
                        IntValue.Multiply(IntValue.Constant(-1), IntValue.Tag(recipient, "DAMAGE"))
                    )
                }

                is AmountSyntax.Multiply -> IntValue.Multiply(amount(value.left), amount(value.right))
            }

            fun enchantTargets(
                recipient: TargetSyntax,
                stats: Map<String, Int>,
                duration: EffectDurationEnum,
                requiredMissingTag: String? = null,
            ): List<Effect> {
                return recipient.zones.map { zone ->
                    val candidates = target(recipient.copy(zones = setOf(zone)), enchantment = true)
                    val targets = if (requiredMissingTag == null) candidates else EntitySelector.Filtered(
                        candidates,
                        RuleCondition.Not(RuleCondition.HasTag(EntitySelector.Self, requiredMissingTag, "1"))
                    )
                    val definition = EnchantmentDefinition("text-$index-${enchantment++}", stats, duration = duration)
                    Effect.Enchant(targets, definition)
                }
            }

            fun effects(values: List<EffectSyntax>, duration: EffectDurationEnum = EffectDurationEnum.PERMANENT): List<Effect> = values.flatMap { effect ->
                when (effect) {
                    is EffectSyntax.NextCardCost -> listOf(Effect.NextCardCost(effect.filter, effect.adjustment, effect.uses, effect.temporary))
                    is EffectSyntax.PermanentTavernGain -> effects(effect.effects, EffectDurationEnum.THROUGH_TAVERN_COMBAT)
                    is EffectSyntax.UntilNextRecruit -> effects(effect.effects, EffectDurationEnum.UNTIL_NEXT_RECRUIT)
                    is EffectSyntax.Damage -> {
                        val victim = effect.target
                        val simultaneous = victim.mode != TargetModeEnum.CHOSEN && victim.type != TargetTypeEnum.SELF &&
                                (victim.type != TargetTypeEnum.HERO || victim.side == TextSideEnum.ANY && victim.mode == TargetModeEnum.ALL)
                        val kind = if (effect.fixed) DamageKindEnum.ABILITY else damageKind()
                        listOf(Effect.Damage(target(victim), amount(effect.amount), kind, simultaneous))
                    }

                    is EffectSyntax.DamageRange -> {
                        listOf(Effect.DamageRange(target(effect.target), effect.minimum, effect.maximum, damageKind()))
                    }
                    is EffectSyntax.DamageWithHero -> {
                        val hit = effect.hit
                        val kind = if (hit.fixed) DamageKindEnum.ABILITY else damageKind()
                        val value = amount(hit.amount)
                        listOf(Effect.DamageBatch(listOf(
                            Effect.Damage(target(hit.target), value, kind),
                            Effect.Damage(target(TargetSyntax(TargetTypeEnum.HERO, effect.hero)), value, kind)
                        )))
                    }

                    is EffectSyntax.DamageWithAdjacent -> {
                        val center = target(effect.center)
                        val kind = damageKind()
                        listOf(Effect.DamageBatch(listOf(
                            Effect.Damage(center, amount(effect.amount), kind),
                            Effect.Damage(EntitySelector.Adjacent(center), amount(effect.adjacentAmount), kind)
                        )))
                    }

                    is EffectSyntax.DamageIfPresent -> {
                        val replacement = effect.base.copy(amount = AmountSyntax.Constant(effect.replacement))
                        listOf(
                            Effect.Conditional(
                                presenceCondition(effect.presence),
                                EffectProgram(effects(listOf(replacement))),
                                EffectProgram(effects(listOf(effect.base)))
                            )
                        )
                    }

                    is EffectSyntax.SplitDamage -> {
                        val candidates = selector(effect.targets)
                        val total = amount(effect.amount)
                        if (damageKind() == DamageKindEnum.SPELL) listOf(Effect.Compute(SplitSpellDamage(total, candidates)))
                        else {
                            val hit = Effect.Damage(EntitySelector.Random(candidates), 1, DamageKindEnum.ABILITY)
                            val count = if (damageKind() == DamageKindEnum.HERO_POWER)
                                total + IntValue.Tag(EntitySelector.Controller, "CURRENT_HEROPOWER_DAMAGE_BONUS") else total
                            listOf(Effect.Repeat(count, EffectProgram(listOf(hit))))
                        }
                    }

                    is EffectSyntax.Heal -> listOf(Effect.Heal(target(effect.target), amount(effect.amount)))
                    is EffectSyntax.HealFully -> listOf(Effect.HealFully(target(effect.target)))
                    EffectSyntax.RewindHeroDamage -> listOf(Effect.RewindHeroDamage)
                    is EffectSyntax.Draw -> {
                        val after = if (effect.afterDraw.isEmpty()) EffectProgram.EMPTY else EffectProgram(effects(effect.afterDraw))
                        listOf(Effect.Draw(effect.count, SideEnum.valueOf(effect.side.name), after))
                    }
                    EffectSyntax.DrawToOpponentHandSize -> {
                        val hand = IntValue.Count(EntitySelector.InZone("HAND", SideEnum.FRIENDLY))
                        val opponentHand = IntValue.Count(EntitySelector.InZone("HAND", SideEnum.ENEMY))
                        val missing = IntValue.Add(opponentHand, IntValue.Multiply(IntValue.Constant(-1), hand))
                        val draws = Effect.Repeat(missing, EffectProgram(listOf(Effect.Draw())))
                        listOf(
                            Effect.Conditional(
                                RuleCondition.GreaterThan(opponentHand, hand),
                                EffectProgram(listOf(draws))
                            )
                        )
                    }
                    is EffectSyntax.GainLackeys -> lackeyPool()?.let { gainFromHandPool(it, effect.count) }.orEmpty()
                    is EffectSyntax.GainRandomCard -> {
                        val gain = Effect.GainRandomCard(effect.cardType, effect.cardClass, effect.school, effect.race, effect.cost,
                            effect.legendary, EffectProgram(effects(effect.afterGain)))
                        listOf(if (effect.count == 1) gain else Effect.Repeat(IntValue.Constant(effect.count), EffectProgram(listOf(gain))))
                    }
                    is EffectSyntax.DrawFiltered -> {
                        listOf(Effect.DrawFiltered(drawCondition(effect.condition), SideEnum.valueOf(effect.side.name),
                            EffectProgram(effects(effect.afterDraw)), effect.discover, effect.costRank, SideEnum.valueOf(effect.deckSide.name)))
                    }

                    is EffectSyntax.DiscoverDeckCopy -> listOf(Effect.DiscoverDeckCopy(drawCondition(effect.condition)))

                    is EffectSyntax.Armor -> listOf(Effect.GainArmor(target(effect.target), amount(effect.amount)))
                    is EffectSyntax.SetArmor -> listOf(Effect.SetArmor(effect.amount, SideEnum.valueOf(effect.side.name)))
                    is EffectSyntax.ArmorForKills -> listOf(Effect.ArmorForKills(target(effect.targets), effect.damage?.let(::amount), effect.armorPerMinion))
                    is EffectSyntax.SpendArmorForDamage -> listOf(Effect.SpendArmorForDamage(target(effect.target), effect.armorCost, effect.damagePerArmor))
                    is EffectSyntax.ConvertHealthToArmor -> listOf(Effect.ConvertHealthToArmor(effect.healthToKeep, effect.maximumAmount))
                    is EffectSyntax.RefreshTavern -> listOf(Effect.RefreshTavern(effect.extraSpells, effect.discount))
                    is EffectSyntax.GainFreeRefreshes -> {
                        registerScriptValue(effect.count)
                        listOf(Effect.GainFreeRefreshes(effect.count))
                    }
                    is EffectSyntax.GainGold -> {
                        registerScriptValue(effect.amount)
                        listOf(Effect.GainGold(effect.amount, effect.afterRecruits))
                    }
                    is EffectSyntax.RaiseTavernGoldCap -> {
                        registerScriptValue(effect.amount)
                        listOf(Effect.RaiseTavernGoldCap(effect.amount))
                    }
                    is EffectSyntax.IncreaseTavernMinionStats -> {
                        registerScriptValue(effect.attack)
                        registerScriptValue(effect.health)
                        listOf(Effect.IncreaseTavernMinionStats(effect.race, effect.attack, effect.health))
                    }
                    is EffectSyntax.IncreaseTavernSpellStats -> {
                        registerScriptValue(effect.attack)
                        registerScriptValue(effect.health)
                        listOf(Effect.IncreaseTavernSpellStats(effect.attack, effect.health))
                    }
                    is EffectSyntax.IncreaseBloodGems -> {
                        registerScriptValue(effect.attack)
                        registerScriptValue(effect.health)
                        listOf(Effect.IncreaseBloodGems(effect.attack, effect.health))
                    }
                    is EffectSyntax.PlayBloodGems -> {
                        registerScriptValue(effect.count)
                        listOf(Effect.PlayBloodGems(target(effect.target), effect.count))
                    }
                    is EffectSyntax.AttackBuff -> listOf(Effect.ModifyStats(target(effect.target), attack = amount(effect.amount)))
                    is EffectSyntax.TemporaryMana -> listOf(
                        Effect.GainTemporaryMana(
                            effect.amount,
                            SideEnum.valueOf(effect.side.name)
                        )
                    )

                    is EffectSyntax.GainMana -> {
                        listOf(Effect.GainMana(effect.amount, effect.empty, SideEnum.valueOf(effect.side.name)))
                    }

                    is EffectSyntax.RefreshMana -> {
                        listOf(
                            Effect.RefreshMana(
                                effect.amount?.let(IntValue::Constant),
                                SideEnum.valueOf(effect.side.name)
                            )
                        )
                    }

                    is EffectSyntax.DestroyAndReplaceMinion -> listOf(Effect.DestroyAndReplaceMinion(target(effect.target), effect.count))
                    is EffectSyntax.Destroy -> {
                        val group = target(effect.target)
                        val victims = if (effect.condition == RuleCondition.Always) group else EntitySelector.Filtered(group, effect.condition)
                        listOf(Effect.Destroy(victims, simultaneous = true))
                    }
                    is EffectSyntax.DiscardRandom -> {
                        val cards = EntitySelector.Random(target(effect.cards))
                        val discard = Effect.Discard(cards)
                        if (effect.summonAtCost) {
                            val key = "discarded-card-${binding++}"
                            val bound = EntitySelector.Chosen(key)
                            memory[key] = 0
                            val resolve = EffectProgram(
                                listOf(
                                    Effect.SetMemory(key, IntValue.Tag(bound, "COST")),
                                    Effect.Discard(bound),
                                    Effect.SummonRandomMinion(costValue = IntValue.Memory(key))
                                )
                            )
                            val hasCard = RuleCondition.GreaterThan(IntValue.Count(bound), IntValue.Constant(0))
                            listOf(
                                Effect.BindTargets(
                                    key,
                                    cards,
                                    EffectProgram(listOf(Effect.Conditional(hasCard, resolve)))
                                )
                            )
                        } else if (effect.count == 1) listOf(discard)
                        else listOf(Effect.Repeat(IntValue.Constant(effect.count), EffectProgram(listOf(discard))))
                    }
                    is EffectSyntax.DestroyWeapon -> listOf(Effect.DestroyWeapon(target(effect.target), effect.reward))
                    is EffectSyntax.LoseDurability -> listOf(Effect.LoseWeaponDurability(target(effect.target), effect.amount))
                    is EffectSyntax.CopyLastTavernSpell -> {
                        registerScriptValue(effect.count)
                        listOf(Effect.CopyLastTavernSpell(effect.count))
                    }
                    is EffectSyntax.GainStatsPerTarget -> {
                        val count = IntValue.Count(target(effect.targets))
                        fun total(perTarget: Int?) = when (perTarget) {
                            null -> null
                            1 -> count
                            else -> IntValue.Multiply(count, IntValue.Constant(perTarget))
                        }
                        val source = EntitySelector.Conditional(RuleCondition.GreaterThan(count, IntValue.Constant(0)), EntitySelector.Self)
                        listOf(Effect.ModifyStats(source, total(effect.attack), total(effect.health)))
                    }
                    is EffectSyntax.RepeatPerTarget -> listOf(
                        Effect.Repeat(
                            IntValue.Count(target(effect.targets)),
                            EffectProgram(effects(listOf(effect.effect)))
                        )
                    )

                    is EffectSyntax.DestroyExceptRandom -> {
                        val candidates = selector(effect.targets)
                        listOf(
                            Effect.Destroy(
                                EntitySelector.Except(candidates, EntitySelector.Random(candidates)),
                                simultaneous = true
                            )
                        )
                    }

                    is EffectSyntax.TakeControl -> listOf(
                        Effect.ChangeController(
                            target(effect.target),
                            SideEnum.valueOf(effect.recipient.name)
                        )
                    )

                    is EffectSyntax.ForcedAttacks -> listOf(
                        Effect.ForcedAttackSequence(
                            target(effect.attacker),
                            target(effect.targets),
                            randomOrder = effect.targets.mode == TargetModeEnum.ALL && effect.targets.type == TargetTypeEnum.MINION
                        )
                    )

                    is EffectSyntax.ReturnToHand -> {
                        val modifier = if (effect.costChange == 0) null else
                            EnchantmentDefinition("text-$index-${enchantment++}", mapOf("COST" to effect.costChange))
                        listOf(Effect.ReturnToHand(target(effect.target), modifier))
                    }
                    is EffectSyntax.Silence -> listOf(Effect.Silence(target(effect.target)))
                    is EffectSyntax.TriggerTavernBattlecry -> listOf(Effect.TriggerTavernBattlecry(target(effect.target)))
                    is EffectSyntax.TriggerDeathrattles -> listOf(Effect.TriggerDeathrattles(target(effect.target)))
                    is EffectSyntax.DoubleAttack -> listOf(Effect.DoubleAttack(target(effect.target, enchantment = true)))
                    is EffectSyntax.DoubleHealth -> listOf(
                        Effect.ModifyStats(target(effect.target, enchantment = true), health = amount(AmountSyntax.CurrentHealth(effect.target)))
                    )
                    is EffectSyntax.SwapAttackHealth -> {
                        listOf(Effect.SwapAttackHealth(target(effect.target)))
                    }

                    is EffectSyntax.SetStat -> {
                        val recipient = target(effect.target)
                        listOf(
                            when (effect.stats) {
                                AssignedStatsEnum.ATTACK -> Effect.SetAttack(recipient, effect.value)
                                AssignedStatsEnum.HEALTH -> Effect.SetHealth(recipient, effect.value)
                                AssignedStatsEnum.ATTACK_AND_HEALTH -> Effect.SetStats(
                                    recipient,
                                    effect.value,
                                    effect.pairedHealth
                                )
                            }
                        )
                    }

                    is EffectSyntax.BuffPerSpellsCast -> {
                        val amount = card.scriptStats["TAG_SCRIPT_DATA_NUM_2"]
                        if (card.spellSchool != 10 || amount == null || amount <= 0) {
                            catalogueIssue("施法次数增益需要塑造法术及印刷攻血")
                            emptyList()
                        } else {
                            tags["TAG_SCRIPT_DATA_NUM_1"] = effect.interval.toString()
                            tags["TAG_SCRIPT_DATA_NUM_2"] = amount.toString()
                            listOf(Effect.BuffPerSpellsCast(target(effect.target, enchantment = true), effect.interval, amount))
                        }
                    }
                    is EffectSyntax.CastDeepBlues -> {
                        val attack = card.scriptStats["TAG_SCRIPT_DATA_NUM_1"]
                        val health = card.scriptStats["TAG_SCRIPT_DATA_NUM_2"]
                        if (card.spellSchool != 10 || attack == null || attack <= 0 || health == null || health <= 0) {
                            catalogueIssue("深沉蓝调需要塑造法术派系和印刷攻血")
                            emptyList()
                        } else {
                            tags["TAG_SCRIPT_DATA_NUM_1"] = attack.toString()
                            tags["TAG_SCRIPT_DATA_NUM_2"] = health.toString()
                            listOf(Effect.CastDeepBlues(target(effect.target, enchantment = true), attack, health))
                        }
                    }
                    is EffectSyntax.ScriptStatBuff -> {
                        registerScriptValue(effect.attack)
                        registerScriptValue(effect.health)
                        val statDuration = if (effect.temporary) EffectDurationEnum.END_OF_TURN else duration
                        val count = effect.multiplier
                        fun scaled(value: IntValue?) = if (value != null && count != null) IntValue.Multiply(count, value) else value
                        effect.target.zones.map { zone ->
                            val recipients = target(effect.target.copy(zones = setOf(zone)), enchantment = true)
                            val active = if (count == null) recipients else EntitySelector.Conditional(
                                RuleCondition.GreaterThan(count, IntValue.Constant(0)), recipients)
                            Effect.ModifyStats(active, scaled(effect.attack), scaled(effect.health), statDuration)
                        }
                    }

                    is EffectSyntax.Buff -> {
                        val durability = effect.stats["DURABILITY"]
                        if (effect.target.type in receivedHandCardTargets && durability != null) {
                            val attack = effect.stats["ATK"]?.let(IntValue::Constant)
                            val buffDuration = if (effect.temporary) EffectDurationEnum.END_OF_TURN else duration
                            return@flatMap listOf(Effect.ModifyStats(target(effect.target, enchantment = true), attack,
                                duration = buffDuration, durability = IntValue.Constant(durability)))
                        }
                        val stats = effect.stats.mapKeys { (tag, _) -> if (tag == "DURABILITY") "HEALTH" else tag }
                        enchantTargets(effect.target, stats, if (effect.temporary) EffectDurationEnum.END_OF_TURN else duration)
                    }

                    is EffectSyntax.Keyword -> {
                        val tag = grantedCardKeywordTags[effect.name]
                        if (tag == null) {
                            reasons += "已解析关键字“${effect.name}”，SDK 缺少对应结算机制"
                            emptyList()
                        } else if (card.type == "WEAPON" && effect.target.type == TargetTypeEnum.SELF &&
                            tag in setOf("WINDFURY", "MEGA_WINDFURY", "POISONOUS", "LIFESTEAL")
                        ) {
                            reasons += "武器关键字“${effect.name}”需要英雄攻击及装备替换时的传递结算"
                            emptyList()
                        } else if (tag in setOf("REBORN", "VENOMOUS") && effect.target.type !in setOf(
                                TargetTypeEnum.MINION,
                                TargetTypeEnum.EVENT_TARGET, TargetTypeEnum.EVENT_SOURCE
                            ) &&
                            !(effect.target.type == TargetTypeEnum.SELF && card.type == "MINION")
                        ) {
                            reasons += "${effect.name}赋予需要随从目标"
                            emptyList()
                        } else {
                            enchantTargets(
                                effect.target,
                                mapOf(tag to 1),
                                if (effect.temporary) EffectDurationEnum.END_OF_TURN else duration,
                                tag.takeUnless { it in nonConsumableKeywordTags })
                        }
                    }

                    is EffectSyntax.GrantDeathrattle -> {
                        val recipient = target(effect.target)
                        val id = "${card.cardId}-granted-$index-${grantedAbility++}"
                        val previousBindings = boundTargets.toMap()
                        boundTargets.clear()
                        grantedDepth++
                        val nested = EffectProgram(effects(effect.effects))
                        grantedDepth--
                        boundTargets.putAll(previousBindings)
                        listOf(
                            Effect.GrantAbility(
                                recipient,
                                AbilityDefinition(id, AbilityKindEnum.DEATHRATTLE, program = nested), duration
                            )
                        )
                    }

                    is EffectSyntax.BindTargets -> {
                        val key = "bound-$index-${binding++}"
                        val candidates = target(effect.target)
                        val previous = boundTargets.put(effect.target, EntitySelector.Chosen(key))
                        val nested = EffectProgram(effects(effect.effects))
                        if (previous == null) boundTargets.remove(effect.target) else boundTargets[effect.target] =
                            previous
                        listOf(Effect.BindTargets(key, candidates, nested))
                    }

                    is EffectSyntax.ArmorHistoryConditional -> listOf(Effect.Conditional(
                        RuleCondition.ArmorChangedThisTurn(effect.gainsOnly),
                        EffectProgram(effects(effect.effects)),
                        EffectProgram(effects(effect.otherwise)),
                    ))

                    is EffectSyntax.TavernGoldConditional -> {
                        val condition = RuleCondition.GreaterThan(IntValue.AvailableTavernGold, IntValue.Constant(0))
                        listOf(Effect.Conditional(condition, EffectProgram(effects(effect.effects))))
                    }

                    is EffectSyntax.NoMinionsInDeckConditional -> listOf(Effect.Conditional(
                        RuleCondition.All(listOf(effect.recipients, RuleCondition.NoMinionsInDeck)),
                        EffectProgram(effects(listOf(effect.effect)))
                    ))

                    is EffectSyntax.Conditional -> {
                        val inPlay = RuleCondition.InPlay(target(effect.target))
                        val condition = if (effect.alive) inPlay else RuleCondition.Not(inPlay)
                        listOf(Effect.Conditional(condition, EffectProgram(effects(effect.effects))))
                    }

                    is EffectSyntax.RaceConditional -> {
                        val chosen = target(effect.target)
                        val race = RuleCondition.HasRace(chosen, effect.race)
                        val condition = if (effect.friendlyOnly) RuleCondition.All(listOf(
                            equalValues(IntValue.Tag(chosen, "CONTROLLER"), IntValue.Tag(EntitySelector.Self, "CONTROLLER")), race
                        )) else race
                        listOf(Effect.Conditional(condition, EffectProgram(effects(effect.effects)), EffectProgram(effects(effect.otherwise))))
                    }

                    is EffectSyntax.CountConditional -> {
                        val fewer = RuleCondition.LessThan(
                            IntValue.Count(selector(effect.target)),
                            IntValue.Constant(effect.minimum)
                        )
                        val condition = if (effect.negated) fewer else RuleCondition.Not(fewer)
                        listOf(Effect.Conditional(condition, EffectProgram(effects(effect.effects))))
                    }

                    is EffectSyntax.PresenceConditional, is EffectSyntax.HandPresenceConditional, is EffectSyntax.EmptyHandConditional,
                    is EffectSyntax.TurnConditional, is EffectSyntax.StatConditional -> {
                        if (effect is EffectSyntax.PresenceConditional && ability.kind == "battlecry" && effect.target.zones == setOf(
                                "PLAY"
                            ) &&
                            effect.target.side == TextSideEnum.FRIENDLY && !effect.absent && !effect.target.other && effect.target.race != null
                        ) {
                            val printedRaces = card.races
                            if (printedRaces == null || effect.target.race in printedRaces || CardRaceEnum.ALL in printedRaces) {
                                reasons += "友方种族在场条件的来源排除语义未核实，需要已知且不匹配条件的印刷种族或明确其他随从"
                            }
                        }
                        val condition: RuleCondition
                        val body: List<EffectSyntax>
                        if (effect is EffectSyntax.PresenceConditional) {
                            val present = presenceCondition(effect.target)
                            condition = if (effect.absent) RuleCondition.Not(present) else present
                            body = effect.effects
                        } else if (effect is EffectSyntax.TurnConditional) {
                            condition = RuleCondition.ControllerTurn(effect.ownTurn)
                            body = effect.effects
                        } else if (effect is EffectSyntax.StatConditional) {
                            condition = statCondition(effect.filter, target(effect.target))
                            body = effect.effects
                        } else if (effect is EffectSyntax.EmptyHandConditional) {
                            val hand = EntitySelector.InZone("HAND", SideEnum.valueOf(effect.side.name))
                            condition = RuleCondition.LessThan(IntValue.Count(hand), IntValue.Constant(1))
                            body = effect.effects
                        } else {
                            effect as EffectSyntax.HandPresenceConditional
                            condition = handPresenceCondition(effect.cards)
                            body = effect.effects
                        }
                        val previousSelections = selections.keys.toSet()
                        presenceConditionDepth++
                        if (effect is EffectSyntax.TurnConditional) turnConditionDepth++
                        val nested = EffectProgram(effects(body))
                        if (effect is EffectSyntax.TurnConditional) turnConditionDepth--
                        presenceConditionDepth--
                        if (selections.keys != previousSelections) {
                            val selected = (selections.keys - previousSelections).singleOrNull()
                            val gate = when {
                                ability.kind != "battlecry" || card.type != "MINION" ||
                                    ability.effects.singleOrNull() !== effect || body.size != 1 -> null
                                effect is EffectSyntax.HandPresenceConditional -> handPresenceCondition(effect.cards, excludeSource = true)
                                effect is EffectSyntax.PresenceConditional && !effect.absent &&
                                    effect.target.type in setOf(TargetTypeEnum.WEAPON, TargetTypeEnum.SECRET) -> condition
                                effect is EffectSyntax.PresenceConditional && !effect.absent && effect.target.other &&
                                    effect.target.excluded == null && effect.target.type == TargetTypeEnum.MINION -> condition
                                else -> null
                            }
                            if (selected == null || gate == null) reasons += "存在条件中的玩家目标选择尚未支持"
                            else {
                                val spec = selections.getValue(selected)
                                selections[selected] = spec.copy(candidates = EntitySelector.Conditional(gate, spec.candidates))
                            }
                        }
                        listOf(Effect.Conditional(condition, nested))
                    }

                    is EffectSyntax.TransformTavernMinions -> listOf(Effect.TransformTavernMinions(target(effect.target)))
                    EffectSyntax.MakeRandomTavernMinionGolden -> listOf(Effect.MakeRandomTavernMinionGolden)
                    is EffectSyntax.AddMatchingTavernMinion -> {
                        val add = Effect.AddMatchingTavernMinion(target(effect.target))
                        if (effect.count == 1) listOf(add) else
                            listOf(Effect.Repeat(IntValue.Constant(effect.count), EffectProgram(listOf(add))))
                    }

                    is EffectSyntax.GainTavernCopy -> {
                        val copy = Effect.GainTavernCopy(target(effect.target))
                        if (effect.count == 1) listOf(copy) else
                            listOf(Effect.Repeat(IntValue.Constant(effect.count), EffectProgram(listOf(copy))))
                    }

                    is EffectSyntax.CopyTarget -> {
                        val selected = target(effect.target)
                        val liveTarget = EntitySelector.Filtered(selected, RuleCondition.InPlay(EntitySelector.Self))
                        val position = if (card.type == "MINION") IntValue.Tag(EntitySelector.Self, "ZONE_POSITION") else null
                        val copy = Effect.Copy(liveTarget, position = position)
                        val copies = if (effect.count == 1) copy else
                            Effect.Repeat(IntValue.Constant(effect.count), EffectProgram(listOf(copy)))
                        if (position == null) listOf(copies) else listOf(
                            Effect.Conditional(
                                RuleCondition.InPlay(EntitySelector.Self), EffectProgram(listOf(copies)),
                                EffectProgram(listOf(Effect.Unsupported("战吼复制需要仍在场上的来源")))
                            )
                        )
                    }

                    EffectSyntax.ResummonBearer -> {
                        if (grantedDepth > 0 || card.type == "MINION" && ability.kind == "deathrattle") {
                            listOf(Effect.Compute(ResummonDeathrattleBearer))
                        } else {
                            reasons += "再次召唤需要由随从承担的亡语"
                            emptyList()
                        }
                    }

                    EffectSyntax.SelfCopy -> {
                        val afterDamage = ability.event == "DAMAGED"
                        val conditions = (ability.condition as? RuleCondition.All)?.conditions.orEmpty()
                        if (afterDamage && (RuleCondition.SourceIsEventTarget !in conditions ||
                                RuleCondition.EventTargetSurvivedDamage !in conditions)) {
                            reasons += "受伤后复制本随从需要自身存活的触发条件"
                            return@flatMap emptyList()
                        }
                        val source = EntitySelector.Self
                        val copy = Effect.Copy(source, position = IntValue.Tag(source, "ZONE_POSITION"))
                        val missing = if (afterDamage) EffectProgram.EMPTY else
                            EffectProgram(listOf(Effect.Unsupported("本随从复制需要仍在场上的来源")))
                        listOf(Effect.Conditional(RuleCondition.InPlay(source), EffectProgram(listOf(copy)), missing))
                    }

                    is EffectSyntax.EquipWeapon -> {
                        val candidates = catalogue.weaponCandidates(card.cardId, effect.weapon)
                        val weapon = candidates.singleOrNull()
                        if (weapon == null) {
                            val name = effect.weapon.name
                            catalogueIssue(if (candidates.isEmpty()) "缺少与描述匹配的明确武器：$name"
                                else "武器引用“$name”存在多个候选：${candidates.joinToString { it.cardId }}")
                            emptyList()
                        } else {
                            dependencies += weapon.cardId
                            listOf(Effect.EquipWeapon(weapon.cardId))
                        }
                    }

                    EffectSyntax.RecruitSelfFromDeck -> {
                        if (!recruitsSelfFromDeck) {
                            reasons += "牌库中的自身召唤需要独立的触发效果"
                            emptyList()
                        } else {
                            val source = EntitySelector.Chosen("recruit-source")
                            val other = EntitySelector.Except(EntitySelector.Self, source)
                            val isSource = RuleCondition.LessThan(IntValue.Count(other), IntValue.Constant(1))
                            listOf(
                                Effect.BindTargets(
                                    "recruit-source",
                                    EntitySelector.Self,
                                    EffectProgram(listOf(Effect.RecruitMinion(isSource)))
                                )
                            )
                        }
                    }
                    is EffectSyntax.RecruitMinion -> {
                        val deathrattle = grantedDepth > 0 || card.type == "MINION" && ability.kind == "deathrattle"
                        val position = when {
                            deathrattle -> IntValue.DeathrattleSummonPosition
                            card.type != "MINION" -> null
                            else -> IntValue.Tag(EntitySelector.Self, "ZONE_POSITION")
                        }
                        val condition = if (effect.name == null) effect.condition else {
                            val id = catalogue.constructedMinionIdNamed(effect.name)
                            if (id == null) {
                                catalogueIssue("指名招募需要卡库中唯一的构筑随从：${effect.name}")
                                return@flatMap emptyList()
                            }
                            RuleCondition.CardIs(EntitySelector.Self, id)
                        }
                        val recruit = Effect.RecruitMinion(condition, position, effect.count, effect.fromHand)
                        if (position == null || deathrattle) listOf(recruit)
                        else listOf(Effect.Conditional(
                            RuleCondition.InPlay(EntitySelector.Self),
                            EffectProgram(listOf(recruit)),
                            EffectProgram(listOf(Effect.Unsupported("召唤需要来源随从的战场位置"))),
                        ))
                    }
                    is EffectSyntax.CastDeckSpell -> listOf(Effect.CastDeckSpell(effect.secretOnly, effect.discover))
                    is EffectSyntax.CastRandomSpell -> listOf(Effect.CastRandomSpell(effect.cost, effect.filter, effect.count))
                    is EffectSyntax.SpendAllMana -> listOf(Effect.SpendAllMana(EffectProgram(effects(listOf(effect.effect), duration))))
                    is EffectSyntax.SpendManaForSummon -> {
                        val position = when {
                            card.type != "MINION" -> null
                            ability.kind == "deathrattle" -> IntValue.DeathrattleSummonPosition
                            else -> IntValue.Tag(EntitySelector.Self, "ZONE_POSITION")
                        }
                        val minionId = effect.minion?.let(::reference)
                        if (effect.minion != null && minionId == null) emptyList() else listOf(Effect.SpendManaForSummon(position, minionId))
                    }
                    is EffectSyntax.SummonRandomMinion -> {
                        val deathrattle = grantedDepth > 0 || card.type == "MINION" && ability.kind == "deathrattle"
                        val position = when {
                            deathrattle -> IntValue.DeathrattleSummonPosition
                            card.type != "MINION" -> null
                            else -> IntValue.Tag(EntitySelector.Self, "ZONE_POSITION")
                        }
                        if (effect.count > 1 && position != null && !deathrattle)
                            reasons += "多次随机召唤需要明确的随从站位"
                        val summon = Effect.SummonRandomMinion(effect.cost, position, effect.race, effect.legendary,
                            effect.count, effect.costRange, effect.keyword, effect.costValue, effect.printedCostOf?.let { target(it) })
                        if (position != null && !deathrattle)
                            listOf(Effect.Conditional(RuleCondition.InPlay(EntitySelector.Self), EffectProgram(listOf(summon))))
                        else listOf(summon)
                    }
                    is EffectSyntax.Summon -> reference(effect.minion)?.let { id ->
                        if (grantedDepth > 0) return@let listOf(Effect.Summon(id, position = IntValue.DeathrattleSummonPosition))
                        if (effect.diesAtTurnEnd) {
                            val token = catalogue.byId.getValue(id)
                            val tokenSyntax = try {
                                CardTextGrammar(CardTextLexer.tokenize(token.text.orEmpty()), token.type).parse()
                            } catch (_: CardSyntaxException) {
                                null
                            }
                            if (tokenSyntax?.abilities?.none { trigger ->
                                    trigger.event == "TURN_ENDED" && trigger.condition == RuleCondition.ControllerTurn() &&
                                            trigger.effects == listOf(EffectSyntax.Destroy(TargetSyntax(TargetTypeEnum.SELF)))
                                } != false) {
                                reasons += "召唤物缺少描述要求的回合结束死亡能力：$id"
                            }
                        }
                        val turnDeathrattle = turnConditionDepth > 0 && ability.kind == "deathrattle"
                        if (turnDeathrattle && (card.type != "MINION" || effect.side != TextSideEnum.FRIENDLY || effect.count != 1))
                            reasons += "回合条件亡语只支持在本随从的位置召唤一个友方随从"
                        val summonsPair = effect.count == 2 && (
                            card.cardId == "KAR_010" && id == "KAR_010a" && ability.kind == "battlecry" ||
                                card.type == "MINION" && (ability.kind == "outcast" || ability.event == "AWAKENED"))
                        val rightThenLeft = effect.side == TextSideEnum.FRIENDLY && (summonsPair || ability.consumedKeyword == "FRENZY")
                        if (presenceConditionDepth > 0 && effect.count != 1 && !rightThenLeft) {
                            reasons += "存在条件中的多个召唤位置尚未支持"
                        }
                        if (card.type == "MINION" && ability.kind in setOf("battlecry", "combo", "outcast", "triggered", "onPlay") &&
                            effect.side == TextSideEnum.FRIENDLY && (effect.count == 1 || rightThenLeft)
                        ) {
                            val right = IntValue.Tag(EntitySelector.Self, "ZONE_POSITION")
                            val left = IntValue.Add(right, IntValue.Constant(-1))
                            val positions = List(effect.count) { if (it % 2 == 0) right else left }
                            positions.map { position ->
                                Effect.Conditional(
                                    RuleCondition.InPlay(EntitySelector.Self),
                                    EffectProgram(listOf(Effect.Summon(id, position = position))),
                                    EffectProgram(listOf(Effect.Unsupported("本随从召唤需要仍在场上的来源"))),
                                )
                            }
                        } else listOf(
                            Effect.Summon(
                                id,
                                side = SideEnum.valueOf(effect.side.name),
                                position = if (card.type == "MINION" && ability.kind == "deathrattle" &&
                                    effect.side == TextSideEnum.FRIENDLY) IntValue.DeathrattleSummonPosition else null,
                                count = effect.count
                            )
                        )
                    }.orEmpty()

                    is EffectSyntax.SummonDormantSeed -> {
                        val names = when (effect.name) {
                            "魔种" -> setOf("鸦魔之种", "犬魔之种", "蛇魔之种")
                            "灵种" -> setOf("狐灵之种", "熊灵之种", "鹿灵之种")
                            else -> error("未知种子类型：${effect.name}")
                        }
                        val links = if (effect.name == "灵种") catalogue.wildseedLinks(card) else card.relatedCardIds
                        val seeds = links.mapNotNull(catalogue::cardById)
                            .filter { it.type == "MINION" && it.name?.trim() in names }
                        if (seeds.size != names.size || seeds.map { it.name?.trim() }.toSet() != names ||
                            seeds.any { !hasPrintedDormancy(it) }
                        ) {
                            catalogueIssue("召唤${effect.name}缺少三种明确关联的休眠随从")
                            emptyList()
                        } else {
                            dependencies += seeds.map { it.cardId }
                            val position = when {
                                card.type != "MINION" -> null
                                ability.kind == "deathrattle" -> IntValue.DeathrattleSummonPosition
                                else -> IntValue.Tag(EntitySelector.Self, "ZONE_POSITION")
                            }
                            val roll = Effect.RandomChoice(seeds.sortedBy { it.cardId }.map {
                                WeightedProgram(
                                    1.0,
                                    EffectProgram(listOf(Effect.Summon(it.cardId, position = position)))
                                )
                            })
                            val summon = Effect.Conditional(friendlyBoardHasRoom(), EffectProgram(listOf(roll)))
                            listOf(
                                if (effect.count == 1) summon else Effect.Repeat(
                                    IntValue.Constant(effect.count),
                                    EffectProgram(listOf(summon))
                                )
                            )
                        }
                    }
                    EffectSyntax.SummonAllAnimalCompanions -> {
                        val pool = catalogue.orderedAnimalCompanions(card)
                        if (pool.isEmpty()) catalogueIssue("全部动物伙伴需要明确关联的霍弗、雷欧克和米莎")
                        dependencies += pool.map { it.cardId }
                        pool.map { Effect.Summon(it.cardId) }
                    }
                    is EffectSyntax.SummonCompanion -> {
                        val pool = card.relatedCardIds.sorted().mapNotNull(catalogue::cardById)
                        if (card.relatedCardIds.size != 3 || pool.size != 3 ||
                            pool.any { it.type != "MINION" || effect.race !in it.races.orEmpty() }) {
                            catalogueIssue("伙伴召唤池需要三个种族相符的关联随从")
                            emptyList()
                        } else {
                            dependencies += pool.map { it.cardId }
                            fun summon(id: String) = EffectProgram(listOf(Effect.Summon(id)))
                            if (effect.choose) listOf(Effect.Choose("companion", pool.map {
                                ChoiceOption(it.cardId, it.name ?: it.cardId, summon(it.cardId))
                            })) else {
                                fun random(candidates: List<DatabaseCard>) =
                                    Effect.RandomChoice(candidates.map { WeightedProgram(1.0, summon(it.cardId)) })
                                val condition = effect.extraDistinctIf
                                if (condition == null) listOf(random(pool))
                                else {
                                    val room = friendlyBoardHasRoom()
                                    val pair = Effect.RandomChoice(pool.map { first ->
                                        val second = random(pool.filter { it.cardId != first.cardId })
                                        WeightedProgram(1.0, EffectProgram(listOf(Effect.Summon(first.cardId),
                                            Effect.Conditional(room, EffectProgram(listOf(second))))))
                                    })
                                    listOf(Effect.Conditional(condition, EffectProgram(listOf(pair)), EffectProgram(listOf(random(pool)))))
                                }
                            }
                        }
                    }

                    is EffectSyntax.SummonTotem -> {
                        val pool = catalogue.basicTotems()
                        if (pool.size != 4) {
                            catalogueIssue("基础图腾召唤池缺少明确的卡牌定义")
                            emptyList()
                        } else {
                            val ids = pool.map { it.cardId }
                            dependencies += ids
                            if (effect.choose) listOf(Effect.Choose("totem", pool.map {
                                ChoiceOption(
                                    it.cardId,
                                    it.name.orEmpty(),
                                    EffectProgram(listOf(Effect.Summon(it.cardId)))
                                )
                            })) else listOf(Effect.Compute(AvailableTotems(ids)))
                        }
                    }

                    is EffectSyntax.Fatigue -> {
                        val reward = when (val followUp = effect.reward) {
                            null -> null
                            FatigueRewardSyntax.GainStats -> FatigueReward.GainStats
                            FatigueRewardSyntax.DamageEnemies -> FatigueReward.DamageEnemies
                            is FatigueRewardSyntax.Summon -> reference(followUp.minion)?.let(FatigueReward::Summon)
                        }
                        if (effect.reward != null && reward == null) emptyList()
                        else listOf(Effect.Fatigue(SideEnum.valueOf(effect.side.name), effect.times, reward))
                    }
                    is EffectSyntax.ShuffleIntoDeck -> {
                        val candidates = catalogue.shuffledCandidates(effect, card.cardId)
                        generatedReference(effect.card, candidates, "牌库")?.let {
                            listOf(Effect.ShuffleIntoDeck(it, effect.count, SideEnum.valueOf(effect.side.name)))
                        }.orEmpty()
                    }
                    is EffectSyntax.GainInvocations -> {
                        val pool = TavernElementalGrammar.invocations
                        if (pool.any { catalogue.cardById(it)?.type != "BATTLEGROUND_SPELL" }) {
                            catalogueIssue("元素祈咒缺少对应的四张酒馆法术")
                            return@flatMap emptyList()
                        }
                        dependencies += pool
                        effect.randomCount?.let { count ->
                            registerScriptValue(count)
                            gainFromHandPool(pool, count)
                        } ?: pool.map { Effect.AddToHand(it) }
                    }
                    is EffectSyntax.AddToHand -> {
                        if (card.cardId == "SCH_199t11" && effect.card.name == "卡拉赞传送门" &&
                            effect.cardType == "SPELL" && effect.side == TextSideEnum.FRIENDLY) {
                            val pool = catalogue.karazhanPortals()
                            if (pool == null) {
                                catalogueIssue("卡拉赞传送门池缺少完整的五张法术定义")
                                return@flatMap emptyList()
                            }
                            val ids = pool.map { it.cardId }
                            dependencies += ids
                            return@flatMap gainFromHandPool(ids, effect.count)
                        }
                        generatedReference(effect.card, catalogue.handCandidates(effect.card, effect.cardType, card.cardId), "手牌")?.let {
                            val count = effect.count
                            val side = SideEnum.valueOf(effect.side.name)
                            if (count is IntValue.Constant) listOf(Effect.AddToHand(it, count.value, side))
                            else {
                                registerScriptValue(count)
                                listOf(Effect.Repeat(count, EffectProgram(listOf(Effect.AddToHand(it, side = side)))))
                            }
                        }.orEmpty()
                    }

                    is EffectSyntax.Evolve -> listOf(Effect.Evolve(target(effect.target), effect.costChange))
                    is EffectSyntax.Transform -> reference(effect.minion)?.let { form ->
                        val selected = target(effect.target)
                        val transform = Effect.Transform(selected, form)
                        if (effect.alternative == null) listOf(transform) else {
                            val alternate = reference(effect.alternative) ?: return@flatMap emptyList()
                            val outcomes = listOf(transform, Effect.Transform(selected, alternate)).map {
                                WeightedProgram(1.0, EffectProgram(listOf(it)))
                            }
                            val hasTarget = RuleCondition.GreaterThan(IntValue.Count(selected), IntValue.Constant(0))
                            listOf(Effect.Conditional(hasTarget, EffectProgram(listOf(Effect.RandomChoice(outcomes)))))
                        }
                    }.orEmpty()

                    is EffectSyntax.Repeat -> listOf(
                        Effect.Repeat(
                            IntValue.Constant(effect.count),
                            EffectProgram(effects(listOf(effect.effect)))
                        )
                    )
                    is EffectSyntax.RepeatEffects -> listOf(
                        Effect.Repeat(effect.count, EffectProgram(effects(effect.effects)))
                    )

                    is EffectSyntax.DamageUntilDeath -> {
                        listOf(
                            Effect.DamageUntilDeath(
                                target(effect.damage.target),
                                amount(effect.damage.amount),
                                damageKind()
                            )
                        )
                    }

                    is EffectSyntax.Select -> {
                        target(effect.target)
                        emptyList()
                    }

                    is EffectSyntax.Choose -> {
                        val key = "choice-$index-${choice++}"
                        listOf(Effect.Choose(key, effect.branches.mapIndexed { branchIndex, branch ->
                            ChoiceOption(
                                "$key-option-${branchIndex + 1}",
                                branch.label,
                                EffectProgram(effects(branch.effects))
                            )
                        }))
                    }

                    is EffectSyntax.StealTavernCard -> listOf(Effect.StealTavernCard(effect.highestTier))
                    is EffectSyntax.ConsumeTavernMinion -> listOf(Effect.ConsumeTavernMinion(
                        target(effect.consumer), effect.multiplier, effect.highestHealth))
                    is EffectSyntax.StealRandomTavernMinion -> listOf(Effect.StealRandomTavernMinion(effect.race))
                    is EffectSyntax.GainRandomTavernCard -> {
                        registerScriptValue(effect.count)
                        registerScriptValue(effect.tier)
                        if (effect.tier is IntValue.Tag && (card.scriptStats[effect.tier.name] ?: 1) < 1)
                            catalogueIssue("随机酒馆奖励缺少有效初始等级")
                        val reward = Effect.GainRandomTavernCard(effect.cardType, effect.tier, effect.race,
                            effect.requiredKeyword, effect.currentTierOnly, effect.grantsMinionStats)
                        listOf(if (effect.count == IntValue.Constant(1)) reward else Effect.Repeat(effect.count, EffectProgram(listOf(reward))))
                    }
                    is EffectSyntax.DiscoverTavernSpell -> {
                        registerScriptValue(effect.count)
                        val discover = Effect.DiscoverTavernSpell(effect.upToTier)
                        listOf(if (effect.count == IntValue.Constant(1)) discover else Effect.Repeat(effect.count, EffectProgram(listOf(discover))))
                    }
                    is EffectSyntax.DiscoverCurrentTier -> {
                        registerScriptValue(effect.count)
                        val discover = Effect.DiscoverTavernMinion(tier = null)
                        listOf(if (effect.count == IntValue.Constant(1)) discover else Effect.Repeat(effect.count, EffectProgram(listOf(discover))))
                    }
                    is EffectSyntax.DiscoverTier -> {
                        val triple = card.cardId == "TB_BaconShop_Triples_01"
                        val tier = when {
                            effect.tier != null -> IntValue.Constant(effect.tier)
                            triple || card.cardId == "TB_BaconShop_HP_047t" -> IntValue.Tag(EntitySelector.Self, "TAG_SCRIPT_DATA_NUM_1")
                            else -> {
                                catalogueIssue("尚未确认此发现奖励的酒馆等级数据来源")
                                null
                            }
                        }
                        val emptyReward = if (triple) catalogue.cardById("BG32_MagicItem_205t")?.cardId else null
                        if (emptyReward != null) dependencies += emptyReward
                        else if (triple) catalogueIssue("三连没有可发现随从时缺少三枚铸币的钱袋")
                        listOfNotNull(tier?.let {
                            val discover = Effect.DiscoverTavernMinion(it, emptyReward)
                            if (effect.count == 1) discover else Effect.Repeat(IntValue.Constant(effect.count), EffectProgram(listOf(discover)))
                        })
                    }
                    is EffectSyntax.Discover -> {
                        when {
                            (card.cardSet == "1453" || card.type == "BATTLEGROUND_SPELL") &&
                                    ability.kind in setOf("onPlay", "activated", "battlecry") && effect.count > 0 && effect.cardType == "MINION" &&
                                    effect.cost == null && (effect.keywords.singleOrNull() in setOf("战吼", "亡语") ||
                                    effect.keywords.isEmpty() && effect.race != null) -> {
                                val tag = effect.keywords.singleOrNull()?.let(cardKeywordTags::getValue)
                                val discover = Effect.DiscoverTavernMinion(null, upToTier = true, requiredKeyword = tag, race = effect.race)
                                listOf(if (effect.count == 1) discover else Effect.Repeat(IntValue.Constant(effect.count), EffectProgram(listOf(discover))))
                            }
                            card.cardSet == "1453" || card.type == "BATTLEGROUND_SPELL" -> {
                                catalogueIssue("已解析发现 ${effect.count} 张${effect.cardType ?: "任意"}牌" +
                                        (if (effect.keywords.isEmpty()) "" else "（${effect.keywords.joinToString()}）") +
                                        "，缺少发现候选池元数据")
                                emptyList()
                            }

                            effect.count <= 0 -> {
                                reasons += "发现次数必须为正数"
                                emptyList()
                            }

                            effect.count > 1 && effect.afterDiscover.isNotEmpty() -> {
                                reasons += "多张发现牌的后续效果需要绑定全部发现结果"
                                emptyList()
                            }

                            grantedDepth > 0 || (!ability.triggeredByControllerPlay &&
                                    ability.kind !in setOf("onPlay", "activated", "combo", "battlecry", "finale")) -> {
                                reasons += "自动触发发现需要确认结算时的选择方"
                                emptyList()
                            }
                            else -> {
                                val keywords = effect.keywords.mapTo(linkedSetOf()) { printedCardKeywordTags.getValue(it) }
                                val followUp = EffectProgram(effects(effect.afterDiscover))
                                val fixedPool = if (effect.lackey) lackeyPool()?.toSet() else null
                                val discover = Effect.DiscoverCard(
                                    effect.cardType,
                                    keywords,
                                    effect.cost,
                                    effect.race,
                                    effect.school,
                                    effect.cardClass,
                                    followUp,
                                    fixedPool,
                                    effect.legendary,
                                    effect.classFilter != null,
                                    effect.classFilter == "另一职业"
                                )
                                listOf(
                                    if (effect.count == 1) discover else Effect.Repeat(
                                        IntValue.Constant(effect.count),
                                        EffectProgram(listOf(discover))
                                    )
                                )
                            }
                        }
                    }
                }
            }

            val returned = ability.effects.firstOrNull() as? EffectSyntax.ReturnToHand
            val buff = ability.effects.getOrNull(1) as? EffectSyntax.Buff
            val program = if (syntax.abilities.size == 1 && ability.effects.size == 2 &&
                returned?.target?.mode == TargetModeEnum.CHOSEN && buff != null && buff.target === returned.target &&
                !buff.temporary && buff.stats.keys == setOf("ATK", "HEALTH") && buff.stats.values.all { it > 0 }
            ) {
                val chosen = target(returned.target)
                val inHand = EntitySelector.Filtered(chosen, RuleCondition.HasTag(EntitySelector.Self, "ZONE", "HAND"))
                val moveAndBuff = EffectProgram(listOf(
                    Effect.ReturnToHand(chosen),
                    Effect.Enchant(inHand, EnchantmentDefinition("text-$index-0", buff.stats))
                ))
                EffectProgram(listOf(Effect.Conditional(RuleCondition.InPlay(chosen), moveAndBuff)))
            } else {
                val selfSpellburstReturn = ability.consumedKeyword == "SPELLBURST" && returned?.target?.type == TargetTypeEnum.SELF &&
                        ability.effects.size == 1
                if (!selfSpellburstReturn && ability.effects.any { it is EffectSyntax.ReturnToHand } &&
                    (syntax.abilities.size != 1 || ability.effects.size != 1)) {
                    reasons += "移回手牌仅支持单个随从及其回手后的身材增益"
                }
                val consume = listOfNotNull(ability.consumedKeyword?.let { keyword ->
                    Effect.Enchant(EntitySelector.Self, EnchantmentDefinition(keyword.lowercase(), mapOf(keyword to -1)))
                })
                EffectProgram(consume + effects(ability.effects))
            }
            val trigger = ability.event?.let {
                val event = if (ability.attackTiming == AttackTimingEnum.BEFORE) EventKindEnum.ATTACK_DECLARED else EventKindEnum.valueOf(it)
                val condition = ability.avengeCount?.let { threshold ->
                    if (ability.effects.any { it is EffectSyntax.GainRandomTavernCard })
                        reasons += "战斗中随机获取酒馆牌需要双方可用的酒馆卡池"
                    if (ability.effects.any { it is EffectSyntax.IncreaseTavernMinionStats })
                        reasons += "战斗中的整局商店加成需要带回招募阶段"
                    val count = when (threshold) {
                        is IntValue.Constant -> threshold.value
                        is IntValue.Tag -> card.scriptStats[threshold.name]
                        else -> null
                    }
                    if (count == null || count <= 0) {
                        catalogueIssue("复仇缺少正数死亡阈值")
                        RuleCondition.Always
                    } else RuleCondition.LessThan(IntValue.Remainder(IntValue.EventAmount, count), IntValue.Constant(1))
                } ?: requireNotNull(ability.condition)
                if (event == EventKindEnum.HERO_POWER_RESOLVED) {
                    TriggerSpec(event, condition, sourcePolicy = TriggerSourcePolicyEnum.REQUIRE_ACTIVE)
                } else if (recruitsSelfFromDeck || ability.whileInHand || ability.consumedKeyword != null || ability.avengeCount != null ||
                    ability.secret || event == EventKindEnum.SECRET_REVEALED)
                    TriggerSpec(event, condition, sourcePolicy = TriggerSourcePolicyEnum.REQUIRE_ACTIVE)
                else TriggerSpec(event, condition)
            }
            val kind = when (ability.kind) {
                "combo" -> AbilityKindEnum.COMBO
                "withoutCombo" -> AbilityKindEnum.WITHOUT_COMBO
                "outcast" -> AbilityKindEnum.OUTCAST
                "finale" -> AbilityKindEnum.FINALE
                "battlecry" -> AbilityKindEnum.BATTLECRY
                "deathrattle" -> AbilityKindEnum.DEATHRATTLE
                "onPlay" -> AbilityKindEnum.PLAY
                "activated" -> AbilityKindEnum.ACTIVATED
                "triggered" -> AbilityKindEnum.TRIGGER
                else -> error("未知能力类型：${ability.kind}")
            }
            ParsedAbility(
                ability.kind, AbilityDefinition(
                    "${ability.kind}-${index + 1}",
                    kind,
                    selections.values.toList(),
                    program,
                    trigger,
                    condition = ability.resolutionCondition,
                    memoryDefaults = memory,
                    memoryScopes = memory.keys.associateWith { MemoryScopeEnum.INSTANCE },
                    activeZones = when {
                        recruitsSelfFromDeck -> setOf("DECK")
                        ability.whileInHand -> setOf("HAND")
                        ability.secret -> setOf("SECRET")
                        ability.event in setOf("DISCARDED", "TRADED", "DRAWN") && ability.condition == RuleCondition.SourceIsEventTarget -> setOf("HAND")
                        else -> setOf("PLAY")
                    }
                )
            )
        }
        val auras = syntax.auras.flatMapIndexed { index, aura ->
            aura.target.zones.map { zone ->
                val id = "aura-$index-$zone"
                val enchantment =
                    EnchantmentDefinition(id, aura.stats, duration = EffectDurationEnum.WHILE_SOURCE_IN_PLAY)
                AbilityDefinition(
                    id, AbilityKindEnum.AURA, condition = aura.condition, activeZones = setOf(aura.activeZone),
                    aura = AuraDefinition(selector(aura.target.copy(zones = setOf(zone))), enchantment,
                        retainTavernStats = aura.target.inTavern, multiplier = aura.multiplier)
                )
            }
        }
        if (reasons.isEmpty() && syntax.abilities.any { it.attackTiming == AttackTimingEnum.UNSPECIFIED }) {
            reasons += "攻击触发缺少明确时点，尚未支持"
        }
        val onPlay = syntax.abilities.singleOrNull()?.takeIf { it.kind == "onPlay" }?.effects.orEmpty()
        fun friendlySummon(effect: EffectSyntax?) =
            effect is EffectSyntax.Summon && effect.side == TextSideEnum.FRIENDLY ||
                    effect is EffectSyntax.SummonCompanion || effect is EffectSyntax.SummonRandomMinion ||
                    effect is EffectSyntax.SummonDormantSeed || effect == EffectSyntax.SummonAllAnimalCompanions

        val requiresBoardSpace = card.type == "SPELL" && friendlySummon(onPlay.firstOrNull()) && onPlay.all { effect ->
            friendlySummon(effect) || effect is EffectSyntax.NoMinionsInDeckConditional && friendlySummon(effect.effect)
        }
        return ParsedCard(
            tags, if (reasons.isEmpty()) abilities + spellcraftAbilities + listOfNotNull(dormancy, corrupt) else emptyList(), reasons,
            if (reasons.isEmpty()) auras else emptyList(), if (reasons.isEmpty()) dependencies else emptySet(),
            syntaxParsed = true, failureStage = if (reasons.isEmpty()) null else "lowering", overload = syntax.overload,
            catalogueIssues = catalogueIssues.toList(), twinspellCopy = twinspellCopy, requiresBoardSpace = requiresBoardSpace
        )
    }

    private fun abilityTokens(card: DatabaseCard): List<CardToken> {
        val tokens = CardTextLexer.tokenize(card.text.orEmpty())
        if ("BACON_COSTS_HEALTH_TO_BUY" !in card.printedTavernAbilities) return tokens
        val end = if (tokens.getOrNull(tokens.lastIndex - 1)?.kind == TokenKindEnum.PERIOD) tokens.lastIndex - 1 else tokens.lastIndex
        val start = tokens.subList(0, end).indexOfLast { it.kind == TokenKindEnum.PERIOD } + 1
        val clause = tokens.subList(start, end).joinToString("") { it.text }
        val subject = if (card.type == "MINION") "本随从" else "本牌"
        return if (clause == "购买${subject}会消耗生命值，而非铸币") tokens.take(start) + tokens.last() else tokens
    }

    private fun mercenaryDeathrattle(card: DatabaseCard, tokens: List<CardToken>): CardSyntax? {
        if (card.type != "MINION" || card.cardSet != "1586" || card.mercenaryRole != 4 ||
            tokens.first().kind != TokenKindEnum.DEATHRATTLE) return null
        val text = tokens.dropLast(1).joinToString("") { it.text }.removeSuffix("。")
        fun parameter(index: Int): Int = card.scriptStats["TAG_SCRIPT_DATA_NUM_$index"]?.takeIf { it > 0 }
            ?: throw CardSyntaxException(tokens.first(), "佣兵亡语缺少印刷数值：$index")
        val enemies = TargetSyntax(TargetTypeEnum.MINION, TextSideEnum.ENEMY)
        val effect = when (text) {
            "亡语：对所有友方角色造成@点伤害" -> EffectSyntax.Damage(
                TargetSyntax(TargetTypeEnum.MINION, TextSideEnum.FRIENDLY), parameter(1))
            "亡语：为所有敌方角色恢复@点生命值" -> EffectSyntax.Heal(enemies, parameter(1))
            "亡语：使所有敌人获得+{0}/+{1}" -> EffectSyntax.Buff(
                enemies, mapOf("ATK" to parameter(1), "HEALTH" to parameter(2)), false)
            else -> return null
        }
        return CardSyntax(emptyMap(), listOf(AbilitySyntax("deathrattle", listOf(effect))))
    }

    internal fun hasPrintedDormancy(card: DatabaseCard, turns: Int? = null): Boolean = try {
        val tokens = CardTextLexer.tokenize(card.text.orEmpty())
        val printed =
            CardTextGrammar(tokens, card.type, battlegrounds = card.cardSet == "1453").parse().keywords["休眠"]
        printed != null && (turns == null || printed == turns)
    } catch (_: CardSyntaxException) {
        false
    }

    private val tierUpgradeSuffix = CardTextLexer.tokenize("（每回合都会提升！）").dropLast(1).map { it.text }

    private fun matchesSpellcraftBody(body: List<String>, spell: DatabaseCard, sourceName: String?): Boolean {
        val tokens = CardTextLexer.tokenize(spell.text.orEmpty())
        val actual = (SpellCountGrammar.primary(spell, tokens) ?: tokens).dropLast(1).map { it.text }
        if (actual == body) return true
        if (sourceName.isNullOrBlank()) return false
        val sourceTarget = listOf("选择", "酒馆中", "一", "个", "不同的", "随从")
        if (body.take(sourceTarget.size) != sourceTarget) return false
        val spellTarget = CardTextLexer.tokenize("选择酒馆中的一个随从（${sourceName}除外）").dropLast(1).map { it.text }
        return actual == spellTarget + body.drop(sourceTarget.size)
    }

    private fun spellStatVariant(card: DatabaseCard, tokens: List<CardToken>): CardSyntax? {
        if (card.type != "BATTLEGROUND_SPELL") return null
        val separator = tokens.indexOfFirst { it.kind == TokenKindEnum.ALTERNATIVE }
        if (separator < 0 || tokens.drop(separator + 1).any { it.kind == TokenKindEnum.ALTERNATIVE }) return null
        val end = CardToken(TokenKindEnum.EOF, "", tokens[separator].offset)
        val first: CardSyntax
        val second: CardSyntax
        try {
            first = CardTextGrammar(tokens.take(separator) + end, "SPELL", battlegrounds = true).parse()
            second = CardTextGrammar(tokens.drop(separator + 1), "SPELL", battlegrounds = true).parse()
        } catch (_: CardSyntaxException) {
            return null
        }
        val initial = first.abilities.singleOrNull() ?: return null
        val full = second.abilities.singleOrNull() ?: return null
        if (initial.kind != "onPlay" || initial.copy(effects = full.effects) != full ||
            first.copy(abilities = second.abilities) != second) return null
        val originalBuff = initial.effects.firstOrNull() as? EffectSyntax.ScriptStatBuff ?: return null
        val fullBuff = full.effects.firstOrNull() as? EffectSyntax.ScriptStatBuff ?: return null
        if (initial.effects.drop(1) != full.effects.drop(1) ||
            originalBuff.target != fullBuff.target || originalBuff.temporary != fullBuff.temporary) return null
        fun matches(initialValue: IntValue?, fullValue: IntValue?): Boolean {
            if (initialValue == fullValue) return true
            val missing = fullValue as? IntValue.Tag ?: return false
            return initialValue == null && missing.target == EntitySelector.Self && card.scriptStats[missing.name] == 0
        }
        if (!matches(originalBuff.attack, fullBuff.attack) || !matches(originalBuff.health, fullBuff.health)) return null
        return second
    }

}

internal data class DatabaseCard(
    val cardId: String,
    val name: String?,
    val type: String?,
    val cost: Int?,
    val attack: Int?,
    val health: Int?,
    val text: String?,
    val spellSchool: Int? = null,
    val dbfId: Int? = null,
    val cardSet: String? = null,
    val races: Set<CardRaceEnum>? = null,
    val relatedCardIds: Set<String> = emptySet(),
    val scriptStats: Map<String, Int> = emptyMap(),
    val tavernForm: TavernForm? = null,
    val secret: Int? = null,
    val overloadKeyword: Int? = null,
    val deckActionCost: Int? = null,
    val tavernTier: Int? = null,
    val tavernPremium: Int? = null,
    val printedTavernAbilities: Set<String> = emptySet(),
    val spellcraft: String? = null,
    val rarity: Int? = null,
    val cardClass: Int? = null,
    val multipleClasses: Int? = null,
    val printedMinionStates: Map<String, String> = emptyMap(),
    val originalCardId: String? = null,
    val mercenaryRole: Int? = null,
    val tavernActivationCost: Int? = null,
    val grantedPowerDbfId: Int? = null,
) {
    val tavernSpellDbfId get() = dbfId?.takeIf { it > 0 && type == "BATTLEGROUND_SPELL" && spellSchool == 9 }
}

internal data class TavernForm(val goldenCardId: String?, val tag: String, val dbfId: Int, val baseCardId: String? = null)

internal data class ParsedCard(
    val tags: Map<String, String>,
    val abilities: List<ParsedAbility>,
    val reasons: List<String>,
    val auras: List<AbilityDefinition> = emptyList(),
    val dependencies: Set<String> = emptySet(),
    val syntaxParsed: Boolean = false,
    val failureStage: String? = null,
    val overload: Int? = null,
    val catalogueIssues: List<String> = emptyList(),
    val twinspellCopy: String? = null,
    val requiresBoardSpace: Boolean = false,
) {
    val declarations: List<String>
        get() = buildList {
            if (reasons.isEmpty() && overload != null) add("overload($overload)")
            if (reasons.isEmpty() && requiresBoardSpace) add("requiresBoardSpace = true")
            if (reasons.isEmpty() && twinspellCopy != null) add("twinspell(${kotlinString(twinspellCopy)})")
            for (ability in auras) {
                val aura = requireNotNull(ability.aura)
                val condition =
                    if (ability.condition == RuleCondition.Always) "" else ", condition = ${ability.condition.source()}"
                val retained = if (aura.retainTavernStats) ", retainTavernStats = true" else ""
                val scaled = aura.multiplier?.let { ", multiplier = ${it.source()}" }.orEmpty()
                val id = kotlinString(ability.id)
                val arguments = "${aura.targets.source()}, ${aura.enchantment.source()}"
                if (ability.activeZones == setOf("PLAY") && aura.multiplier == null) add("aura($id, $arguments$condition$retained)")
                else {
                    val zones = ability.activeZones.sorted().joinToString { kotlinString(it) }
                    add("ability(AbilityDefinition($id, AbilityKindEnum.AURA$condition, " +
                            "aura = AuraDefinition($arguments$retained$scaled), activeZones = setOf($zones)))")
                }
            }
        }

    fun toDefinition(card: DatabaseCard): CardRuleDefinition {
        val baseTags = buildMap {
            put("CARDTYPE", card.type ?: "UNKNOWN")
            card.cost?.let { put("COST", it.toString()) }
            card.attack?.let { put("ATK", it.toString()) }
            card.health?.let { put("HEALTH", it.toString()) }
            card.spellSchool?.let { put("SPELL_SCHOOL", it.toString()) }
            card.rarity?.let { put("RARITY", it.toString()) }
            card.cardClass?.let { put("CLASS", it.toString()) }
            card.multipleClasses?.let { put("MULTIPLE_CLASSES", it.toString()) }
            card.secret?.let { put("SECRET", it.toString()) }
            card.tavernTier?.let { put("TECH_LEVEL", it.toString()) }
            card.tavernActivationCost?.let {
                put("INTERACTABLE_OBJECT", "1")
                put("INTERACTABLE_OBJECT_COST", it.toString())
            }
            if (card.cardSet == "1453" && card.type == "MINION") put("BATTLECRY", "0")
            card.printedTavernAbilities.forEach { put(it, "1") }
            card.tavernPremium?.let { put("PREMIUM", it.toString()) }
            card.tavernForm?.let { put(it.tag, it.dbfId.toString()) }
            card.tavernForm?.baseCardId?.let { put("TAVERN_BASE_CARD_ID", it) }
            if (twinspellCopy != null && reasons.isEmpty()) put("TWINSPELL", "1")
            putAll(tags)
        }
        return CardRuleDefinition(
            card.cardId, baseTags, auras + abilities.map { it.definition },
            reasons.toSet(), card.races, card.tavernForm?.goldenCardId,
            card.dbfId?.takeIf { it > 0 && card.type == "BATTLEGROUND_TRINKET" },
            twinspellCopy = twinspellCopy.takeIf { reasons.isEmpty() }, tavernSpellDbfId = card.tavernSpellDbfId,
            requiresBoardSpace = requiresBoardSpace && reasons.isEmpty()
        )
    }
}

internal class ParsedAbility(val kind: String, val definition: AbilityDefinition) {
    val selections: List<String>
        get() = definition.targets.map {
            val optional = if (it.optionalWhenNoCandidates) ", optionalWhenNoCandidates = true" else ""
            val key = if (it.key == "target") "" else "key = ${kotlinString(it.key)}, "
            val count = (if (it.minCount == 1) "" else ", minCount = ${it.minCount}") +
                (if (it.maxCount == 1) "" else ", maxCount = ${it.maxCount}")
            val fewer = if (it.allowFewerWhenInsufficient) ", allowFewerWhenInsufficient = true" else ""
            "target(${key}candidates = ${it.candidates.source()}$count$optional$fewer)"
        }

    val effects: List<String> get() = definition.program.sourceLines()
    val parameters: String
        get() = definition.trigger?.let {
            val policy = if (it.sourcePolicy == TriggerSourcePolicyEnum.SNAPSHOT) ""
            else ", sourcePolicy = TriggerSourcePolicyEnum.${it.sourcePolicy}"
            ", EventKindEnum.${it.event}, ${it.condition.source()}$policy"
        }.orEmpty()
}
