package club.xiaojiawei.hs.app.enums

import club.xiaojiawei.hs.app.interfaces.Comment
import java.io.IOException

/**
 * 游戏画面采集方式
 * @author 肖嘉威
 * @date 2026/10/29 18:01
 */
enum class GameCaptureModeEnum(private val label: String, override val comment: String) : Comment {
    AUTO("自动", "根据游戏注入设置选择 Hook 或 WGC 采集"),
    WGC("WGC", "通过 Windows Graphics Capture 采集游戏窗口画面，红框说明正在被采集"),
    HOOK("Hook", "通过游戏注入采集画面");

    override fun toString(): String = label

    companion object {
        fun fromConfig(value: String): GameCaptureModeEnum =
            entries.firstOrNull { it.name == value } ?: throw IOException("不支持的画面采集方式：$value")
    }
}
