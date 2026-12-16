package club.xiaojiawei.hs.app.interfaces

import club.xiaojiawei.hs.app.bean.DownloaderParam

/**
 * @author 肖嘉威
 * @date 2025/7/22 10:18
 */
interface Downloader {

    fun download(
        downloaderParam: DownloaderParam
    )

    fun pause()
}