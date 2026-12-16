package club.xiaojiawei.hs.core

/**
 * 安卓投影预览的本地套接字、帧读取和触摸命令。
 * @author 肖嘉威
 * @date 2026/12/5 11:36
 */
object ProjectionPreview {
    const val SOCKET_NAME = "hs_projection_preview"
    const val READ_FRAME = 1
    const val TOUCH = 2
    const val NO_FRAME = 0
    const val UNCHANGED = -1

    enum class ControlStatusEnum {
        NO_FRAME, SHIZUKU_UNAVAILABLE, UNSUPPORTED_GEOMETRY, READY,
    }
}
