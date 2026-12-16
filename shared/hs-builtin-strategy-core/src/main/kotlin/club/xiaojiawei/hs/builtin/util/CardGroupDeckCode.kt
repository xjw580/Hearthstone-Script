package club.xiaojiawei.hs.builtin.util

import club.xiaojiawei.hs.sdk.CardDefinitions
import java.io.ByteArrayOutputStream
import java.util.Base64

/**
 * 卡牌组与炉石卡组代码之间的转换。
 * @author 肖嘉威
 * @date 2026/11/6 20:52
 */
object CardGroupDeckCode {
    fun decode(code: String, name: String, catalog: CardDefinitions): Result<RadicalSettings.CardGroup> = runCatching {
        val bytes = Base64.getDecoder().decode(code.trim())
        var position = 0
        fun read(): Int {
            var value = 0L
            for (shift in 0..28 step 7) {
                if (position >= bytes.size) throw IllegalArgumentException("卡组代码不完整")
                val byte = bytes[position++].toInt() and 255
                value = value or ((byte and 127).toLong() shl shift)
                if (byte and 128 == 0 && value <= Int.MAX_VALUE) return value.toInt()
            }
            throw IllegalArgumentException("卡组代码中的整数无效")
        }
        fun count(): Int = read().also { if (it > bytes.size) throw IllegalArgumentException("卡组代码中的数量无效") }
        if (read() != 0 || read() != 1) throw IllegalArgumentException("卡组代码格式无效")
        read()
        repeat(count()) { read() }
        val cards = mutableListOf<RadicalSettings.CardWeight>()
        for (copies in 1..3) repeat(count()) {
            val id = read()
            val amount = if (copies == 3) count() else copies
            val card = catalog.byDbfId(id).firstOrNull() ?: throw IllegalArgumentException("卡库中不存在卡牌：$id")
            repeat(amount) {
                cards += RadicalSettings.CardWeight(card.cardId, card.name.orEmpty(),
                    changeWeight = if (card.cost == null || card.cost!! > 2) -1.0 else 0.0,
                    play = listOfNotNull(RadicalTargets.infer(card.text.orEmpty())))
            }
        }
        RadicalSettings.CardGroup(name, cards = cards)
    }

    fun encode(group: RadicalSettings.CardGroup, catalog: CardDefinitions): Result<String> = runCatching {
        val counts = group.cards.map { card ->
            catalog.byCardId(card.cardId).firstOrNull()?.dbfId
                ?: throw IllegalArgumentException("无法导出没有数据库编号的卡牌：${card.cardId}")
        }.groupingBy { it }.eachCount().toSortedMap()
        if (counts.isEmpty()) throw IllegalArgumentException("卡牌组为空")
        val bytes = ByteArrayOutputStream()
        fun write(value: Int) {
            var remaining = value
            while (remaining >= 128) { bytes.write((remaining and 127) or 128); remaining = remaining ushr 7 }
            bytes.write(remaining)
        }
        write(0); write(1); write(1); write(0)
        for (copies in 1..3) {
            val selected = counts.filterValues { if (copies == 3) it > 2 else it == copies }
            write(selected.size)
            for ((id, count) in selected) { write(id); if (copies == 3) write(count) }
        }
        Base64.getEncoder().encodeToString(bytes.toByteArray())
    }
}
