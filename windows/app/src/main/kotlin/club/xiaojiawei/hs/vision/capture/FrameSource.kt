package club.xiaojiawei.hs.vision.capture

import java.awt.image.BufferedImage
import java.io.Closeable
import java.time.Instant

/**
 * 读取独立像素的采集帧
 * @author 肖嘉威
 * @date 2026/11/10 00:18
 */
interface FrameSource : Closeable {
    /**
     * 没有可用帧时返回空；调用方持有返回画面的像素，用完必须 close。
     */
    fun read(): CapturedFrame?
}

/**
 * 带采集序号及可选系统相对时间的画面
 * @author 肖嘉威
 * @date 2026/11/10 00:18
 */
data class CapturedFrame(
    val sequence: Long,
    val image: FramePixels,
    val systemRelativeTime100ns: Long? = null,
    val capturedAt: Instant? = null,
) : AutoCloseable {
    constructor(
        sequence: Long,
        image: BufferedImage,
        systemRelativeTime100ns: Long? = null,
        capturedAt: Instant? = null
    ) :
            this(sequence, FramePixels.fromImage(image), systemRelativeTime100ns, capturedAt)

    override fun close() = image.close()
}
