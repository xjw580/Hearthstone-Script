package club.xiaojiawei.hs.common.geometry

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import java.io.IOException

/**
 * 同一布局内来源和目标共用的采色修正表。
 * @author 肖嘉威
 * @date 2026/12/13 12:32
 */
class BandAdjustments private constructor(private val entries: Map<BandAdjustmentKey, BandAdjustment>) {
    val isEmpty: Boolean get() = entries.isEmpty()

    operator fun get(key: BandAdjustmentKey): BandAdjustment? = entries[key]

    fun sample(
        located: GameLayoutLocator.Located, type: String, state: String, viewport: PixelRect,
    ): PixelRect? {
        if (entries.isEmpty()) return located.sampleBand
        val key = located.adjustmentKey(type, state) ?: return null
        return located.adjustedBand(entries[key], viewport)
    }

    fun updated(key: BandAdjustmentKey, value: BandAdjustment?): BandAdjustments {
        require(value == null || value.valid) { "采色修正须使用有限数值和正的长度、厚度倍率" }
        return BandAdjustments(if (value == null) entries - key else entries + (key to value))
    }

    fun encode(): String {
        val root = mapper.createObjectNode()
        val array = root.putArray("bands")
        for ((key, value) in entries) {
            array.addObject()
                .put("type", key.type).put("model", key.model).put("state", key.state).put("edge", key.edge)
                .put("offsetLength", value.offsetLength).put("offsetThickness", value.offsetThickness)
                .put("lengthScale", value.lengthScale).put("thicknessScale", value.thicknessScale)
                .put("angleDegrees", value.angleDegrees)
        }
        return mapper.writerWithDefaultPrettyPrinter().writeValueAsString(root)
    }

    companion object {
        const val FILE_NAME = "band_adjustments.json"
        val EMPTY = BandAdjustments(emptyMap())
        private val mapper by lazy { ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS) }

        fun decode(json: String): BandAdjustments {
            val array = mapper.readTree(json)?.get("bands")?.takeIf { it.isArray }
                ?: throw IOException("采色修正缺少 bands 数组")
            val entries = linkedMapOf<BandAdjustmentKey, BandAdjustment>()
            for (item in array) {
                fun text(name: String) = item.get(name)?.textValue()?.takeIf { it.isNotBlank() }
                    ?: throw IOException("采色修正缺少键：$name")

                fun number(name: String) = item.get(name)?.takeIf { it.isNumber }?.doubleValue()
                    ?: throw IOException("采色修正数值无效：$name")

                val key = BandAdjustmentKey(text("type"), text("model"), text("state"), text("edge"))
                val value = BandAdjustment(
                    number("offsetLength"), number("offsetThickness"),
                    number("lengthScale"), number("thicknessScale"), number("angleDegrees"),
                )
                if (entries.put(key, value) != null) throw IOException("采色修正键重复：$key")
            }
            return BandAdjustments(entries)
        }
    }
}
