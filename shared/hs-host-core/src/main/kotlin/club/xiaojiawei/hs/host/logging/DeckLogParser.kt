package club.xiaojiawei.hs.host.logging

import java.util.Base64

data class ParsedDeck(val name: String, val id: String, val code: String)

/**
 * Decks.log 的逐行组装器，不读取文件，也不把暂时 EOF 当成记录结束。
 *
 * Received 列表没有结束计数：首个完整记录替换旧列表，随后发布累计的完整记录。
 * 因此刷新过程可能只包含新列表的前几项，但不会发布缺字段的套牌或混入旧列表。
 * 空列表只有在后续非套牌日志明确结束该批次时才发布。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class DeckLogParser {
    private enum class ModeEnum { IDLE, RECEIVED, EDITING }

    private var mode = ModeEnum.IDLE
    private var pendingName: String? = null
    private var nameHasLogPrefix = false
    private var pendingId: String? = null
    private val received = linkedMapOf<String, ParsedDeck>()
    private var snapshot: List<ParsedDeck> = emptyList()

    /**
     * 输入通道更换时丢弃未完成上下文，已发布的完整记录保留到下次更新。
     */
    fun resetInput() {
        mode = ModeEnum.IDLE
        pendingName = null
        nameHasLogPrefix = false
        pendingId = null
        received.clear()
    }

    /**
     * 返回新的完整记录快照；null 表示本行尚未形成可发布的更新。
     */
    fun accept(line: String): List<ParsedDeck>? {
        val hasLogPrefix = LOG_PREFIX.containsMatchIn(line)
        if (pendingName != null && pendingId == null && nameHasLogPrefix && !hasLogPrefix) {
            pendingName += "\n$line"
            return null
        }
        val payload = LOG_PREFIX.replaceFirst(line, "").trim()
        when {
            payload.startsWith("Deck Contents Received") -> {
                resetInput()
                mode = ModeEnum.RECEIVED
                return null
            }
            payload.startsWith("Finished Editing Deck") -> {
                resetInput()
                mode = ModeEnum.EDITING
                return null
            }
        }
        if (mode == ModeEnum.IDLE || payload.isEmpty()) return null

        if (payload.startsWith("### ")) {
            check(pendingName == null) { "套牌记录尚未完成便收到下一个名称：$payload" }
            pendingName = payload.removePrefix("### ").trim()
            nameHasLogPrefix = hasLogPrefix
            pendingId = null
            return null
        }

        val name = pendingName
        val id = pendingId
        if (name != null && id == null) {
            val match = DECK_ID.matchEntire(payload)
            if (match != null) {
                pendingId = match.groupValues[1]
                return null
            }
        } else if (name != null && id != null) {
            val code = payload.removePrefix("# ")
            if (isDeckCode(code)) {
                val deck = ParsedDeck(name, id, code)
                pendingName = null
                pendingId = null
                snapshot = if (mode == ModeEnum.RECEIVED) {
                    received[deck.id] = deck
                    received.values.toList().asReversed()
                } else {
                    mode = ModeEnum.IDLE
                    if (snapshot.any { it.id == deck.id }) {
                        snapshot.map { if (it.id == deck.id) deck else it }
                    } else listOf(deck) + snapshot
                }
                return snapshot
            }
        }

        if (pendingName != null || payload.startsWith("#")) {
            throw IllegalArgumentException("套牌记录缺少字段或格式错误：$payload")
        }
        pendingName = null
        pendingId = null
        val emptyReceived = mode == ModeEnum.RECEIVED && received.isEmpty()
        resetInput()
        return if (emptyReceived) emptyList<ParsedDeck>().also { snapshot = it } else null
    }

    private fun isDeckCode(code: String): Boolean {
        if (code.isBlank()) return false
        return Base64.getDecoder().decode(code).isNotEmpty()
    }

    private companion object {
        val LOG_PREFIX = Regex("^[A-Z] \\d{2}:\\d{2}:\\d{2}\\.\\d+\\s+")
        val DECK_ID = Regex("# Deck ID: (\\d+)")
    }
}
