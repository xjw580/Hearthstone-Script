package club.xiaojiawei.hs.generator

import club.xiaojiawei.hs.generator.TokenKindEnum.*

/**
 * 腐蚀声明与对应印刷形态的属性匹配
 * @author 肖嘉威
 * @date 2026/11/22 17:25
 */
internal data class CorruptUpgrade(
    val attack: Int = 0, val health: Int = 0, val cost: Int? = null, val keyword: String? = null,
    val abilityOrders: List<List<AbilitySyntax>>? = null,
) {
    fun matches(source: DatabaseCard, base: CardSyntax, candidate: DatabaseCard): Boolean {
        if (source.cardId == candidate.cardId || source.name == null || source.name != candidate.name ||
            source.type != candidate.type || source.cardSet != candidate.cardSet || source.races != candidate.races ||
            source.cardClass != candidate.cardClass || candidate.cost != (cost ?: source.cost) ||
            source.attack?.toLong()?.plus(attack) != candidate.attack?.toLong() ||
            source.health?.toLong()?.plus(health) != candidate.health?.toLong()) return false
        val tokens = CardTextLexer.tokenize(candidate.text.orEmpty())
        if (tokens.none { it.kind == CORRUPTED } || tokens.any { it.kind == CORRUPT }) return false
        val upgraded = try {
            CardTextGrammar(tokens, candidate.type).parse()
        } catch (_: CardSyntaxException) {
            return false
        }
        val keywords = base.keywords + ("已腐蚀" to 1) + listOfNotNull(keyword?.let { it to 1 })
        return (abilityOrders ?: listOf(base.abilities)).any { abilities ->
            base.copy(keywords = keywords, abilities = abilities, corruptUpgrade = null) == upgraded
        }
    }

    companion object {
        private val stats = Regex("""\+(\d+)/(?:\+)?(\d+)""")
        private val singleStat = Regex("""\+(\d+)(攻击力|生命值)""")
        private val newCost = Regex("""法力值消耗为[（(](\d+)[）)]点""")

        fun parse(tokens: List<CardToken>, type: String?): CardSyntax? {
            val index = tokens.indices.firstOrNull { tokens[it].kind == CORRUPT && tokens.getOrNull(it + 1)?.kind == COLON }
                ?: return null
            val marker = tokens[index]
            val body = tokens.drop(index + 2).dropLastWhile { it.kind == PERIOD || it.kind == EOF }
            val text = body.joinToString("") { it.text }.removePrefix("本随从")
            val original = tokens.take(index).dropLastWhile { it.kind == COMMA || it.kind == PERIOD }
            val base = CardTextGrammar(original + tokens.last(), type).parse()
            val upgrade = parseModifier(text)?.takeIf { type != "SPELL" } ?: upgradedAbility(base, original, body, type)
                ?: throw CardSyntaxException(marker, "需要可验证的腐蚀形态属性、费用、关键字或能力")
            return base.copy(corruptUpgrade = upgrade)
        }

        private fun upgradedAbility(base: CardSyntax, original: List<CardToken>, body: List<CardToken>, type: String?): CorruptUpgrade? {
            val ability = base.abilities.singleOrNull()?.takeIf { it.kind in setOf("onPlay", "battlecry") } ?: return null
            val effect = ability.effects.singleOrNull() ?: return null
            val kinds = body.map { it.kind }
            if (effect is EffectSyntax.Choose && type == "MINION" && body.joinToString("") { it.text } == "同时拥有两种效果") {
                if (effect.branches.size != 2) return null
                val orders = listOf(effect.branches, effect.branches.asReversed()).map { order ->
                    listOf(AbilitySyntax("battlecry", order.flatMap { it.effects }))
                }
                return CorruptUpgrade(abilityOrders = orders)
            }
            val variants = when {
                effect is EffectSyntax.Damage && kinds == listOf(INSTEAD, NUMBER, MEASURE) && body.last().text == "点" ->
                    listOf(effect.copy(amount = AmountSyntax.Constant(body[1].number ?: return null)))
                effect is EffectSyntax.Summon && kinds == listOf(SUMMON, NUMBER, MEASURE) && body.last().text == "个" ->
                    listOf(effect.copy(count = body[1].number ?: return null))
                effect is EffectSyntax.Buff && kinds == listOf(INSTEAD, PLUS, NUMBER, SLASH, PLUS, NUMBER) &&
                        effect.stats.keys == setOf("ATK", "HEALTH") ->
                    listOf(effect.copy(stats = mapOf("ATK" to (body[2].number ?: return null), "HEALTH" to (body[5].number ?: return null))))
                else -> {
                    val text = body.joinToString("") { it.text }
                    val originalText = original.joinToString("") { it.text }
                    val replacement = when {
                        effect is EffectSyntax.DrawFiltered && text.startsWith("使其") -> originalText + "并" + text
                        effect is EffectSyntax.Heal && ability.kind == "battlecry" && text.startsWith("改为造成") ->
                            "战吼：" + text.removePrefix("改为")
                        effect is EffectSyntax.Destroy && text.startsWith("消灭所有") -> text
                        effect is EffectSyntax.SummonRandomMinion && text.startsWith("改为召唤法力值消耗为") ->
                            "随机召唤一个" + text.removePrefix("改为召唤")
                        effect is EffectSyntax.Buff && text.startsWith("并获得") -> originalText + "。" + text.removePrefix("并")
                        body.firstOrNull()?.kind == JOIN -> originalText + "，" + text
                        effect is EffectSyntax.ShuffleIntoDeck && body.firstOrNull()?.kind == DRAW -> originalText + "，" + text
                        else -> return null
                    }
                    val rendered = CardTextGrammar(CardTextLexer.tokenize(replacement), type).parse()
                    if (rendered.auras != base.auras || rendered.overload != base.overload || rendered.corruptUpgrade != null ||
                        rendered.keywords.any { (keyword, count) -> base.keywords[keyword] != count } ||
                        rendered.abilities.isEmpty() || rendered.abilities.any { it.kind != ability.kind }) return null
                    return CorruptUpgrade(abilityOrders = listOf(rendered.abilities))
                }
            }
            return CorruptUpgrade(abilityOrders = listOf(listOf(ability.copy(effects = variants))))
        }

        private fun parseModifier(text: String): CorruptUpgrade? {
            newCost.matchEntire(text)?.let { return CorruptUpgrade(cost = it.groupValues[1].toIntOrNull() ?: return null) }
            if (!text.startsWith("获得")) return null
            val modifiers = text.removePrefix("获得").split("和")
            val keyword = modifiers.last().takeIf { it in gainKeywords }
            val values = if (keyword == null) modifiers else modifiers.dropLast(1)
            if (values.isEmpty()) return CorruptUpgrade(keyword = keyword)
            val value = values.singleOrNull() ?: return null
            stats.matchEntire(value)?.let { pair ->
                val attack = pair.groupValues[1].toIntOrNull() ?: return null
                val health = pair.groupValues[2].toIntOrNull() ?: return null
                return CorruptUpgrade(attack, health, keyword = keyword)
            }
            val single = singleStat.matchEntire(value) ?: return null
            val amount = single.groupValues[1].toIntOrNull() ?: return null
            return if (single.groupValues[2] == "攻击力") CorruptUpgrade(attack = amount, keyword = keyword)
            else CorruptUpgrade(health = amount, keyword = keyword)
        }

        private val gainKeywords = setOf("突袭", "嘲讽", "剧毒", "吸血", "潜行")
    }
}
