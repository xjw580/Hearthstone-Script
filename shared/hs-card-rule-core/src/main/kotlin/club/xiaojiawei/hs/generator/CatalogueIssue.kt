package club.xiaojiawei.hs.generator

/**
 * 卡库条目及其缺失或占位资料
 * @author 肖嘉威
 * @date 2026/11/21 23:47
 */
data class CatalogueIssue(
    val cardId: String,
    val name: String?,
    val text: String?,
    val reasons: List<String>,
) {
    companion object {
        private val displayMarkup = Regex("""</?[bi]>|\[x]|&nbsp;|\s+""")
        private val parameterOnly = Regex("""(?:\{\d+\})+""")
        private val questionMarks = Regex("[?？]+")
        private val placeholderText = Regex(
            """敬请期待[！!]?|待定|尚未导入。仅用于新核心卡牌的插画/特效预览。|只是用来占位的，真的。""" +
                    """|(?:虚拟关联|占位关联)[A-Za-z0-9_]+|[A-Za-z0-9_]+占位效果"""
        )
        private val effectTypes = setOf(
            "SPELL", "BATTLEGROUND_SPELL", "BATTLEGROUND_TRINKET", "HERO_POWER", "LOCATION",
            "BATTLEGROUND_ANOMALY", "BATTLEGROUND_QUEST_REWARD", "LETTUCE_ABILITY",
        )

        internal fun fromDescription(cardId: String, name: String?, type: String?, text: String?): CatalogueIssue? {
            val description = text.orEmpty().replace(displayMarkup, "")
            val title = name.orEmpty().trim()
            val reason = when {
                questionMarks.matches(description) || placeholderText.matches(description) -> "卡库占位条目"
                description.isEmpty() && (questionMarks.matches(title) || title == "[TEMP]" ||
                        title.startsWith("Template Card ")) -> "卡库占位条目"
                (title.contains("占位") || title.endsWith(" Dummy") || title.endsWith(" Dummy FX")) &&
                        (description.isEmpty() || description.startsWith("DummyHookUp") || description.startsWith("HoldstheFXfor") ||
                                description.startsWith("Itisadummycardfor") || description.contains("保留效果") ||
                                description.contains("保留附加效果") || description.endsWith("保留占位效果")) -> "卡库占位条目"
                parameterOnly.matches(description) -> "效果描述只有未填充的参数"
                type.isNullOrBlank() -> "缺少卡牌类型"
                description.isEmpty() && type in effectTypes -> "缺少可解析的效果描述"
                else -> return null
            }
            return CatalogueIssue(cardId, name, text, listOf(reason))
        }
    }
}
