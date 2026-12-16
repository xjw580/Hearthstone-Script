/**
 * 提供资源包与对象切片的二进制读取操作。
 *
 * @author 肖嘉威
 * @date 2026/10/26
 */
package club.xiaojiawei.hs.extractor.unity

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** 读取范围受资源包或对象切片边界限制，避免异常长度越界。 */
internal class BinaryReader(bytes: ByteArray, order: ByteOrder = ByteOrder.BIG_ENDIAN) {
    private val buffer = ByteBuffer.wrap(bytes).order(order)
    var position: Int
        get() = buffer.position()
        set(value) { require(value in 0..buffer.limit()) { "Offset outside asset: $value" }; buffer.position(value) }
    val remaining: Int get() = buffer.remaining()
    var order: ByteOrder
        get() = buffer.order()
        set(value) { buffer.order(value) }
    fun u8(): Int = buffer.get().toInt() and 255
    fun i16(): Short = buffer.short
    fun u16(): Int = i16().toInt() and 65535
    fun i32(): Int = buffer.int
    fun u32(): Long = i32().toLong() and 0xffffffffL
    fun i64(): Long = buffer.long
    fun f32(): Float = buffer.float
    fun f64(): Double = buffer.double
    fun skip(count: Int) { require(count >= 0 && count <= remaining); position += count }
    fun align(boundary: Int = 4) { position = (position + boundary - 1) and -boundary }
    fun bytes(count: Int): ByteArray {
        require(count >= 0 && count <= remaining) { "Invalid byte count $count, remaining $remaining" }
        return ByteArray(count).also(buffer::get)
    }
    fun cString(): String {
        val start = position
        while (remaining > 0) {
            if (u8() == 0) {
                val end = position
                position = start
                val result = bytes(end - start - 1).toString(Charsets.UTF_8)
                position = end
                return result
            }
        }
        error("Unterminated asset string")
    }
    fun string(): String = bytes(i32()).toString(Charsets.UTF_8).also { align() }
    fun count(max: Int = 1_000_000): Int = i32().also { require(it in 0..max) { "Invalid array count $it" } }
}

internal fun Long.checkedInt(): Int = toInt().also { require(this in 0..Int.MAX_VALUE.toLong()) { "Asset too large: $this" } }
