package club.xiaojiawei.hs.common.vision

import java.io.DataInput
import java.io.IOException

/**
 * HSTM 图像模板的尺寸及去均值灰度数据。
 * @author 肖嘉威
 * @date 2026/11/26 12:51
 */
class HstmTemplates private constructor(val contentRatio: Float, val samples: List<Sample>) {
    class Sample internal constructor(
        val referenceHeight: Int,
        val width: Int,
        val height: Int,
        val centered: DoubleArray,
    ) {
        val energy = centered.sumOf { it * it }
    }

    companion object {
        private const val MAGIC = 0x4853544D
        const val FORMAT = 1

        fun read(input: DataInput, length: Long): HstmTemplates {
            if (input.readInt() != MAGIC) throw IOException("不是图像模板文件")
            val version = input.readInt()
            if (version != FORMAT) throw IOException("不支持的图像模板版本：$version")
            val ratio = input.readFloat()
            if (!ratio.isFinite() || ratio <= 0) throw IOException("无效的内容宽高比")
            val count = input.readInt()
            var remaining = length - 16
            if (count <= 0 || count.toLong() * 12 > remaining) throw IOException("无效的模板数量")
            val samples = List(count) {
                val referenceHeight = input.readInt()
                val width = input.readInt()
                val height = input.readInt()
                val pixels = width.toLong() * height
                remaining -= 12
                if (referenceHeight <= 0 || width < 8 || height < 8 || pixels > Int.MAX_VALUE || pixels > remaining / 8) {
                    throw IOException("模板文件尺寸错误或不完整")
                }
                remaining -= pixels * 8
                Sample(referenceHeight, width, height, DoubleArray(pixels.toInt()) { input.readDouble() }).also {
                    if (!it.energy.isFinite() || it.energy / pixels < 1.0) throw IOException("模板文件包含无效特征")
                }
            }
            return HstmTemplates(ratio, samples)
        }
    }
}
