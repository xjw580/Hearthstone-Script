package club.xiaojiawei.hs.runtime

import club.xiaojiawei.hs.sdk.ConfirmationEvidence
import club.xiaojiawei.hs.sdk.ConfirmationOptions

/**
 * 按操作顺序汇合输入完成与确认结果
 * @author 肖嘉威
 * @date 2026/10/28 14:48
 */
class ConfirmationFlow(
    private val actionId: String,
    options: ConfirmationOptions,
    private val logFirst: Boolean,
) {
    enum class StageEnum { INPUT, LOG, VISUAL, COMPLETE }

    private var sent = false
    private var logConfirmed = false
    private var visualConfirmed = false
    var options = options
        private set

    val evidence: ConfirmationEvidence
        get() = ConfirmationEvidence(logConfirmed, visualConfirmed)

    val stage: StageEnum
        get() = when {
            !sent -> StageEnum.INPUT
            logFirst && options.log == true && !logConfirmed -> StageEnum.LOG
            options.visual == true && !visualConfirmed -> StageEnum.VISUAL
            options.log == true && !logConfirmed -> StageEnum.LOG
            else -> StageEnum.COMPLETE
        }

    fun inputSent() {
        sent = true
    }

    fun observeLog() {
        if (options.log == true) logConfirmed = true
    }

    fun observeVisual() {
        if (sent && options.visual == true) visualConfirmed = true
    }

    fun useLogOnly(): Boolean {
        if (options.log != true) return false
        options = options.copy(visual = false)
        return true
    }

    fun result(): ActionResult? {
        if (stage != StageEnum.COMPLETE) return null
        return if (options.log == true || options.visual == true)
            ActionResult(actionId, ActionResult.StatusEnum.CONFIRMED, "所要求的确认已完成", evidence)
        else ActionResult(actionId, ActionResult.StatusEnum.EXECUTED, "输入执行完成，未要求确认", evidence)
    }
}
