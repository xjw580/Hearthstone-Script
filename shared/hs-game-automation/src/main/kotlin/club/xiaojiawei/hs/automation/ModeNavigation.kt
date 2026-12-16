package club.xiaojiawei.hs.automation

import club.xiaojiawei.hs.common.geometry.GameLayoutLocator
import club.xiaojiawei.hs.common.geometry.GameLayoutLocator.DeckTrayEnum
import club.xiaojiawei.hs.common.geometry.GameLayoutLocator.FormatPickerEnum
import club.xiaojiawei.hs.common.geometry.GameLayoutLocator.SceneEnum
import club.xiaojiawei.hs.common.geometry.PixelPoint
import club.xiaojiawei.hs.common.geometry.ProjectedInput
import club.xiaojiawei.hs.runtime.ActionInputRejected
import club.xiaojiawei.hs.runtime.GamePageEnum
import club.xiaojiawei.hs.runtime.LobbyMatching
import club.xiaojiawei.hs.runtime.PageControlRef
import club.xiaojiawei.hs.runtime.PageNavigationScreen
import club.xiaojiawei.hs.runtime.PageNavigationStep
import club.xiaojiawei.hs.runtime.PracticeLobbyPreparation
import club.xiaojiawei.hs.runtime.visual.PageControls
import club.xiaojiawei.hs.sdk.RunModeEnum
import java.time.Duration

/**
 * 按运行模式和来源页面选择模式入口及返回路径。
 * @author 肖嘉威
 * @date 2026/11/28 22:56
 */
object ModeNavigation {
    fun destination(mode: RunModeEnum): GamePageEnum = when (mode) {
        RunModeEnum.STANDARD, RunModeEnum.WILD, RunModeEnum.CASUAL,
        RunModeEnum.TWIST, RunModeEnum.CLASSIC -> GamePageEnum.TOURNAMENT

        RunModeEnum.PRACTICE -> GamePageEnum.ADVENTURE
        RunModeEnum.BACON -> GamePageEnum.BACON
        RunModeEnum.FRIENDLY -> GamePageEnum.FRIENDLY
    }

    fun fromHub(mode: RunModeEnum): GamePageEnum? = when (LobbyGameFlow.page(mode)) {
        GamePageEnum.ADVENTURE -> GamePageEnum.GAME_MODE
        else -> LobbyGameFlow.page(mode)
    }

    fun afterEntry(page: GamePageEnum, previous: String?, mode: RunModeEnum): GamePageEnum? = when (page) {
        GamePageEnum.HUB -> fromHub(mode)
        GamePageEnum.GAME_MODE -> if (mode == RunModeEnum.PRACTICE) GamePageEnum.ADVENTURE else GamePageEnum.HUB
        GamePageEnum.ADVENTURE -> GamePageEnum.GAME_MODE.takeUnless { mode == RunModeEnum.PRACTICE }
        GamePageEnum.TOURNAMENT -> GamePageEnum.HUB.takeUnless { destination(mode) == page }
        GamePageEnum.BACON -> GamePageEnum.HUB.takeUnless { mode == RunModeEnum.BACON }
        GamePageEnum.BACON_COLLECTION -> GamePageEnum.BACON
        GamePageEnum.COLLECTION -> when (previous) {
            GamePageEnum.HUB.mode -> GamePageEnum.HUB
            GamePageEnum.TOURNAMENT.mode -> GamePageEnum.TOURNAMENT
            else -> error("无法确认收藏界面的来源")
        }

        GamePageEnum.LETTUCE_MAP, GamePageEnum.TAVERN_BRAWL ->
            if (mode == RunModeEnum.PRACTICE) GamePageEnum.GAME_MODE else GamePageEnum.HUB

        GamePageEnum.DRAFT, GamePageEnum.PACKOPENING, GamePageEnum.JOURNAL, GamePageEnum.LUCKY_DRAW -> GamePageEnum.HUB
        else -> null
    }

    fun current(screen: PageNavigationScreen): GamePageEnum? =
        GamePageEnum.entries.firstOrNull { it.mode == screen.current }

    val settlementControl = PageControls.Match.END_TURN

    val formatControls = setOf(
        PageControls.Constructed.STANDARD_MODE,
        PageControls.Constructed.WILD_MODE,
        PageControls.Constructed.CASUAL_MODE,
    )

    /**
     * 同帧确认弹窗中每个可见规则的徽章，双选右侧的狂野和休闲共用位置。
     */
    fun requireFormatInput(
        locator: GameLayoutLocator, control: PageControlRef, source: GamePageEnum?,
        matches: (PageControlRef, FormatPickerEnum) -> Boolean,
    ): ProjectedInput {
        val picker = FormatPickerEnum.entries.singleOrNull { state ->
            matches(PageControls.Constructed.STANDARD_MODE, state) &&
                    (state == FormatPickerEnum.STANDARD_CASUAL ||
                            matches(PageControls.Constructed.WILD_MODE, state)) &&
                    (state == FormatPickerEnum.STANDARD_WILD ||
                            matches(PageControls.Constructed.CASUAL_MODE, state))
        } ?: throw ActionInputRejected("无法唯一确认规则选择弹窗布局")
        val page = if (picker == FormatPickerEnum.STANDARD_WILD) GamePageEnum.COLLECTION else GamePageEnum.TOURNAMENT
        if (source != page || control !in formatControls)
            throw ActionInputRejected("规则选择弹窗与当前页面不符：${source?.mode} / ${picker.state}")
        return locator.formatButton(control.id, picker)?.input?.let(locator.viewport::input)
            ?: throw ActionInputRejected("规则选择弹窗中无法定位控件：${picker.state} / ${control.id}")
    }

    fun requireControl(
        locator: GameLayoutLocator?, control: PageControlRef, source: GamePageEnum?,
    ): PixelPoint = requireInput(locator, control, source).point

    fun requireInput(
        locator: GameLayoutLocator?, control: PageControlRef, source: GamePageEnum?,
    ): ProjectedInput {
        if (locator == null) throw ActionInputRejected("无法加载页面布局：${control.id}")
        if (locator.controlScene(control.id) == null) throw ActionInputRejected("页面控件缺少布局绑定：${control.id}")
        return projectedInput(locator, control, source)
            ?: throw ActionInputRejected("当前页面无法定位控件：${source?.mode ?: "未知"} / ${control.id}")
    }

    fun projectedControl(
        locator: GameLayoutLocator, control: PageControlRef, source: GamePageEnum?,
    ): PixelPoint? = projectedInput(locator, control, source)?.point

    private fun projectedInput(
        locator: GameLayoutLocator, control: PageControlRef, source: GamePageEnum?,
    ): ProjectedInput? {
        val scene = locator.controlScene(control.id) ?: return null
        fun controlInput() = locator.control(control.id, scene)?.input?.let(locator.viewport::input)
        if (control == settlementControl) {
            if (source != null) return null
            return controlInput()
        }
        if (scene == SceneEnum.OVERLAY) {
            val page = when (control) {
                GamePageEnum.JOURNAL.backControl -> GamePageEnum.JOURNAL
                GamePageEnum.LUCKY_DRAW.backControl -> GamePageEnum.LUCKY_DRAW
                else -> null
            }
            if (page != null && page != source) return null
            return controlInput()
        }
        val adventure = source?.mode == GamePageEnum.ADVENTURE.mode
        if (scene == SceneEnum.OPEN_BOX && (adventure || source == GamePageEnum.FRIENDLY)) {
            val sharedTray = control in PageControls.Deck.POSITION ||
                    control == LobbyMatching.TOURNAMENT.startControl ||
                    control == PageControls.Constructed.PREVIOUS_DECK_PAGE ||
                    control == PageControls.Constructed.BACK ||
                    control == PageControls.Constructed.DISMISS_DECK_DETAIL
            if (sharedTray) {
                val tray = if (adventure) DeckTrayEnum.PRACTICE else DeckTrayEnum.FRIENDLY
                return locator.deckTrayControl(control.id, tray)?.input?.let(locator.viewport::input)
            }
        }
        val expected = when (scene) {
            SceneEnum.HUB -> GamePageEnum.HUB
            SceneEnum.OPEN_BOX -> when (control) {
                LobbyMatching.BATTLEGROUNDS.startControl, GamePageEnum.BACON.backControl -> GamePageEnum.BACON
                GamePageEnum.PACKOPENING.backControl -> GamePageEnum.PACKOPENING
                GamePageEnum.COLLECTION.backControl -> GamePageEnum.COLLECTION
                GamePageEnum.BACON_COLLECTION.backControl -> GamePageEnum.BACON_COLLECTION
                in GamePageEnum.ADVENTURE.entryControls, in GamePageEnum.TAVERN_BRAWL.entryControls,
                GamePageEnum.GAME_MODE.backControl -> GamePageEnum.GAME_MODE

                GamePageEnum.DRAFT.backControl -> GamePageEnum.DRAFT
                GamePageEnum.TAVERN_BRAWL.backControl -> GamePageEnum.TAVERN_BRAWL
                GamePageEnum.LETTUCE_MAP.backControl -> GamePageEnum.LETTUCE_MAP
                LobbyMatching.TOURNAMENT.startControl -> GamePageEnum.TOURNAMENT
                GamePageEnum.ADVENTURE.backControl, GamePageEnum.PRACTICE_OPPONENT.backControl,
                in PracticeLobbyPreparation.requiredControls,
                PageControls.Adventure.DISMISS_DECK_DETAIL -> GamePageEnum.ADVENTURE

                in PageControls.Deck.POSITION,
                PageControls.Constructed.PREVIOUS_DECK_PAGE, PageControls.Constructed.BACK,
                PageControls.Constructed.CHANGE_FORMAT,
                PageControls.Constructed.DISMISS_DECK_DETAIL -> GamePageEnum.TOURNAMENT

                else -> return null
            }

            SceneEnum.MATCHING -> when (control) {
                LobbyMatching.BATTLEGROUNDS.cancelControl -> GamePageEnum.BACON
                LobbyMatching.TOURNAMENT.cancelControl -> GamePageEnum.TOURNAMENT
                else -> return null
            }

            else -> return null
        }
        if (source?.mode != expected.mode) return null
        return controlInput()
    }

    fun isLogin(screen: PageNavigationScreen): Boolean = screen.current == "LOGIN" && screen.pending == null

    fun isFatal(screen: PageNavigationScreen): Boolean = screen.current == "FATAL_ERROR" && screen.pending == null

    fun initialDelay(page: GamePageEnum): Long = if (page == GamePageEnum.LUCKY_DRAW) 1_000 else 0

    fun retryDelay(step: PageNavigationStep, fallback: Duration): Duration = when {
        step.source == GamePageEnum.LUCKY_DRAW -> Duration.ofSeconds(4)
        step.source == GamePageEnum.TOURNAMENT && step.destination == GamePageEnum.HUB -> Duration.ofMillis(200)
        step.source == GamePageEnum.ADVENTURE && step.destination == GamePageEnum.GAME_MODE ||
                step.source == GamePageEnum.GAME_MODE && step.destination == GamePageEnum.HUB -> Duration.ofSeconds(1)

        else -> fallback
    }

    fun <T> previous(current: T?, incoming: T?, previous: T?, observedPrevious: T?): T? {
        val observed = observedPrevious?.takeUnless { it == incoming }
        return if (current == incoming) previous?.takeUnless { it == incoming } ?: observed
        else observed ?: current
    }
}
