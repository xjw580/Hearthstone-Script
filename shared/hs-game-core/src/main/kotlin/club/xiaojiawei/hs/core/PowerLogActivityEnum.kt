package club.xiaojiawei.hs.core

/**
 * Power 日志中能确认对局创建、推进或结束的权威记录。
 * @author 肖嘉威
 * @date 2026/11/22 15:55
 */
enum class PowerLogActivityEnum {
    CREATED, OPENING, IN_PROGRESS, ENDED;

    companion object {
        private val gameTag =
            Regex("""TAG_CHANGE\s+Entity=(.+?)\s+tag=(STEP|TURN|STATE|MULLIGAN_STATE)\s+value=(\S+)(?:\s.*)?""")
        private val actionBlock = Regex("""BLOCK_START\s+BlockType=(?:PLAY|ATTACK)\s+Entity=\S.*""")
        private val openingChoices =
            Regex("""(?:[DWEI] +[0-9:.]+ +)?GameState(?: +\[[^\[\]\r\n]+])?(?: +\([\w.]+\))?\.DebugPrintEntityChoices\(\)\s*-\s*id=\d+\s+Player=.+?\s+.*\bChoiceType=MULLIGAN(?:\s.*)?""")

        internal fun observe(
            previous: PowerLogActivityEnum?,
            text: String,
            gameEntityId: () -> Int?
        ): PowerLogActivityEnum? {
            if ("ChoiceType=MULLIGAN" in text && openingChoices.matches(text.trim())) return previous ?: OPENING
            if (!text.contains("PowerTaskList")) return previous
            val envelope = PowerLogStart.envelope.matchEntire(text.trim()) ?: return previous
            if (envelope.groupValues[1] != "PowerTaskList") return previous
            val content = envelope.groupValues[2].trim()
            if (content == "CREATE_GAME" || content.startsWith("CREATE_GAME ")) return CREATED
            if (actionBlock.matches(content)) return if (previous == ENDED) ENDED else IN_PROGRESS
            val (entity, tag, value) = gameTag.matchEntire(content)?.destructured ?: return previous
            if (tag == "MULLIGAN_STATE" && value == "INPUT") return previous ?: OPENING
            if (entity != "GameEntity" && !entity.startsWith("[entityName=GameEntity ") &&
                (entity.toIntOrNull() == null || entity.toIntOrNull() != gameEntityId())
            ) return previous
            return when (tag) {
                "TURN" -> if (previous != ENDED && (value.toIntOrNull() ?: 0) > 1) IN_PROGRESS else previous
                "STEP" -> when (value) {
                    "FINAL_GAMEOVER" -> ENDED
                    "BEGIN_MULLIGAN" -> previous ?: OPENING
                    "MAIN_READY", "MAIN_START", "MAIN_ACTION", "MAIN_END" -> if (previous == ENDED) ENDED else IN_PROGRESS
                    else -> previous
                }

                "STATE" -> if (value == "COMPLETE") ENDED else previous
                else -> previous
            }
        }
    }
}
