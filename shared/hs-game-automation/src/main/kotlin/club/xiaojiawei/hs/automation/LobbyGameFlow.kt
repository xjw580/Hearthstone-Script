package club.xiaojiawei.hs.automation

import club.xiaojiawei.hs.runtime.GamePageEnum
import club.xiaojiawei.hs.runtime.PageControlRef
import club.xiaojiawei.hs.runtime.PracticeLobbyPreparation
import club.xiaojiawei.hs.runtime.TournamentLobbyPreparation
import club.xiaojiawei.hs.sdk.RunModeEnum
import java.util.concurrent.CancellationException

/**
 * 准备大厅、检查现有队列并提交单局计划。
 * @author 肖嘉威
 * @date 2026/11/27 12:30
 */
class LobbyGameFlow(
    private val checkLobby: () -> Unit,
    private val allowNextGame: () -> Boolean,
) {
    fun match(
        canStartMatching: () -> Boolean,
        ownsQueue: () -> Boolean,
        releaseQueue: () -> Unit,
        prepareLobby: (() -> Boolean)? = null,
        submit: () -> Boolean,
    ): Boolean {
        checkLobby()
        if (!canStartMatching()) return true
        checkLobby()
        if (ownsQueue()) {
            releaseQueue()
            if (ownsQueue()) return true
        }
        if (prepareLobby != null) {
            if (!allowNextGame()) return false
            if (!prepareLobby()) return true
            checkLobby()
            if (!canStartMatching()) return true
        }
        checkLobby()
        return allowNextGame() && submit()
    }

    fun prepareTournament(
        mode: RunModeEnum,
        deckPosition: Int,
        preparation: TournamentLobbyPreparation,
        selection: TournamentLobbyPreparation.Selection,
        selectDeck: (Int) -> Unit,
    ): Boolean {
        LobbyInputLog.logger.info("检查当前是否为{}", mode.comment)
        return preparation.prepare(mode, deckPosition, selection) { selectDeck(deckPosition) }
    }

    fun practice(
        deckPosition: Int,
        preparation: (submit: (() -> Unit) -> Unit) -> PracticeLobbyPreparation,
        selectDeck: (Int, () -> Unit) -> Boolean,
        advance: (() -> Unit) -> Boolean,
        submit: (() -> Unit) -> Unit,
    ): Boolean {
        checkLobby()
        if (!allowNextGame()) return false
        preparation { checkStep ->
            checkStep()
            checkNewGame()
            submit(checkStep)
        }.enter(
            chooseDeck = { checkStep -> selectDeck(deckPosition, checkStep) },
            advance = { checkStep ->
                checkStep()
                checkNewGame()
                advance(checkStep)
            },
        )
        return true
    }

    fun friendly(
        supportsFriendly: () -> Boolean,
        selectDeck: () -> Unit,
        waitForSelection: () -> Unit,
        submit: () -> Unit,
        unsupported: (String) -> Exception = ::IllegalStateException,
    ): Boolean {
        checkLobby()
        if (!allowNextGame()) return false
        if (!supportsFriendly()) throw unsupported("当前统一策略未声明支持友谊对战，请重新配置")
        selectDeck()
        waitForSelection()
        checkNewGame()
        submit()
        return true
    }

    private fun checkNewGame() {
        checkLobby()
        if (!allowNextGame()) throw CancellationException("当前工作规则不允许开始新对局")
    }

    companion object {
        fun <T> clickDeck(position: Int, click: (PageControlRef) -> T): T {
            LobbyInputLog.logger.info("点击套牌位置：{}", position)
            return click(TournamentLobbyPreparation.deckControl(position))
        }

        fun page(mode: RunModeEnum): GamePageEnum? = when (mode) {
            RunModeEnum.STANDARD, RunModeEnum.WILD, RunModeEnum.CASUAL -> GamePageEnum.TOURNAMENT
            RunModeEnum.BACON -> GamePageEnum.BACON
            RunModeEnum.PRACTICE -> GamePageEnum.ADVENTURE
            else -> null
        }

        fun requiresDeck(mode: RunModeEnum): Boolean =
            page(mode) == GamePageEnum.TOURNAMENT || mode == RunModeEnum.PRACTICE
    }
}
