/**
 * 从战网安装元数据读取炉石客户端的完整版本号。
 *
 * @author 肖嘉威
 * @date 2026/10/26
 */
package club.xiaojiawei.hs.extractor

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.Path

class HearthstoneVersionReader(gameDirectory: Path) {
    private val metadata = gameDirectory.resolve(".product.db")

    /** 读取 protobuf 字段 4 → 1 → 7，保留版本号中的全部分段。 */
    fun read(): String {
        var data = Files.readAllBytes(metadata)
        var location = metadata.toString()
        for (field in listOf(4, 1, 7)) {
            data = WireReader(data, location).bytes(field)
                ?: throw IOException("$location 缺少字段 $field")
            location += ".$field"
        }
        val version = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(data)).toString()
        } catch (error: CharacterCodingException) {
            throw IOException("$location 不是有效的 UTF-8 版本文本", error)
        }
        if (version.isEmpty()) throw IOException("$location 的版本号为空")
        return version
    }

    /** 仅解释字段边界；未使用的字段按其 wire type 跳过。 */
    private class WireReader(private val data: ByteArray, private val location: String) {
        private var position = 0

        fun bytes(wanted: Int): ByteArray? {
            var result: ByteArray? = null
            while (position < data.size) {
                val tag = tag()
                val field = (tag ushr 3).toInt()
                val wireType = (tag and 7).toInt()
                if (field == wanted) {
                    if (wireType != 2) invalid("字段 $field 应为长度限定类型，实际为 $wireType")
                    val size = length()
                    result = data.copyOfRange(position, position + size)
                    position += size
                } else {
                    skip(field, wireType)
                }
            }
            return result
        }

        private fun tag(): Long = varint().also {
            if (it <= 0 || it > 0xffff_ffffL || it ushr 3 == 0L) invalid("字段标记无效")
        }

        private fun varint(): Long {
            var value = 0L
            for (index in 0 until 10) {
                if (position == data.size) invalid("varint 被截断")
                val byte = data[position++].toInt() and 255
                if (index == 9 && byte > 1) invalid("varint 超过 64 位")
                value = value or ((byte and 127).toLong() shl (index * 7))
                if (byte and 128 == 0) return value
            }
            invalid("varint 未结束")
        }

        private fun length(): Int {
            val length = varint()
            if (length < 0 || length > data.size - position) invalid("字段长度超出消息边界")
            return length.toInt()
        }

        private fun advance(count: Int) {
            if (count > data.size - position) invalid("定长字段被截断")
            position += count
        }

        private fun skip(field: Int, wireType: Int) {
            when (wireType) {
                0 -> varint()
                1 -> advance(8)
                2 -> advance(length())
                3 -> {
                    while (position < data.size) {
                        val tag = tag()
                        val nestedField = (tag ushr 3).toInt()
                        val nestedType = (tag and 7).toInt()
                        if (nestedType == 4) {
                            if (nestedField != field) invalid("分组结束字段不匹配")
                            return
                        }
                        skip(nestedField, nestedType)
                    }
                    invalid("分组字段未结束")
                }
                4 -> invalid("出现未配对的分组结束标记")
                5 -> advance(4)
                else -> invalid("不支持的 wire type $wireType")
            }
        }

        private fun invalid(reason: String): Nothing =
            throw IOException("$location 的 protobuf 数据无效（偏移 $position）：$reason")
    }
}
