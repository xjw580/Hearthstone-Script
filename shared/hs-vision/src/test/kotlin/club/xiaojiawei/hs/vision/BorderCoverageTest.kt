package club.xiaojiawei.hs.vision

import club.xiaojiawei.hs.common.geometry.PixelRect
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import kotlin.test.*

/**
 * 边框采样去重、色相及阈值边界测试
 * @author 肖嘉威
 * @date 2026/12/16 00:13
 */
class BorderCoverageTest {
    private val red = mapOf("red" to BorderColor(350.0, 10.0, 0.5, 1.0, 0.5, 1.0, 0.5))

    @ParameterizedTest
    @CsvSource(
        "ff0000,true",
        "ff0010,true",
        "ff1000,true",
        "ff8000,false",
        "777777,false",
        "000000,false",
        "440000,false",
        "00ff00,false"
    )
    fun hueWrapAndMinimumBrightness(pixel: String, expected: Boolean) {
        val sample = BorderCoverage.measure(listOf(PixelRect(1, 2, 2, 3)), red) { x, y ->
            assertEquals(1, x)
            assertEquals(2, y)
            pixel.toInt(16)
        }
        assertEquals(expected, "red" in BorderCoverage.signals(sample, red))
    }

    @Test
    fun overlapCountsOnceAndIncludesThreshold() {
        val bounds = listOf(PixelRect(0, 0, 3, 1), PixelRect(1, 0, 4, 1))
        val visited = mutableListOf<Int>()
        val sample = BorderCoverage.measure(bounds, red) { x, _ ->
            visited += x
            if (x in 1..2) 0xff0000 else 0
        }
        assertEquals(listOf(0, 1, 2, 3), visited)
        assertEquals(0.5, sample["red"])
        assertEquals(setOf("red"), BorderCoverage.signals(sample, red))
    }

    @Test
    fun emptyColorsSkipSamplingAndEmptyRegionsFail() {
        assertTrue(BorderCoverage.measure<String>(emptyList(), emptyMap()) { _, _ -> fail() }.isEmpty())
        assertFailsWith<IllegalArgumentException> { BorderCoverage.measure(emptyList(), red) { _, _ -> fail() } }
    }
}
