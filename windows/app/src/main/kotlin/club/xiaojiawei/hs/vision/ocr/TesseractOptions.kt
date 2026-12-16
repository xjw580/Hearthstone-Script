package club.xiaojiawei.hs.vision.ocr

import java.nio.file.Path

/**
 * Tesseract 模型及识别参数
 * @author 肖嘉威
 * @date 2026/11/10 10:46
 */
data class TesseractOptions(
    val dataPath: Path,
    val language: String,
    /**
     * 为空时使用引擎默认的页面分割模式。
     */
    val pageSegMode: Int? = null,
    val engineMode: Int = 3,
    val variables: Map<String, String> = emptyMap(),
) {
    init {
        require(pageSegMode == null || pageSegMode in 0..13) { "页面分割模式必须在 0～13 之间" }
        require(engineMode in 0..3) { "识别引擎模式必须在 0～3 之间" }
    }
}
