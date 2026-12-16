package club.xiaojiawei.hs.runtime

import club.xiaojiawei.hs.common.util.InputDelay
import club.xiaojiawei.hs.runtime.visual.PageControls
import club.xiaojiawei.hs.sdk.RunModeEnum

/**
 * 酒馆和传统对战的匹配控件与模板。
 * @author 肖嘉威
 * @date 2026/11/26 16:34
 */
object LobbyMatching {
    data class Controls(
        val startControl: PageControlRef,
        val cancelControl: PageControlRef,
        val templateId: String,
    )

    val TOURNAMENT = Controls(
        PageControls.Constructed.START,
        PageControls.Constructed.CANCEL_MATCHING,
        ConfirmationOperationEnum.START_MATCHING.settingsId,
    )
    val BATTLEGROUNDS = Controls(
        PageControls.Battlegrounds.START,
        PageControls.Battlegrounds.CANCEL_MATCHING,
        ConfirmationOperationEnum.START_MATCHING_BACON.settingsId,
    )
    const val ERROR_TEMPLATE_ID = "matching_error"
    val ERROR_CONTROL = PageControls.Constructed.CONFIRM_MATCHING_ERROR
}

/**
 * 在传统对战大厅确认游戏模式并定位第一页套牌。
 */
class TournamentLobbyPreparation(
    private val checkLobby: () -> Unit,
    private val matches: (String) -> Boolean,
    private val tap: (PageControlRef) -> Unit,
    private val delayShort: () -> Unit,
    private val delayMedium: () -> Unit,
    private val modeMatches: (String) -> Boolean = matches,
    private val hasDeckDetail: Boolean = false,
) {
    class Selection {
        internal var deck: Pair<RunModeEnum, Int>? = null
    }

    fun prepare(mode: RunModeEnum, position: Int, selection: Selection, chooseDeck: () -> Unit): Boolean {
        val (template, control) = when (mode) {
            RunModeEnum.STANDARD -> "standard_mode" to PageControls.Constructed.STANDARD_MODE
            RunModeEnum.WILD -> "wild_mode" to PageControls.Constructed.WILD_MODE
            RunModeEnum.CASUAL -> "casual_mode" to PageControls.Constructed.CASUAL_MODE
            else -> throw IllegalArgumentException("传统对战不支持此模式：${mode.comment}")
        }
        val deck = mode to position
        val selected = selection.deck == deck
        if (!selected) delayShort()
        var modeConfirmed = modeMatches(template)
        val startReady = (hasDeckDetail || modeConfirmed && selected) && matches(START_READY_TEMPLATE)
        if (selected && startReady) return true

        selection.deck = null
        if (hasDeckDetail) {
            if (startReady || matches(DECK_DETAIL_TEMPLATE)) {
                checkLobby()
                tap(PageControls.Constructed.DISMISS_DECK_DETAIL)
                delayShort()
                if (matches(START_READY_TEMPLATE) || matches(DECK_DETAIL_TEMPLATE)) return false
                modeConfirmed = modeMatches(template)
            }
            if (!matches(DECK_LIST_TEMPLATE)) return false
        }

        if (!modeConfirmed) {
            checkLobby()
            tap(PageControls.Constructed.CHANGE_FORMAT)
            InputDelay.medium()
            checkLobby()
            tap(control)
            InputDelay.long()
            if (!modeMatches(template)) return false
        }
        selectDeck(chooseDeck)
        delayShort()
        if (!matches(START_READY_TEMPLATE)) return false
        selection.deck = deck
        return true
    }

    fun selectDeck(select: () -> Unit) {
        while (matches(PREVIOUS_DECK_PAGE_TEMPLATE)) {
            checkLobby()
            tap(PageControls.Constructed.PREVIOUS_DECK_PAGE)
            delayMedium()
        }
        checkLobby()
        select()
    }

    companion object {
        const val PREVIOUS_DECK_PAGE_TEMPLATE = "previous_deck_page_arrow"
        const val DECK_DETAIL_TEMPLATE = "constructed_deck_detail"
        const val START_READY_TEMPLATE = "constructed_start_ready"
        private const val DECK_LIST_TEMPLATE = "enter_constructed"

        fun deckControl(slot: Int): PageControlRef {
            require(slot in 1..9) { "请配置有效的卡组位置（1–9）" }
            return PageControls.Deck.POSITION[slot - 1]
        }
    }
}
