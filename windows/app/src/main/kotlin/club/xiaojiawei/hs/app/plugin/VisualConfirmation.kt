package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.utils.getBoolean
import club.xiaojiawei.hs.common.geometry.GameLayoutLocator.BoardSlot
import club.xiaojiawei.hs.common.geometry.GameLayoutLocator.CardModel
import io.github.oshai.kotlinlogging.Marker
import java.io.IOException

/**
 * 记录各项视觉检查的首次结果和状态变化。
 */
internal fun VisualConfirmationLog(setting: ConfigEnum, marker: Marker? = null) =
    club.xiaojiawei.hs.runtime.VisualConfirmationLog({ setting.getBoolean() }) { message ->
        log.debug(marker = marker) { message }
    }

internal val ConfirmationOperationEnum.visualLogSetting: ConfigEnum
    get() = if (choiceBorder != null) ConfigEnum.LOG_INTERACTION_BORDERS else ConfigEnum.LOG_RESULT_TEMPLATES

/**
 * 单次请求的视觉检查目标
 * @author 肖嘉威
 * @date 2026/10/28 14:48
 */
data class VisualTarget(
    val operation: ConfirmationOperationEnum,
    val variant: String? = null,
    val candidateCount: Int? = null,
    val sourceCardId: String? = null,
    val parentBoardSlot: BoardSlot? = null,
    val firstModel: CardModel? = null,
    val powerAnchor: String? = null,
)

typealias VisualConfirmation = club.xiaojiawei.hs.runtime.VisualConfirmation

/**
 * 输入前准备模板及动作前画面
 * @author 肖嘉威
 * @date 2026/10/28 14:48
 */
fun interface VisualConfirmationFactory {
    fun prepare(target: VisualTarget, checkCancelled: () -> Unit): VisualConfirmation
}

/**
 * 视觉确认所需模板未配置完整。
 */
internal class IncompleteTemplateException(message: String) : IOException(message)

internal typealias VisualEvidenceTracker = club.xiaojiawei.hs.runtime.VisualEvidenceTracker
