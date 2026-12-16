package club.xiaojiawei.hs.generator

import club.xiaojiawei.hs.api.CardRaceEnum
import club.xiaojiawei.hs.generator.DatabaseCardRules.ParsedDatabaseCard
import club.xiaojiawei.hs.sdk.ApiVersion
import club.xiaojiawei.hs.sdk.cards.RuleCondition
import java.io.IOException
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * 将卡牌规则渲染为 Kotlin 源码和识别报告
 * @author 肖嘉威
 * @date 2026/11/26 12:44
 */
internal object RuleSourceGenerator {
    fun generate(
        database: RuleDatabase,
        packageName: String,
        cardIds: Set<String>,
        collectCatalogueIssues: Boolean,
    ): RuleSourceBundle {
        val reserved = setOf(
            "as", "break", "class", "continue", "do", "else", "false", "for", "fun", "if",
            "in", "interface", "is", "null", "object", "package", "return", "super", "this", "throw", "true",
            "try", "typealias", "typeof", "val", "var", "when", "while", "_"
        )
        if (!Regex("[A-Za-z_][A-Za-z_0-9]*(\\.[A-Za-z_][A-Za-z_0-9]*)*").matches(packageName) ||
            packageName.split('.').any { it in reserved }
        ) {
            throw IOException("无效的 Kotlin 包名：$packageName")
        }
        val issues = mutableListOf<CatalogueIssue>()
        val (sources, report) = renderSources(
            database.parseCards(cardIds, skippedIssues = issues.takeIf { collectCatalogueIssues && cardIds.isEmpty() }),
            packageName,
        )
        if (collectCatalogueIssues) {
            for (card in report.cards) {
                if (card.catalogueIssues.isNotEmpty()) issues += CatalogueIssue(
                    card.cardId,
                    card.name,
                    card.text,
                    card.catalogueIssues
                )
            }
        }
        return RuleSourceBundle(sources, report, issues.sortedBy { it.cardId })
    }

    private fun renderSources(
        cards: List<ParsedDatabaseCard>,
        packageName: String,
    ): GeneratedSources {
        val date = ZonedDateTime.now(ZoneId.of("Asia/Hong_Kong")).format(DateTimeFormatter.ofPattern("yyyy/M/d HH:mm"))
        val header = """
            package $packageName

            import club.xiaojiawei.hs.api.CardRaceEnum
            import club.xiaojiawei.hs.api.CardTypeEnum
            import club.xiaojiawei.hs.sdk.cards.*

            /**
             * 插件卡牌规则
             * @author 肖嘉威
             * @date $date
             */

        """.trimIndent()
        val sources = linkedMapOf<String, String>()
        val parsed = cards.map { it.rule }
        val chunks = cards.chunked(100)
        chunks.forEachIndexed { index, chunk ->
            val name = "CardRules${index + 1}"
            val source = buildString {
                append(header)
                appendLine("internal object $name {")
                appendLine("    val RULES = ruleSet(\"database-$name\") {")
                chunk.forEach { (card, parsedCard) -> append(renderCard(card, parsedCard, card.races)) }
                appendLine("    }")
                appendLine("}")
            }
            sources["$name.kt"] = source
        }
        val source = buildString {
            append(header)
            appendLine("object GeneratedCardRules {")
            appendLine("    const val MINIMUM_API_REVISION = ${ApiVersion.BASELINE_API_REVISION}")
            appendLine("    val RULES = ruleSet(\"database\") {")
            chunks.indices.forEach { appendLine("        include(CardRules${it + 1}.RULES)") }
            appendLine("    }")
            appendLine("}")
        }
        sources["GeneratedCardRules.kt"] = source
        val report = GenerationReport(
            cards.size, parsed.count { it.reasons.isEmpty() },
            parsed.count { it.reasons.isNotEmpty() }, cards.map { (card, parsedCard) ->
                CardReport(
                    card.cardId, card.name, card.text,
                    if (parsedCard.reasons.isEmpty()) "generated" else "unsupported", parsedCard.reasons,
                    parsedCard.syntaxParsed, parsedCard.failureStage, parsedCard.catalogueIssues
                )
            }, parsed.count { it.syntaxParsed })
        return GeneratedSources(sources, report)
    }

    private fun renderCard(card: DatabaseCard, parsed: ParsedCard, races: Set<CardRaceEnum>?): String = buildString {
        appendLine("        card(${kotlinString(card.cardId)}) {")
        val base = mutableListOf(kotlinString(card.type ?: "UNKNOWN"))
        card.cost?.let { base += "cost = $it" }
        card.attack?.let { base += "attack = $it" }
        card.health?.let { base += "health = $it" }
        appendLine("            base(${base.joinToString()})")
        if (card.type == "BATTLEGROUND_TRINKET")
            card.dbfId?.takeIf { it > 0 }?.let { appendLine("            tavernTrinket($it)") }
        card.tavernSpellDbfId?.let { appendLine("            tavernSpell($it)") }
        races?.let {
            appendLine(
                "            baseRaces(${
                    it.sortedBy(CardRaceEnum::name).joinToString { race -> "CardRaceEnum.${race.name}" }
                })"
            )
        }
        card.spellSchool?.let { appendLine("            baseTag(\"SPELL_SCHOOL\", \"$it\")") }
        card.rarity?.let { appendLine("            baseTag(\"RARITY\", \"$it\")") }
        card.cardClass?.let { appendLine("            baseTag(\"CLASS\", \"$it\")") }
        card.multipleClasses?.let { appendLine("            baseTag(\"MULTIPLE_CLASSES\", \"$it\")") }
        if ("SECRET" !in parsed.tags) card.secret?.let { appendLine("            baseTag(\"SECRET\", \"$it\")") }
        for (tag in card.printedTavernAbilities.sorted()) if (tag !in parsed.tags) appendLine(
            "            baseTag(${
                kotlinString(
                    tag
                )
            }, \"1\")"
        )
        card.tavernTier?.let { appendLine("            baseTag(\"TECH_LEVEL\", \"$it\")") }
        card.tavernActivationCost?.let {
            appendLine("            baseTag(\"INTERACTABLE_OBJECT\", \"1\")")
            appendLine("            baseTag(\"INTERACTABLE_OBJECT_COST\", \"$it\")")
        }
        card.tavernPremium?.let { appendLine("            baseTag(\"PREMIUM\", \"$it\")") }
        card.tavernForm?.let { form ->
            appendLine("            baseTag(${kotlinString(form.tag)}, \"${form.dbfId}\")")
            form.goldenCardId?.let { appendLine("            tavernGoldenCard(${kotlinString(it)})") }
            form.baseCardId?.let { appendLine("            baseTag(\"TAVERN_BASE_CARD_ID\", ${kotlinString(it)})") }
        }
        parsed.tags.forEach { (key, value) -> appendLine("            baseTag(${kotlinString(key)}, ${kotlinString(value)})") }
        parsed.declarations.forEach { appendLine("            $it") }
        parsed.abilities.forEach { ability ->
            appendLine("            ${ability.kind}(${kotlinString(ability.definition.id)}${ability.parameters}) {")
            if (ability.definition.condition != RuleCondition.Always)
                appendLine("                condition = ${ability.definition.condition.source()}")
            if (ability.definition.activeZones != setOf("PLAY"))
                appendLine(
                    "                activeIn(${
                        ability.definition.activeZones.sorted().joinToString { kotlinString(it) }
                    })"
                )
            ability.definition.memoryDefaults.forEach { (key, initial) ->
                appendLine("                memory(${kotlinString(key)}, $initial)")
            }
            ability.selections.forEach { appendLine("                $it") }
            appendLine("                effect {")
            ability.effects.forEach { appendLine("                    $it") }
            appendLine("                }")
            appendLine("            }")
        }
        parsed.reasons.forEach { appendLine("            unsupported(${kotlinString(it)})") }
        appendLine("        }")
    }

    private data class GeneratedSources(val sources: Map<String, String>, val report: GenerationReport)
}

/**
 * 尚未写入文件或编译的规则源码和报告
 */
data class RuleSourceBundle(
    val sources: Map<String, String>,
    val report: GenerationReport,
    val catalogueIssues: List<CatalogueIssue>,
)

data class GenerationReport(
    val total: Int,
    val generated: Int,
    val unsupported: Int,
    val cards: List<CardReport>,
    val parsed: Int,
)

data class CardReport(
    val cardId: String,
    val name: String?,
    val text: String?,
    val status: String,
    val reasons: List<String>,
    val parsed: Boolean,
    val failureStage: String?,
    val catalogueIssues: List<String> = emptyList(),
)
