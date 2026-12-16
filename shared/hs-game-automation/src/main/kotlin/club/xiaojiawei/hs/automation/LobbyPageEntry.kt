package club.xiaojiawei.hs.automation

import club.xiaojiawei.hs.runtime.GamePageEnum
import club.xiaojiawei.hs.runtime.LobbyMatching
import club.xiaojiawei.hs.runtime.PageControlRef
import club.xiaojiawei.hs.runtime.PageEntryPreparation.CheckEnum
import club.xiaojiawei.hs.runtime.TournamentLobbyPreparation

/**
 * 依据同一帧中的模板和对象证据确认大厅并选择需要关闭的弹窗。
 * @author 肖嘉威
 * @date 2026/11/28 22:56
 */
object LobbyPageEntry {
    const val BATTLEGROUNDS_CLOSE_BUTTON = "battlegrounds_close_button"
    const val HUB_CLOSE_BUTTON = "hub_close_button"

    class Probes internal constructor(
        val queueTemplateId: String? = null,
        val closeObjectId: String? = null,
        val alternateReadyTemplateIds: List<String> = emptyList(),
    ) {
        val resultTemplateIds = listOfNotNull(
            LobbyMatching.ERROR_TEMPLATE_ID.takeIf { queueTemplateId != null },
            queueTemplateId,
        )

        fun <R : Any, O : Any> configured(
            result: (String) -> R?,
            closeButton: (String) -> O?,
            alternateReady: (String) -> R? = { null },
        ): Pair<Map<String, R>, O?>? {
            val results = resultTemplateIds.mapNotNull { id -> result(id)?.let { id to it } }.toMap(mutableMapOf())
            alternateReadyTemplateIds.forEach { id -> alternateReady(id)?.let { results[id] = it } }
            val close = closeObjectId?.let(closeButton)
            return if (results.isEmpty() && close == null) null else results to close
        }
    }

    private val noProbes = Probes()
    private val probes = mapOf(
        GamePageEnum.HUB to Probes(closeObjectId = HUB_CLOSE_BUTTON),
        GamePageEnum.TOURNAMENT to Probes(
            queueTemplateId = LobbyMatching.TOURNAMENT.templateId,
            alternateReadyTemplateIds = listOf(
                TournamentLobbyPreparation.START_READY_TEMPLATE,
                TournamentLobbyPreparation.DECK_DETAIL_TEMPLATE,
            ),
        ),
        GamePageEnum.BACON to Probes(
            queueTemplateId = LobbyMatching.BATTLEGROUNDS.templateId,
            closeObjectId = BATTLEGROUNDS_CLOSE_BUTTON,
        ),
    )

    fun probes(page: GamePageEnum): Probes = probes[page] ?: noProbes

    fun <Target : Any> inspect(
        page: GamePageEnum,
        matches: (String) -> Boolean,
        locate: (String) -> Target?,
        dismissControl: (String, PageControlRef) -> Unit,
        dismissObject: (String, Target) -> Unit,
    ): CheckEnum {
        val probes = probes(page)
        val queueTemplate = probes.queueTemplateId
        if (queueTemplate != null) {
            if (matches(queueTemplate)) return CheckEnum.READY
            if (matches(LobbyMatching.ERROR_TEMPLATE_ID)) {
                dismissControl(LobbyMatching.ERROR_TEMPLATE_ID, LobbyMatching.ERROR_CONTROL)
                return CheckEnum.HANDLED
            }
        }
        if (probes.alternateReadyTemplateIds.any(matches)) return CheckEnum.READY

        val close = probes.closeObjectId
        if (close != null) {
            locate(close)?.let {
                dismissObject(close, it)
                return CheckEnum.HANDLED
            }
        }
        return CheckEnum.VERIFY
    }
}
