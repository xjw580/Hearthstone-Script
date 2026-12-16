/**
 * 将 Unity 纹理像素解码为标准图像。
 *
 * @author 肖嘉威
 * @date 2026/10/26
 */
package club.xiaojiawei.hs.extractor.unity

import be.twofold.tinybcdec.BlockDecoder
import java.awt.image.BufferedImage
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal object TextureDecoder {
    fun decode(fields: Map<String, Any?>, bundle: UnityBundle): BufferedImage {
        val width = fields.number("m_Width").checkedInt()
        val height = fields.number("m_Height").checkedInt()
        require(width in 1..16384 && height in 1..16384 && width.toLong() * height <= 64_000_000) {
            "Invalid texture dimensions $width x $height"
        }
        val format = fields.number("m_TextureFormat").toInt()
        val stream = fields["m_StreamData"]?.asFields()
        val data = if (stream != null && stream.number("size") > 0) {
            bundle.stream(stream.text("path"), stream.number("offset"), stream.number("size").checkedInt())
        } else fields["image data"] as? ByteArray ?: error("Texture has no image data")
        val pixels = when (format) {
            10, 12, 25 -> {
                // 解码器按调用创建：TinyBCDec 会复用内部状态，不支持共享实例并发访问。
                val decoder = when (format) {
                    10 -> BlockDecoder.bc1(true)
                    12 -> BlockDecoder.bc3()
                    else -> BlockDecoder.bc7()
                }
                require(data.size >= decoder.encodedByteSize(width, height)) { "Truncated BC texture" }
                val decoded = decoder.decode(ByteBuffer.wrap(data), width, height).order(ByteOrder.LITTLE_ENDIAN)
                IntArray(width * height).also { decoded.asIntBuffer().get(it) }
            }
            3, 4, 7 -> {
                val step = when (format) { 3 -> 3; 4 -> 4; else -> 2 }
                require(data.size >= width * height * step) { "Truncated RGB texture" }
                IntArray(width * height) { index ->
                    val start = index * step
                    fun byte(at: Int) = data[start + at].toInt() and 255
                    if (format == 7) {
                        val value = byte(0) or (byte(1) shl 8)
                        val r = value ushr 11
                        val g = (value ushr 5) and 63
                        val b = value and 31
                        (255 shl 24) or (((r shl 3) or (r ushr 2)) shl 16) or
                            (((g shl 2) or (g ushr 4)) shl 8) or ((b shl 3) or (b ushr 2))
                    } else {
                        ((if (format == 4) byte(3) else 255) shl 24) or
                            (byte(0) shl 16) or (byte(1) shl 8) or byte(2)
                    }
                }
            }
            else -> error("Unsupported Unity TextureFormat $format (${fields["m_Name"]})")
        }
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        // Unity 纹理原点位于左下角，PNG 与 AWT 的原点位于左上角。
        for (y in 0 until height) image.setRGB(0, height - y - 1, width, 1, pixels, y * width, width)
        return image
    }
}
