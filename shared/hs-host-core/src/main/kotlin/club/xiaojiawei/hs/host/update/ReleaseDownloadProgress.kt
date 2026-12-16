package club.xiaojiawei.hs.host.update

/**
 * 按百分点间隔报告下载进度，重新下载和完成时立即通知宿主。
 * @author 肖嘉威
 * @date 2026/12/2 01:41
 */
class ReleaseDownloadProgress(
    private val step: Double,
    private val publish: (percent: Double?, received: Long, total: Long) -> Unit,
) : ReleaseDownloader.Progress {
    private var lastPercent: Double? = 0.0

    override fun update(received: Long, total: Long) {
        val percent = if (total > 0) received * 100.0 / total else null
        val previous = lastPercent
        if (percent == previous) return
        if (percent != null && previous != null && percent > previous && percent < 100 && percent - previous <= step) return
        lastPercent = percent
        publish(percent, received, total)
    }
}
