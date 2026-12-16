package club.xiaojiawei.hs.generator

import club.xiaojiawei.hs.sdk.cards.EntitySelector
import club.xiaojiawei.hs.sdk.cards.IntValue

/**
 * 酒馆按整局施法次数成长的法术描述
 * @author 肖嘉威
 * @date 2026/11/22 05:48
 */
internal object SpellCountGrammar {
    fun primary(card: DatabaseCard, tokens: List<CardToken>): List<CardToken>? {
        if (card.cardSet != "1453" || card.type !in setOf("SPELL", "MINION")) return null
        val split = tokens.indexOfFirst { it.kind == TokenKindEnum.ALTERNATIVE }
        if (split < 0 || tokens.drop(split + 1).any { it.kind == TokenKindEnum.ALTERNATIVE }) return null
        val interval = card.scriptStats["TAG_SCRIPT_DATA_NUM_1"]?.takeIf { it > 0 } ?: return null
        val primary = tokens.take(split)
        val display = tokens.drop(split + 1).dropLast(1)
        val progressSlot = if (card.type == "MINION") 2 else 0
        val condition = words("（在本局对战中，你每施放${interval}个法术都会提升！）")
        val progress = words("（施放{$progressSlot}/${interval}个法术即可提升！）")
        if (primary.takeLast(condition.size).map { it.text } != condition || display.takeLast(progress.size)
                .map { it.text } != progress ||
            primary.dropLast(condition.size).map { it.text } != display.dropLast(progress.size)
                .map { it.text }) return null
        return primary + tokens.last()
    }

    fun parse(card: DatabaseCard, tokens: List<CardToken>): CardSyntax? {
        val primary = primary(card, tokens) ?: return null
        if (card.type == "MINION") return CardTextGrammar(primary, "MINION", battlegrounds = true).parse()
        val interval = card.scriptStats.getValue("TAG_SCRIPT_DATA_NUM_1")
        val note = primary.indexOfLast { it.kind == TokenKindEnum.OPEN_PAREN }
        val syntax = CardTextGrammar(primary.take(note) + primary.last(), "SPELL", battlegrounds = true).parse()
        val ability = syntax.abilities.singleOrNull()?.takeIf { it.kind == "onPlay" } ?: return null
        val duration = ability.effects.singleOrNull() as? EffectSyntax.UntilNextRecruit ?: return null
        val buff = duration.effects.singleOrNull() as? EffectSyntax.ScriptStatBuff ?: return null
        val stat = IntValue.Tag(EntitySelector.Self, "TAG_SCRIPT_DATA_NUM_2")
        if (buff.attack != stat || buff.health != stat || buff.multiplier != null || buff.target.type != TargetTypeEnum.MINION ||
            buff.target.mode != TargetModeEnum.CHOSEN || buff.target.count != 1
        ) return null
        return syntax.copy(
            abilities = listOf(
                ability.copy(
                    effects = listOf(
                        EffectSyntax.BuffPerSpellsCast(
                            buff.target,
                            interval
                        )
                    )
                )
            )
        )
    }

    private fun words(text: String) = CardTextLexer.tokenize(text).dropLast(1).map { it.text }
}
