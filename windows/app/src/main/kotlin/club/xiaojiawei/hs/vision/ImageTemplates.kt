package club.xiaojiawei.hs.vision

/**
 * 可跨匹配后端复用的只读图像模板
 * @author 肖嘉威
 * @date 2026/11/10 10:42
 */
class ImageTemplates internal constructor(
    internal val entries: List<Template>,
    internal val contentRatio: Float,
) {
    val size: Int get() = entries.size
}
