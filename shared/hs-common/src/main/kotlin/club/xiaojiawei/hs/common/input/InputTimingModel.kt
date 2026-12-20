package club.xiaojiawei.hs.common.input

import java.util.Random
import java.util.concurrent.ThreadLocalRandom
import kotlin.math.exp
import kotlin.math.log2
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 输入设备的运动与接触特性。
 * @author 肖嘉威
 * @date 2026/12/20 20:19
 */
enum class InputDeviceEnum {
    MOUSE, TOUCH,
}

data class InputProfile(val device: InputDeviceEnum, val speed: Int = DEFAULT_SPEED) {
    internal val durationScale = sqrt(DEFAULT_SPEED.toDouble() / speed.coerceAtLeast(1)).coerceIn(0.5, 2.5)

    companion object {
        const val DEFAULT_SPEED = 7
    }
}

/**
 * 物理输入时长，单位为毫秒。游戏画面就绪和动作确认由执行器单独处理。
 */
class InputTimingModel(
    private val profile: InputProfile,
    private val random: Random = ThreadLocalRandom.current(),
) {
    private val touch = profile.device == InputDeviceEnum.TOUCH

    private fun duration(median: Double, min: Int, max: Int, spread: Double = 0.23): Int =
        (median * exp(random.nextGaussian() * spread)).roundToInt().coerceIn(min, max)

    fun beforeClickMillis(): Int = if (touch) 0 else duration(52.0 * sqrt(profile.durationScale), 20, 100)

    fun clickMillis(): Int = if (touch) duration(79.0, 50, 130) else duration(67.0, 40, 120)

    fun gripMillis(): Int = if (touch) duration(61.0, 30, 120) else duration(48.0, 25, 100)

    fun releaseMillis(): Int = if (touch) duration(48.0, 20, 100) else duration(36.0, 15, 80)

    fun intervalMillis(minimum: Long): Long {
        val median = (if (touch) 195.0 else 175.0) * sqrt(profile.durationScale)
        return maxOf(minimum, duration(median, 90, 450).toLong())
    }

    fun movementMillis(distance: Double, targetWidth: Double): Int {
        require(distance.isFinite() && distance >= 0 && targetWidth.isFinite() && targetWidth > 0)
        val difficulty = log2(1.0 + distance / targetWidth)
        val base = if (touch) 92.0 + 72.0 * difficulty else 78.0 + 65.0 * difficulty
        return duration(base * profile.durationScale, if (touch) 65 else 45, 1500, 0.13)
    }
}
