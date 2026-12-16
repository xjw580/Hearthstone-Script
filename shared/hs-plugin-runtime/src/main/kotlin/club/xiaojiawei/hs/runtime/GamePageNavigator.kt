package club.xiaojiawei.hs.runtime

import club.xiaojiawei.hs.runtime.visual.PageControls
import club.xiaojiawei.hs.sdk.ConfirmationOptions
import java.io.IOException
import java.time.Duration
import java.util.concurrent.CancellationException

/**
 * 页面日志中记录的当前场景、待切换场景和场景变更序号。
 * @author 肖嘉威
 * @date 2026/11/26 16:24
 */
data class PageNavigationScreen(
    val current: String?,
    val pending: String?,
    val revision: Long,
    val previous: String? = null,
    val taskRevision: Long = revision,
) {
    val inGameplay: Boolean get() = current == GameScreenEnum.GAMEPLAY.name && pending == null
    val hasGameplaySource: Boolean
        get() = when (current) {
            null, GameScreenEnum.UNKNOW.name -> false
            GameScreenEnum.GAMEPLAY.name -> inGameplay
            else -> true
        }
}

/**
 * 按日志场景与子页面视觉证据执行导航
 * @author 肖嘉威
 * @date 2026/10/28 21:58
 */
class GamePageNavigator(
    private val prepareNavigation: (List<PageNavigationStep>) -> Unit,
    private val navigateStep: (PageNavigationStep, () -> Unit) -> Unit,
    private val screen: () -> PageNavigationScreen,
    private val prepareVisual: (ConfirmationOperationEnum, () -> Unit) -> VisualConfirmation,
    retryInterval: Duration,
    private val beforeEnter: (PageEntryPreparation) -> Unit = { it.awaitConfirmation() },
    private val performInput: (() -> Unit) -> Unit = { it() },
    private val retryDelay: (PageNavigationStep) -> Duration = { retryInterval },
    private val defaults: (ConfirmationOperationEnum) -> ConfirmationOptions,
) {
    fun navigate(
        actionId: String,
        target: GamePageEnum?,
        options: ConfirmationOptions,
        checkCancelled: () -> Unit,
        expectedSource: GamePageEnum? = null,
        currentOptions: Map<GamePageEnum, ConfirmationOptions>? = null,
    ): ActionResult {
        val probes = linkedMapOf<GamePageEnum, VisualConfirmation>()
        fun probe(page: GamePageEnum, routing: Boolean): VisualConfirmation = probes.getOrPut(page) {
            try {
                prepareVisual(page.operation, checkCancelled)
            } catch (failure: IOException) {
                throw ActionInputRejected(
                    (if (routing) "缺少导航定位配置：" else "视觉确认配置不可用：") + page.operation.label + "；" + failure.message,
                    failure
                )
            }
        }
        try {
            checkCancelled()
            val initial = screen()
            if (expectedSource != null && (initial.current != expectedSource.mode || initial.pending != null))
                throw CancellationException("导航来源页面已改变")
            val mode = initial.current ?: throw ActionInputRejected("当前页面尚未由日志确定")
            val candidates = GamePageEnum.entries.filter { it.mode == mode }
            if (candidates.isEmpty()) throw ActionInputRejected("当前页面没有已实现的导航路径")
            val locateCurrent = target != null || (currentOptions?.values?.distinct()?.size ?: 1) > 1 ||
                    options.visual == true
            val source = if (candidates.size == 1 || !locateCurrent) candidates.first() else {
                candidates.forEach { probe(it, true) }
                var deadline = System.nanoTime() + Duration.ofSeconds(2).toNanos()
                var located: GamePageEnum? = null
                while (located == null) {
                    checkCancelled()
                    if (screen() != initial) throw CancellationException("导航定位期间页面已改变")
                    val observations = candidates.associateWith { probes.getValue(it).current() }
                    if (observations.values.any { it == null }) {
                        deadline = System.nanoTime() + Duration.ofSeconds(2).toNanos()
                        Thread.sleep(50)
                        continue
                    }
                    val matches = observations.filterValues { it == true }.keys.toList()
                    located = when {
                        // 对手列表覆盖套牌页，背景仍可匹配套牌和冒险标题。
                        GamePageEnum.PRACTICE_OPPONENT in matches && GamePageEnum.PRACTICE !in matches ->
                            GamePageEnum.PRACTICE_OPPONENT

                        matches == listOf(GamePageEnum.ADVENTURE, GamePageEnum.PRACTICE) -> GamePageEnum.PRACTICE
                        matches.size == 1 -> matches.single()
                        else -> null
                    }
                    if (located == null && System.nanoTime() >= deadline) break
                    if (located == null) Thread.sleep(50)
                }
                located ?: throw ActionInputRejected("无法通过导航定位配置确定当前冒险子页面")
            }
            val selectedOptions = currentOptions?.getValue(source)?.let(source.operation::supported) ?: options
            val destination = target ?: source
            val route = route(source, destination, expectedSource)
                ?: throw ActionInputRejected("尚未实现从 ${source.name} 到 ${destination.name} 的导航路径")
            try {
                prepareNavigation(route)
            } catch (failure: IOException) {
                throw ActionInputRejected("缺少导航点击配置：${failure.message}", failure)
            }
            val stepOptions = route.mapIndexed { index, step ->
                if (index == route.lastIndex) selectedOptions else step.destination.operation.supported(defaults(step.destination.operation))
            }
            route.forEachIndexed { index, step ->
                val intermediate = index != route.lastIndex
                if (stepOptions[index].visual == true)
                    probe(step.destination, intermediate || step.source.mode == step.destination.mode)
                if (step.source.mode == step.destination.mode && stepOptions[index].visual == true)
                    probe(step.source, true)
            }
            if (route.isEmpty()) {
                fun checkTarget() {
                    checkCancelled()
                    if (screen() != initial || initial.pending != null) throw CancellationException("目标页面已改变")
                }
                checkTarget()
                if (selectedOptions.visual == true) {
                    val visual = probe(destination, false)
                    beforeEnter(PageEntryPreparation(destination, visual, ::checkTarget, performInput = performInput))
                }
                checkTarget()
                return ConfirmationFlow(actionId, selectedOptions, true).apply {
                    inputSent()
                    if (selectedOptions.log == true) observeLog()
                    if (selectedOptions.visual == true) observeVisual()
                }.result()!!
            }
            var previousStep = initial
            route.forEachIndexed { index, step ->
                val final = index == route.lastIndex
                val needVisual = stepOptions[index].visual == true
                val needLog = step.source.mode != step.destination.mode && (!final || selectedOptions.log == true)
                val flow = ConfirmationFlow(
                    actionId,
                    ConfirmationOptions(needLog, needVisual), logFirst = needLog
                )
                val sameScene = step.source.mode == step.destination.mode
                val sourceRevision = previousStep.revision
                val sourceTaskRevision = previousStep.taskRevision
                var enteredTaskRevision: Long? = null
                fun checkStep(): PageNavigationScreen {
                    checkCancelled()
                    val state = screen()
                    val atSource = state.current == step.source.mode && state.revision == sourceRevision
                    val atDestination = !sameScene && state.current == step.destination.mode &&
                            state.revision - sourceRevision in 0L..1L
                    if ((!atSource && !atDestination) || state.pending != null && state.pending != step.destination.mode)
                        throw CancellationException("导航目标已改变")
                    if (atSource && state.pending == null && state.taskRevision != sourceTaskRevision)
                        throw CancellationException("导航来源已重新进入")
                    if (enteredTaskRevision != null && (!atDestination || state.taskRevision != enteredTaskRevision))
                        throw CancellationException("导航页面已重新进入")
                    if (atDestination && state.pending == null) enteredTaskRevision = state.taskRevision
                    return state
                }

                fun clickStep() {
                    try {
                        navigateStep(step) {
                            val state = checkStep()
                            if (state.pending != null || state.current != step.source.mode)
                                throw PageInputObsolete()
                        }
                    } catch (_: PageInputObsolete) {
                        // 页面日志已经接管本步，继续确认目标页。
                    }
                }

                val visual = if (!needVisual) null else {
                    val targetCheck = probes.getValue(step.destination)
                    if (step.source == GamePageEnum.PRACTICE_OPPONENT)
                        targetCheck.behind(probes.getValue(step.source))
                    else targetCheck
                }
                val current = checkStep()
                val already = if (!sameScene) current.current == step.destination.mode && current.pending == null
                else visual?.current() == true
                if (!already && current.pending == null) clickStep()
                flow.inputSent()
                var lastClick = System.nanoTime()

                fun retryStep() {
                    val state = checkStep()
                    val entered = state.current == step.destination.mode && state.pending == null
                    val stillSource = state.current == step.source.mode && state.pending == null &&
                            (step.source.mode != step.destination.mode || !needVisual || probes.getValue(step.source)
                                .current() == true)
                    if (stillSource && !(needLog && entered) && System.nanoTime() - lastClick >= retryDelay(step).toNanos()) {
                        clickStep()
                        lastClick = System.nanoTime()
                    }
                }
                while (true) {
                    val state = checkStep()
                    val entered = state.current == step.destination.mode && state.pending == null
                    if (needLog && entered) flow.observeLog()
                    if (flow.stage == ConfirmationFlow.StageEnum.VISUAL) {
                        beforeEnter(
                            PageEntryPreparation(
                                step.destination, visual, { checkStep() }, ::retryStep,
                                { screen().current == step.destination.mode && screen().pending == null }, performInput
                            )
                        )
                        flow.observeVisual()
                    }
                    if (flow.result() != null) {
                        previousStep = checkStep()
                        break
                    }
                    retryStep()
                    Thread.sleep(50)
                }
            }
            return ConfirmationFlow(actionId, selectedOptions, true).apply {
                inputSent()
                if (selectedOptions.log == true) observeLog()
                if (selectedOptions.visual == true) observeVisual()
            }.result()!!
        } finally {
            probes.values.forEach(VisualConfirmation::close)
        }
    }

    private class PageInputObsolete : CancellationException()

    private fun VisualConfirmation.behind(overlay: VisualConfirmation) = object : VisualConfirmation by this {
        override fun current(): Boolean? = when (overlay.current()) {
            true -> false
            false -> this@behind.current()
            null -> null
        }

        override fun poll() = overlay.current() == false && this@behind.poll()
    }

    private fun route(
        source: GamePageEnum, target: GamePageEnum, expectedSource: GamePageEnum?
    ): List<PageNavigationStep>? {
        if (source.satisfies(target)) return emptyList()
        val queue = ArrayDeque<Pair<GamePageEnum, List<PageNavigationStep>>>()
        val visited = mutableSetOf(source)
        queue.add(source to emptyList())
        while (queue.isNotEmpty()) {
            val (page, path) = queue.removeFirst()
            val next = mutableListOf<PageNavigationStep>()
            if (page == GamePageEnum.COLLECTION && target == GamePageEnum.TOURNAMENT &&
                expectedSource == GamePageEnum.COLLECTION
            ) {
                next += PageNavigationStep(
                    page,
                    target,
                    listOf(PageControls.Collection.BACK)
                )
            }
            GamePageEnum.entries.filter { it.parent == page && it.entryControls.isNotEmpty() }.forEach {
                next += PageNavigationStep(page, it, it.entryControls)
            }
            val tray = if (page == GamePageEnum.PRACTICE) GamePageEnum.ADVENTURE else page
            if (tray.parent != null && tray.backControl != null)
                next += PageNavigationStep(page, tray.parent, listOf(tray.backControl))
            for (step in next) {
                val added = path + step
                if (step.destination.satisfies(target)) return added
                if (visited.add(step.destination)) queue.add(step.destination to added)
            }
        }
        return null
    }
}
