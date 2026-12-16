package club.xiaojiawei.hs.common.util

/**
 * 游戏操作之间的等待时间。
 * @author 肖嘉威
 * @date 2026/11/29 21:04
 */
object InputDelay {
    fun tiny() = Thread.sleep(RandomUtil.getRandom(100, 200).toLong())

    fun short() = Thread.sleep(RandomUtil.getRandom(250, 450).toLong())

    fun medium() = Thread.sleep(RandomUtil.getRandom(1000, 1600).toLong())

    fun long() = Thread.sleep(RandomUtil.getRandom(2300, 3000).toLong())
}
