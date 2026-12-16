package club.xiaojiawei.hs.app.demo

/**
 * OpenCL GPU 战场随从模板匹配示例
 * @author 肖嘉威
 * @date 2026/10/27 23:35
 */
object BattlefieldGpuDetectionDemo {
    @JvmStatic
    fun main(args: Array<String>) {
        BattlefieldDetectionDemo.run(useOpenCl = true)
    }
}
