package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.api.StateVersion
import club.xiaojiawei.hs.automation.TargetFrameCheck
import club.xiaojiawei.hs.runtime.DispatchContext
import club.xiaojiawei.hs.sdk.InteractionOptions
import club.xiaojiawei.hs.sdk.InteractionState
import club.xiaojiawei.hs.sdk.TargetObservation
import java.time.Instant

/**
 * 分阶段物理输入使用的视觉检查端口
 * @author 肖嘉威
 * @date 2026/10/28 21:29
 */
fun interface DesktopInteractionChecks {
    /**
     * 输入前准备本次启用的就绪、身份和目标检查。
     */
    fun prepare(dispatch: DispatchContext, options: InteractionOptions): InteractionCheckSession
}

/**
 * 单次动作的来源、目标及取消证据
 * @author 肖嘉威
 * @date 2026/10/28 21:29
 */
interface InteractionCheckSession : AutoCloseable {
    /**
     * 本次交互是否曾因采集不可用而缺少画面证据。
     */
    val captureFailed: Boolean get() = false

    /**
     * 鼠标移至视觉检测停留区域后清除旧证据，只接受此后取得的新帧。
     */
    fun sourcePointerCleared()

    /**
     * 按已知槽位保存当前画面作为取消恢复对照；失败不阻止来源输入。
     */
    fun prepareBaseline(snapshot: GameSnapshot): Boolean

    /**
     * 取得可检测的画面后调用 clearPointer。发生移动时使用移动后的新帧。
     */
    fun source(snapshot: GameSnapshot, clearPointer: () -> Boolean = { false }): SourceCheck

    /**
     * 匹配当前来源槽位的卡牌原画，仅在身份确认开启时调用。
     */
    fun identity(snapshot: GameSnapshot, clearPointer: () -> Boolean = { false }): Boolean =
        throw UnsupportedOperationException("输入检查端口未提供来源身份确认")

    /**
     * 来源已预落位；只影响本次交互的视觉槽位，不改变日志快照。
     */
    fun placed(placement: TargetPlacement) {}

    /**
     * 鼠标移至中立位置后重置目标新帧边界。
     */
    fun pointed()

    /**
     * 进入下一次指向，按当前快照准备目标检测。
     */
    fun nextTarget(targetEntityId: Int, snapshot: GameSnapshot) {
        throw UnsupportedOperationException("交互检查端口不支持连续指向")
    }

    fun target(snapshot: GameSnapshot, prepareFrame: TargetFrameCheck): TargetCheck?

    /**
     * 取消输入前记录新帧边界，恢复判断不能使用取消前的画面。
     */
    fun cancelling()
    fun cancelled(snapshot: GameSnapshot): Boolean
}

/**
 * 来源当前状态与对应画面证据
 * @author 肖嘉威
 * @date 2026/10/28 21:29
 */
data class SourceCheck(
    val state: InteractionState,
    val frameId: Long?,
    val capturedAt: Instant?,
    val mappingVersion: StateVersion?,
    val skipped: Boolean = false,
)

/**
 * 本次指向的目标状态与对应画面证据
 * @author 肖嘉威
 * @date 2026/10/28 21:29
 */
data class TargetCheck(val observation: TargetObservation, val skipped: Boolean = false)
