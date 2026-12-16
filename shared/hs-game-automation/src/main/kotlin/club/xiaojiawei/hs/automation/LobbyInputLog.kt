package club.xiaojiawei.hs.automation

import club.xiaojiawei.hs.runtime.GamePageEnum
import club.xiaojiawei.hs.runtime.PageNavigationScreen
import org.slf4j.LoggerFactory

/**
 * 大厅页面输入及匹配日志。
 * @author 肖嘉威
 * @date 2026/11/29 19:37
 */
object LobbyInputLog {
    internal val logger = LoggerFactory.getLogger(LobbyInputLog::class.java)

    fun navigation(
        source: GamePageEnum, destination: GamePageEnum, control: String,
        x: Int, y: Int, screen: PageNavigationScreen,
    ) {
        logger.info(
            "页面点击 {} → {} 控件={} 坐标=({}, {}) 当前={} 待进入={} 序号={}",
            source, destination, control, x, y, screen.current, screen.pending, screen.revision,
        )
    }

    fun matching(control: String, x: Int, y: Int, screen: PageNavigationScreen) {
        logger.info("匹配点击 {} 坐标=({}, {}) 当前={} 序号={}", control, x, y, screen.current, screen.revision)
    }

    fun practiceStart() {
        logger.info("点击练习模式开始按钮")
    }

    fun dismissControl(page: String, id: String, control: String, x: Int?, y: Int?, frame: Long) {
        val point = if (x == null || y == null) null else "java.awt.Point[x=$x,y=$y]"
        logger.info("关闭 {} 弹窗 {} 控件={} 坐标={} 帧={}", page, id, control, point, frame)
    }

    fun dismissObject(page: String, id: String, x: Double, y: Double, frame: Long, sent: Boolean) {
        logger.info("关闭 {} 弹窗 {} 坐标=Point2D.Double[{}, {}] 帧={} 输入={}", page, id, x, y, frame, sent)
    }

    fun modeTemplateUnavailable() {
        logger.info("目标模式结果模板不可用，跳过匹配并按未匹配处理")
    }
}
