package club.xiaojiawei.hs.common.util

import java.util.*

/**
 * 随机数生成工具
 * @author 肖嘉威
 * @date 2022/11/24 19:41
 */
object RandomUtil {

    val RANDOM = Random(System.currentTimeMillis())

    fun getRandom(min: Int, max: Int): Int {
        if (min == max) return min
        return if (min > max) {
            getRandom(max, min)
        } else (RANDOM.nextDouble() * (max - min + 1) + min).toInt()
    }

    fun getRandom(min: Double, max: Double): Double {
        if (min == max) return min
        return if (min > max) {
            getRandom(max, min)
        } else RANDOM.nextDouble(min, max)
    }


}
