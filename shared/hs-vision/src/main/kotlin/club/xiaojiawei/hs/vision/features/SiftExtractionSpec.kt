package club.xiaojiawei.hs.vision.features

/**
 * SIFT 图像尺寸及特征提取参数
 * @author 肖嘉威
 * @date 2026/11/10 00:22
 */
data class SiftExtractionSpec(
    val maxDimension: Int? = null,
    val maxFeatures: Int = 1000,
    val octaveLayers: Int = 3,
    val contrastThreshold: Double = 0.02,
) {
    init {
        require(maxDimension == null || maxDimension > 0)
        require(maxFeatures >= 0 && octaveLayers > 0 && contrastThreshold > 0)
    }
}
