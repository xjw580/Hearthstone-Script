package club.xiaojiawei.hs.runtime

import club.xiaojiawei.hs.runtime.visual.PageControls
import java.time.Duration

/**
 * 识别练习流程页面并选择套牌与对手。
 * @author 肖嘉威
 * @date 2026/11/26 16:47
 */
class PracticeLobbyPreparation(
    private val checkLobby: () -> Unit,
    private val matches: (List<String>, Duration, () -> Unit) -> List<String>,
    private val tap: (PageControlRef, () -> Unit) -> Boolean,
    private val start: (() -> Unit) -> Unit,
    private val delayShort: () -> Unit,
    private val delayMedium: () -> Unit,
    private val waitForPage: (Long) -> Unit,
    private val hasDeckDetail: Boolean = false,
) {
    /**
     * 分别执行打开对手选择和正式开始对局的输入。
     */
    fun enter(chooseDeck: (() -> Unit) -> Boolean, advance: (() -> Unit) -> Boolean) {
        val candidates = if (hasDeckDetail) PRACTICE_PAGES + DECK_DETAIL else PRACTICE_PAGES
        var lastMatches: Set<String>? = null

        fun fail(step: String, reason: String): Nothing {
            checkLobby()
            val evidence = lastMatches?.ifEmpty { setOf("无") }?.joinToString() ?: "未取得画面"
            throw ActionInputRejected("练习模式${step}失败：$reason。最近命中模板：$evidence")
        }

        fun pause(deadline: Long) {
            val millis = Duration.ofNanos(deadline - System.nanoTime()).toMillis().coerceIn(0, 1_000)
            if (millis > 0) waitForPage(millis)
        }

        fun awaitPage(deadline: Long, accepts: (Set<String>) -> Boolean): Set<String>? {
            while (true) {
                checkLobby()
                val remaining = deadline - System.nanoTime()
                if (remaining <= 0) return null
                val frame = try {
                    matches(candidates, Duration.ofNanos(minOf(remaining, FRAME_TIMEOUT_NANOS)), checkLobby).toSet()
                } catch (_: GameResponseUnavailable) {
                    null
                }
                checkLobby()
                if (frame != null) {
                    lastMatches = frame
                    if (deadline - System.nanoTime() > 0 && accepts(frame)) return frame
                }
                pause(deadline)
            }
        }

        fun checkStep(step: String, deadline: Long) {
            checkLobby()
            if (deadline - System.nanoTime() <= 0) fail(step, "等待超时")
        }

        fun step(
            name: String,
            source: (Set<String>) -> Boolean,
            target: (Set<String>) -> Boolean,
            afterInput: () -> Unit = {},
            attempts: Int = MAX_ATTEMPTS,
            waitForTarget: Boolean = true,
            requiresInput: Boolean = false,
            input: (() -> Unit) -> Boolean,
        ): Set<String> {
            val deadline = System.nanoTime() + STEP_TIMEOUT_NANOS
            var sent = false
            fun confirmed(frame: Set<String>) = (sent || !requiresInput) && target(frame)
            repeat(attempts) {
                checkStep(name, deadline)
                val accepted = try {
                    input { checkStep(name, deadline) }
                } catch (_: GameResponseUnavailable) {
                    false
                }
                if (accepted) {
                    sent = true
                    afterInput()
                    if (waitForTarget) {
                        val confirmationDeadline = minOf(deadline, System.nanoTime() + CONFIRM_TIMEOUT_NANOS)
                        awaitPage(confirmationDeadline, ::confirmed)?.let { return it }
                    }
                } else {
                    pause(deadline)
                }
                val fresh = awaitPage(deadline) { source(it) || confirmed(it) }
                    ?: fail(name, if (sent) "等待页面确认超时" else "点击未发送，无法确认当前页面")
                if (confirmed(fresh)) return fresh
            }
            fail(name, if (sent) "重试后页面仍未就绪" else "点击未发送")
        }

        fun onAdventure(frame: Set<String>) = pageOf(frame) == ADVENTURE_SCREEN
        fun practiceOpen(frame: Set<String>) = onAdventure(frame) && PRACTICE_MODES.any(frame::contains)
        fun onDeck(frame: Set<String>) = pageOf(frame) == DECK_SCREEN
        fun onDeckDetail(frame: Set<String>) = pageOf(frame) == DECK_DETAIL
        fun onOpponent(frame: Set<String>) = pageOf(frame) == OPPONENT_SCREEN
        fun opponentReady(frame: Set<String>) = onOpponent(frame) && OPPONENT_NOT_READY !in frame

        var frame = awaitPage(System.nanoTime() + STEP_TIMEOUT_NANOS) { pageOf(it) != null }
            ?: fail("识别当前页面", "等待超时")
        if (onAdventure(frame)) {
            if (!practiceOpen(frame)) {
                step("展开练习", ::onAdventure, ::practiceOpen, delayMedium) { tap(PRACTICE_CONTROL, it) }
            }
            frame = step("进入套牌页", ::practiceOpen, ::onDeck) { tap(CHOOSE_CONTROL, it) }
        }
        if (onDeckDetail(frame)) {
            frame = step("收起套牌详情", ::onDeckDetail, ::onDeck) {
                tap(PageControls.Adventure.DISMISS_DECK_DETAIL, it)
            }
        }
        if (onDeck(frame)) {
            val previousPage = TournamentLobbyPreparation.PREVIOUS_DECK_PAGE_TEMPLATE
            fun onFirstDeckPage(sample: Set<String>) = onDeck(sample) && previousPage !in sample
            if (!onFirstDeckPage(frame)) {
                step("回到第一页套牌", ::onDeck, ::onFirstDeckPage, delayMedium, MAX_PAGE_ATTEMPTS, waitForTarget = false) {
                    tap(PREVIOUS_DECK_PAGE_CONTROL, it)
                }
            }
            fun deckSelected(sample: Set<String>) = if (hasDeckDetail) onDeckDetail(sample) else onFirstDeckPage(sample)
            step("选择套牌", ::onFirstDeckPage, ::deckSelected, delayShort, requiresInput = !hasDeckDetail, input = chooseDeck)
            frame = step("打开对手列表", ::deckSelected, ::onOpponent, input = advance)
        }
        if (!opponentReady(frame)) {
            step("选择对手", ::onOpponent, ::opponentReady, delayShort) { tap(FIRST_OPPONENT_CONTROL, it) }
        }

        val deadline = System.nanoTime() + STEP_TIMEOUT_NANOS
        checkStep("开始对局", deadline)
        try {
            start { checkStep("开始对局", deadline) }
        } catch (_: GameResponseUnavailable) {
            fail("开始对局", "点击未发送")
        }
    }

    private fun pageOf(frame: Set<String>): String? {
        if (OPPONENT_SCREEN in frame && DECK_DETAIL !in frame && PRACTICE_MODES.none(frame::contains)) {
            // 大屏对手列表覆盖在套牌页上，背景仍可命中套牌与冒险标题。
            return OPPONENT_SCREEN
        }
        val pages = frame.intersect(setOf(ADVENTURE_SCREEN, DECK_SCREEN, DECK_DETAIL, OPPONENT_SCREEN)).toMutableSet()
        if (PRACTICE_SCREEN in frame) pages += ADVENTURE_SCREEN
        return pages.singleOrNull()
    }

    companion object {
        private val STEP_TIMEOUT_NANOS = Duration.ofSeconds(15).toNanos()
        private val CONFIRM_TIMEOUT_NANOS = Duration.ofSeconds(4).toNanos()
        private val FRAME_TIMEOUT_NANOS = Duration.ofSeconds(2).toNanos()
        private const val MAX_ATTEMPTS = 3
        private const val MAX_PAGE_ATTEMPTS = 6
        private val ADVENTURE_SCREEN = ConfirmationOperationEnum.ENTER_ADVENTURE.settingsId
        private val DECK_SCREEN = ConfirmationOperationEnum.ENTER_PRACTICE_DECK.settingsId
        private val OPPONENT_SCREEN = ConfirmationOperationEnum.ENTER_PRACTICE_OPPONENT.settingsId
        private const val OPPONENT_NOT_READY = "practice_opponent_not_ready"
        const val DECK_DETAIL = "practice_deck_detail"
        private val PRACTICE_SCREEN = ConfirmationOperationEnum.ENTER_PRACTICE.settingsId
        private val PRACTICE_MODES = listOf("normal_practice_mode", "expert_practice_mode")

        private val PRACTICE_PAGES = listOf(
            ADVENTURE_SCREEN, PRACTICE_SCREEN, DECK_SCREEN, OPPONENT_SCREEN,
            TournamentLobbyPreparation.PREVIOUS_DECK_PAGE_TEMPLATE, OPPONENT_NOT_READY,
        ) + PRACTICE_MODES

        private val PRACTICE_CONTROL = PageControls.Adventure.PRACTICE
        private val CHOOSE_CONTROL = PageControls.Adventure.CHOOSE
        private val PREVIOUS_DECK_PAGE_CONTROL = PageControls.Adventure.PREVIOUS_DECK_PAGE
        private val FIRST_OPPONENT_CONTROL = PageControls.Adventure.FIRST_OPPONENT
        val ADVANCE_CONTROL = PageControls.Constructed.START
        val START_CONTROL = PageControls.Adventure.START
        val requiredTemplates = PRACTICE_PAGES
        val requiredControls = listOf(
            PRACTICE_CONTROL, CHOOSE_CONTROL, PREVIOUS_DECK_PAGE_CONTROL, ADVANCE_CONTROL,
            FIRST_OPPONENT_CONTROL, START_CONTROL,
        )
    }
}
