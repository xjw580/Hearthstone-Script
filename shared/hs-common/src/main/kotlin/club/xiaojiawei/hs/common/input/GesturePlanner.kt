package club.xiaojiawei.hs.common.input

import club.xiaojiawei.hs.common.geometry.PixelPoint
import club.xiaojiawei.hs.common.geometry.ProjectedInput
import java.util.Random
import java.util.concurrent.ThreadLocalRandom

/**
 * 单个输入阶段。按下后的异常中止由持有设备的执行器负责释放或取消。
 * @author 肖嘉威
 * @date 2026/12/20 20:23
 */
enum class InputPhaseEnum(val code: Int) {
    DOWN(0), MOVE(1), UP(2), HOVER(3),
}

data class InputSample(
    val offsetMicros: Int,
    val x: Double,
    val y: Double,
    val phase: InputPhaseEnum,
    val required: Boolean = true,
)

/**
 * 同一时间原点上的输入序列。持续触控的下一段从已有接触点开始。
 */
class GesturePlan(samples: List<InputSample>, val startsHeld: Boolean = false) {
    val samples = samples.toList()
    val endsHeld: Boolean

    init {
        require(samples.isNotEmpty() && samples.size <= 512 && samples.last().required)
        var held = startsHeld
        var previous = -1
        for ((index, sample) in samples.withIndex()) {
            require(sample.x.isFinite() && sample.y.isFinite())
            require(sample.offsetMicros > previous && sample.offsetMicros <= 5_000_000)
            previous = sample.offsetMicros
            when (sample.phase) {
                InputPhaseEnum.HOVER -> require(!held)
                InputPhaseEnum.DOWN -> {
                    require(!held && sample.required)
                    held = true
                }

                InputPhaseEnum.MOVE -> require(held)
                InputPhaseEnum.UP -> {
                    require(held && sample.required && index == samples.lastIndex)
                    held = false
                }
            }
        }
        endsHeld = held
    }

    fun requireInside(width: Int, height: Int) {
        require(samples.all { it.x >= 0 && it.x < width && it.y >= 0 && it.y < height }) {
            "手势超出输入区域"
        }
    }
}

/**
 * 将已选定的落点和途经点转换为一次移动、点击或拖动的事件序列。
 */
class GesturePlanner(
    private val profile: InputProfile,
    random: Random = ThreadLocalRandom.current(),
) {
    val timing = InputTimingModel(profile, random)
    private val motion = InputMotionPlanner(profile, timing, random)

    fun click(point: PixelPoint): GesturePlan = GesturePlan(
        listOf(
            point.event(0, InputPhaseEnum.DOWN),
            point.event(timing.clickMillis() * 1000, InputPhaseEnum.UP),
        )
    )

    fun hover(
        start: PixelPoint, target: ProjectedInput, width: Int, height: Int,
        waypoints: List<PixelPoint> = emptyList(), constrained: Boolean = false,
    ): GesturePlan {
        require(profile.device == InputDeviceEnum.MOUSE)
        val movement = motion.move(start, target, waypoints, width, height, constrained)
        return GesturePlan(movement.map { it.event(0, InputPhaseEnum.HOVER) }.ifEmpty {
            listOf(target.point.event(0, InputPhaseEnum.HOVER))
        })
    }

    fun drag(
        start: PixelPoint, target: ProjectedInput, width: Int, height: Int,
        waypoints: List<PixelPoint> = emptyList(), constrained: Boolean = false,
        startsHeld: Boolean = false, release: Boolean = true,
    ): GesturePlan {
        val movement = motion.move(start, target, waypoints, width, height, constrained)
        val samples = mutableListOf<InputSample>()
        val grip = if (startsHeld) 0 else timing.gripMillis() * 1000
        if (!startsHeld) samples += start.event(0, InputPhaseEnum.DOWN)
        movement.mapTo(samples) { it.event(grip, InputPhaseEnum.MOVE) }
        if (movement.isEmpty() && !release) samples += start.event(grip, InputPhaseEnum.MOVE)
        if (release) {
            val end = grip + (movement.lastOrNull()?.micros ?: 0) + timing.releaseMillis() * 1000
            samples += target.point.event(end, InputPhaseEnum.UP)
        }
        return GesturePlan(samples, startsHeld)
    }

    private fun PixelPoint.event(time: Int, phase: InputPhaseEnum) =
        InputSample(time, x.toDouble(), y.toDouble(), phase)

    private fun InputMotionPlanner.Frame.event(delay: Int, phase: InputPhaseEnum) =
        InputSample(delay + micros, point.x, point.y, phase, waypoint)
}
