package club.xiaojiawei.hs.vision.features

/**
 * SIFT 距离、内点及几何覆盖校验参数
 * @author 肖嘉威
 * @date 2026/11/10 00:23
 */
data class SiftMatchSpec(
    val featureRatio: Double = 0.70,
    val minInliers: Int = 8,
    val minInlierRatio: Double = 0.60,
    val minSpreadRatio: Double = 0.20,
    val reprojectionThreshold: Double = 3.0,
) {
    init {
        require(featureRatio > 0 && featureRatio < 1)
        require(minInliers >= 4)
        require(minInlierRatio in 0.0..1.0 && minSpreadRatio in 0.0..1.0)
        require(reprojectionThreshold > 0)
    }
}
