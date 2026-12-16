package club.xiaojiawei.hs.app.service

import club.xiaojiawei.hs.app.auth.AuthErrorCodeEnum
import club.xiaojiawei.hs.app.auth.AuthException
import club.xiaojiawei.hs.app.auth.BattleNetAuthService
import club.xiaojiawei.hs.app.auth.ClientAccountStateEnum
import club.xiaojiawei.hs.app.auth.LoginProfile
import club.xiaojiawei.hs.app.auth.LoginProfileInfo
import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.core.Core
import club.xiaojiawei.hs.app.core.TaskManager
import club.xiaojiawei.hs.app.enums.ModeEnum
import club.xiaojiawei.hs.host.OperateEnum
import club.xiaojiawei.hs.app.listener.WorkRuleListener
import club.xiaojiawei.hs.app.plugin.*
import club.xiaojiawei.hs.app.status.Mode
import club.xiaojiawei.hs.app.status.PauseStatus
import club.xiaojiawei.hs.app.status.WorkRuleStatus
import club.xiaojiawei.hs.app.strategy.AbstractModeStrategy
import club.xiaojiawei.hs.app.strategy.mode.RunModeNavigation
import club.xiaojiawei.hs.app.utils.GameUtil
import club.xiaojiawei.hs.app.utils.SystemUtil
import club.xiaojiawei.hs.app.utils.runUI
import club.xiaojiawei.hs.automation.GameWorkflow
import club.xiaojiawei.hs.host.GamePlanLifecycle
import club.xiaojiawei.hs.host.WorkHandoffEnum
import club.xiaojiawei.hs.host.WorkPlanScope
import club.xiaojiawei.hs.host.WorkRule
import club.xiaojiawei.hs.runtime.MatchingCancellation
import javafx.beans.property.ReadOnlyStringWrapper
import java.time.LocalDateTime
import java.util.concurrent.CancellationException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock

/**
 * 工作规则账号切换与匹配授权
 * @author 肖嘉威
 * @date 2026/11/9 19:00
 */
object WorkAccountCoordinator {
    private data class Target(val rule: WorkRule<LoginProfile, OperateEnum>, val profile: LoginProfileInfo?) {
        fun sameAccount(other: Target) =
            profile?.accountId == other.profile?.accountId && profile?.region == other.profile?.region
    }

    private val executor = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "work-account").apply { isDaemon = true }
    }
    private val requested = AtomicBoolean()
    private val matchingWorkflow = GameWorkflow()
    private val loginLock = ReentrantLock()
    private val status = ReadOnlyStringWrapper("未指定账号 · 未校验")
    val statusProperty = status.readOnlyProperty

    private val work get() = PauseStatus.work
    private val plans get() = UnifiedStrategyManager.plans

    @Volatile
    private var target: Target? = null

    @Volatile
    private var active: Target? = null

    @Volatile
    private var starting = false

    private val matching: Boolean get() = plans.ownsMatching

    @Volatile
    private var restartRequested = false
    private var processingRevision = 0L
    private var startedAt = 0L
    private var loginPid: Int? = null

    @Volatile
    private var retryNotBefore = 0L
    private val recoveryBackoff = RecoveryBackoff()
    private var restartPlatform = false
    private var timedOutTarget: Target? = null

    val revision: Long get() = work.revision
    internal val activeRule: WorkRule<LoginProfile, OperateEnum>? get() = active?.rule
    val accountCheckRequired: Boolean get() = target?.profile != null
    val transitioning: Boolean get() = starting || restartRequested
    val inputAllowed: Boolean
        get() = work.runtime.lobbyAllowed && !transitioning
    internal val strategyInputAllowed: Boolean
        get() = work.runtime.strategyAllowed && !transitioning

    internal fun setStrategyInputAllowed(attempt: Long, allowed: Boolean): Boolean =
        (!allowed || !transitioning) && work.runtime.setStrategyAllowed(attempt, allowed)

    init {
        executor.scheduleWithFixedDelay({ reconcileSafely() }, 0, 1, TimeUnit.SECONDS)
    }

    fun request() {
        if (requested.compareAndSet(false, true)) executor.execute {
            requested.set(false)
            reconcileSafely()
        }
    }

    @Synchronized
    fun invalidate() {
        if (work.invalidatePendingWork(hasActiveRule = active != null)) {
            starting = false
            target = null
        }
        request()
    }

    @Synchronized
    internal fun onPause() {
        starting = false
        target = null
        retryNotBefore = 0L
        recoveryBackoff.reset()
        restartPlatform = false
        active = null
        timedOutTarget = null
        restartRequested = false
        UnifiedStrategyManager.clearActivePlan()
        publish("已暂停 · 未校验")
    }

    fun restart(sync: Boolean = false) {
        if (PauseStatus.isPause || transitioning) return
        restartRequested = true
        val task = executor.submit { reconcileSafely() }
        if (sync) task.get()
    }

    fun task(attempt: Long = revision, isCurrent: () -> Boolean = { true }): AutomationTask {
        return AutomationTask(
            { work.isWorking(attempt) && isCurrent() },
            { error -> handleFailure(error, attempt) },
            { action -> executor.execute(action) },
        )
    }

    internal fun pageTask(attempt: Long, page: String): AutomationTask =
        AutomationTask({ work.isWorking(attempt) }, { error ->
            log.error(error) { "跳过页面操作：$page，原因：${error.message ?: error.javaClass.simpleName}" }
        })

    private fun resolve(schedule: WorkSchedule.Snapshot = WorkRuleStatus.scheduleSnapshot()): Target? {
        val now = LocalDateTime.now()
        val rule = schedule.current(now) ?: return null
        val settings = BattleNetAuthService.settings()
        val global = settings.selected.takeIf { settings.enabled }
        val conflicts = schedule.conflicts(now, global, BattleNetAuthService::profileIdentity)
        if (conflicts.isNotEmpty()) throw AutomationBlockedException(conflicts.first())
        val profile = rule.accountOr(global)?.let { ref ->
            BattleNetAuthService.readProfile(ref).also {
                if (!it.valid) throw AuthException(it.invalidReason!!)
            }
        }
        return Target(rule, profile)
    }

    private fun publish(stage: String, selected: Target? = target ?: active) {
        val name =
            selected?.profile?.let { "${it.displayName} · ${it.battleTag.orEmpty()} · ${it.region}" } ?: "未指定账号"
        val text = "$name · $stage"
        val attempt = revision
        runUI { if (attempt == revision) status.set(text) }
        log.info { "工作账号：$text；规则=${selected?.rule?.workTime?.start}–${selected?.rule?.workTime?.end}" }
    }

    private fun reconcileSafely() {
        if (PauseStatus.isPause || System.nanoTime() < retryNotBefore) return
        processingRevision = revision
        try {
            reconcile()
        } catch (_: CancellationException) {
            request()
        } catch (error: Exception) {
            handleFailure(error, processingRevision)
        }
    }

    private fun reconcile() {
        val schedule = WorkRuleStatus.scheduleSnapshot()
        fun superseded() =
            processingRevision != revision || work.paused || schedule !== WorkRuleStatus.scheduleSnapshot()

        val next = try {
            resolve(schedule)
        } catch (error: Exception) {
            if (superseded()) return
            throw error
        }
        if (superseded()) return
        synchronized(this) {
            if (superseded()) return
            val timedOut = timedOutTarget
            if (timedOut != null && next != null && timedOut.rule === next.rule && timedOut.sameAccount(next)) return
            timedOutTarget = null
        }
        if (starting) {
            if (next?.rule !== target?.rule || next?.profile?.profile != target?.profile?.profile ||
                (next != null && target?.sameAccount(next) != true)
            ) {
                invalidate()
                processingRevision = revision
            } else {
                if (System.nanoTime() - startedAt > TimeUnit.MINUTES.toNanos(4))
                    throw IllegalStateException("账号启动链路超时")
                return
            }
        }
        val previous = active
        val inGame = synchronized(this) {
            val screen = Mode.requestScreen()
            val playing = screen.current == ModeEnum.GAMEPLAY || screen.pending == ModeEnum.GAMEPLAY
            if (playing || (screen.current != null && screen.pending == null)) plans.observeGame(playing)
            playing
        }

        fun scheduleChanged() = superseded() || next?.rule !== schedule.current(LocalDateTime.now())
        when (plans.handoff(
            previous?.rule?.takeIf { work.working },
            next?.rule,
            next != null && previous != null && next.sameAccount(previous),
            inGame,
            restarting = restartRequested,
        )) {
            WorkHandoffEnum.WAIT_FOR_GAME -> {
                if (next?.rule !== target?.rule) {
                    target = next
                    publish("等待本局结束", next)
                }
                return
            }

            WorkHandoffEnum.KEEP_RULE -> {
                if (previous?.rule !== next?.rule && matching) {
                    val owner = plans.current ?: return
                    val page = Mode.requestScreen()
                    if (page.pending != null || page.current !in setOf(ModeEnum.BACON, ModeEnum.TOURNAMENT) ||
                        page.current != RunModeNavigation.destination(owner.plan.mode)
                    ) return
                    fun checkObservation() {
                        if (scheduleChanged() || plans.current !== owner || !matching || Mode.requestScreen() != page)
                            throw CancellationException("匹配观察所属页面或工作规则已改变")
                    }
                    if (DesktopRequestService.canStartMatching(page.current == ModeEnum.BACON, ::checkObservation)) {
                        synchronized(this) {
                            checkObservation()
                            matchingEnded(owner.plan)
                        }
                    }
                }
                return
            }

            WorkHandoffEnum.APPLY_RULE -> {
                val ready = checkNotNull(next)
                synchronized(this) {
                    if (scheduleChanged() || inOrEnteringGame() || !plans.applyHandoff(WorkHandoffEnum.APPLY_RULE)) return
                    active = ready
                    target = ready
                }
                DesktopRequestService.stopAll()
                Mode.reenter()
                publish(if (ready.profile == null) "未校验" else "战网账号已校验")
                return
            }

            WorkHandoffEnum.CANCEL_MATCHING -> {
                val owner = plans.current ?: return
                val cancelled = !GameUtil.isAliveOfGame() || cancelMatching {
                    if (scheduleChanged()) throw CancellationException("取消匹配时工作规则已改变")
                }
                synchronized(this) {
                    if (scheduleChanged()) return
                    val started = inOrEnteringGame()
                    if ((!cancelled && !started) || !plans.finishMatching(owner, started)) return
                }
            }

            WorkHandoffEnum.WAIT, WorkHandoffEnum.PREPARE_RULE -> if (restartRequested) plans.clear()
        }
        if (next == null) {
            synchronized(this) {
                if (scheduleChanged() || (previous != null && inOrEnteringGame()) ||
                    !plans.applyHandoff(WorkHandoffEnum.WAIT)
                ) return
                recoveryBackoff.reset()
                restartPlatform = false
                restartRequested = false
                if (!work.working && previous == null) return
                active = null
                target = null
            }
            val stopped = work.stopWorking(processingRevision) ?: return
            if (previous == null) {
                loginPid?.let { BattleNetAuthService.cancelAndAwait(it) }
            } else {
                publish("等待工作时段")
                WorkRuleListener.finishWork(previous.rule.operates, stopped)
            }
            return
        }
        val attempt = synchronized(this) {
            if (scheduleChanged() || matching || (work.working && !restartRequested && active != null && inOrEnteringGame()) ||
                !plans.applyHandoff(WorkHandoffEnum.PREPARE_RULE)
            ) return
            processingRevision = work.nextRevision()
            target = next
            active = null
            starting = true
            startedAt = System.nanoTime()
            processingRevision
        }
        publish("准备启动")
        TaskManager.closeAllTasks()
        checkAttempt(attempt)
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        while (!loginLock.tryLock(100, TimeUnit.MILLISECONDS)) {
            checkAttempt(attempt)
            if (System.nanoTime() >= deadline) throw IllegalStateException("旧登录任务尚未结束")
        }
        try {
            checkAttempt(attempt)
            loginPid?.let { BattleNetAuthService.cancelAndAwait(it) }
        } finally {
            loginLock.unlock()
        }
        if (restartRequested) {
            GameUtil.killGame(true)
            if (GameUtil.isAliveOfGame())
                throw IllegalStateException("等待旧炉石进程退出")
            if (restartPlatform) {
                GameUtil.killLoginPlatform()
                GameUtil.killPlatform()
                restartPlatform = false
            }
        }
        restartRequested = false
        checkAttempt(attempt)
        Mode.reset()
        if (work.startWorking(attempt)) Core.launchChain(attempt)
    }

    private fun checkAttempt(attempt: Long) {
        if (PauseStatus.isPause || attempt != revision || !starting)
            throw CancellationException("账号切换任务已失效")
        val current = resolve()
        if (attempt != revision || current?.rule !== target?.rule || current?.profile?.profile != target?.profile?.profile ||
            (current != null && target?.sameAccount(current) != true)
        )
            throw CancellationException("工作规则已改变")
    }

    fun login(attempt: Long) {
        while (!loginLock.tryLock(100, TimeUnit.MILLISECONDS)) checkAttempt(attempt)
        try {
            checkAttempt(attempt)
            val selected = target?.profile ?: return
            publish("检查战网账号")
            val pid = BattleNetAuthService.battleNetPid()
            loginPid = pid
            BattleNetAuthService.cancelAndAwait(pid)
            checkAttempt(attempt)
            val current = BattleNetAuthService.awaitAccount(pid) { checkAttempt(attempt) }
            checkAttempt(attempt)
            if (current.state == ClientAccountStateEnum.LOGGED_IN &&
                current.accountId == selected.accountId && current.region == selected.region
            ) {
                publish("战网账号已校验")
                return
            }
            publish("当前未登录目标账号，准备关闭旧游戏")
            AccountSwitchGameExit.close { checkAttempt(attempt) }
            checkAttempt(attempt)
            publish("登录战网")
            BattleNetAuthService.switchProfile(pid, selected.profile) { checkAttempt(attempt) }
            checkAttempt(attempt)
            if (GameUtil.isAliveOfGame()) {
                log.info { "登录期间检测到炉石进程，准备关闭游戏" }
                AccountSwitchGameExit.close { checkAttempt(attempt) }
            }
            checkAttempt(attempt)
            publish("启动炉石")
        } finally {
            loginLock.unlock()
        }
    }

    fun ready(attempt: Long) {
        synchronized(this) {
            checkAttempt(attempt)
            active = target
            starting = false
            if (!work.runtime.setLobbyAllowed(attempt, true) || !work.runtime.setStrategyAllowed(attempt, true))
                throw CancellationException("账号启动任务已失效")
            recoveryBackoff.ready()
            retryNotBefore = 0L
        }
        publish(if (active?.profile == null) "未校验" else "战网账号已校验")
    }

    fun checkReady(attempt: Long) {
        if (attempt != revision || !inputAllowed)
            throw CancellationException("账号未就绪或启动任务已失效")
    }

    private fun inOrEnteringGame(): Boolean = Mode.requestScreen().let {
        it.current == ModeEnum.GAMEPLAY || it.pending == ModeEnum.GAMEPLAY
    }

    internal fun isPlanCurrent(scope: WorkPlanScope): Boolean =
        !transitioning && !inOrEnteringGame() && scope.isCurrent(work.runtime, activeRule)

    @Synchronized
    internal fun checkMatching(expectedPlan: StrategyRunPlan? = null): WorkPlanScope {
        val attempt = revision
        val schedule = WorkRuleStatus.scheduleSnapshot()
        val next = resolve(schedule)
        val applied = active
        if (!work.runtime.isLobbyAllowed(attempt) || transitioning || inOrEnteringGame() || next == null || applied == null ||
            !next.sameAccount(applied) || schedule !== WorkRuleStatus.scheduleSnapshot()
        ) {
            request()
            throw CancellationException("当前工作规则尚未完成账号校验")
        }
        val scope = WorkPlanScope(attempt, next.rule)
        if (!scope.permitsMatching(work.runtime, activeRule, next.rule)) {
            request()
            throw CancellationException("当前工作规则或轮次已失效")
        }
        if (expectedPlan != null && UnifiedStrategyManager.activePlan !== expectedPlan) {
            throw CancellationException("当前工作规则的单局计划已失效")
        }
        return scope
    }

    @Synchronized
    internal fun confirmPlan(scope: WorkPlanScope, plan: StrategyRunPlan): GamePlanLifecycle.Prepared<StrategyRunPlan> {
        val current = checkMatching()
        return plans.publish(scope, plan, activeRule, current.rule, inOrEnteringGame())
            ?: throw CancellationException("准备策略时工作规则或轮次已改变")
    }

    @Synchronized
    fun matchingInput(expectedPlan: StrategyRunPlan? = null, input: () -> Unit) {
        val current = checkMatching(expectedPlan)
        val prepared = plans.current
        if (prepared == null || !plans.beginMatching(prepared, activeRule, current.rule, inOrEnteringGame())) {
            throw CancellationException("当前工作规则的策略尚未准备完成")
        }
        input()
    }

    @Synchronized
    internal fun ownsMatching(plan: StrategyRunPlan): Boolean =
        plans.current?.plan === plan && plans.ownsMatching

    @Synchronized
    internal fun matchingEnded(plan: StrategyRunPlan) {
        val prepared = plans.current ?: return
        val screen = Mode.requestScreen()
        if (prepared.plan !== plan || !isPlanCurrent(prepared.scope) || screen.pending != null ||
            screen.current != RunModeNavigation.destination(plan.mode)
        ) return
        plans.finishMatching(prepared, inOrEnteringGame())
        request()
    }

    @Synchronized
    internal fun gameCompleted(plan: StrategyRunPlan?) {
        if (plan != null) plans.finishGame(plan, inOrEnteringGame())
        request()
    }

    private fun cancelMatching(checkHandoff: () -> Unit): Boolean {
        val kind = GameWorkflow.next(enteringGame = inOrEnteringGame(), cancelMatching = true) ?: return true
        val attempt = revision
        val queued = Mode.requestScreen()
        val task = matchingWorkflow.begin(kind, attempt, queued.taskRevision) { work.isWorking(attempt) }
            ?: return false
        return try {
            MatchingCancellation.onHandoff(AutomationFailure::isCancellation) {
                confirmMatchingCancelled(queued) {
                    task.checkCurrent()
                    checkHandoff()
                }
            }
        } finally {
            task.cancel()
        }
    }

    private fun confirmMatchingCancelled(queued: RequestScreen, checkHandoff: () -> Unit): Boolean {
        checkHandoff()
        if (inOrEnteringGame()) return true
        if (Mode.requestScreen() != queued || queued.pending != null) return false
        publish("取消匹配")
        AbstractModeStrategy.cancelAllTask()
        DesktopRequestService.stopAll()
        val attempt = revision
        val checkCurrent = {
            checkHandoff()
            if (!work.isWorking(attempt)) throw CancellationException("取消匹配任务已失效")
        }
        val visuals = OpenCvVisualConfirmations()
        val confirmed = MatchingCancellation.cancel(
            queued.shared(), { Mode.requestScreen().shared() }, checkCurrent,
            gameClosed = { !GameUtil.isAliveOfGame() },
            prepareVisual = { operation, check -> visuals.prepare(VisualTarget(operation), check) },
            click = { control, check ->
                GameUtil.leftPageButtonClick(control, check)
            },
            exclusive = { action -> DesktopRequestGate.shared.acquire(checkCurrent).use { action() } },
        )
        if (!confirmed) log.warn { "取消匹配未确认，保留当前单局计划" }
        return confirmed
    }

    fun fail(error: Throwable, attempt: Long = revision) {
        executor.execute { handleFailure(error, attempt) }
    }

    private fun handleFailure(failure: Throwable, attempt: Long) {
        if (attempt != revision || PauseStatus.isPause || AutomationFailure.isCancellation(failure)) return
        val error = AutomationFailure.unwrap(failure)
        val message = (error as? AuthException)?.let { "${it.code.message}（${it.error.rawCode}）" }
            ?: error.message ?: "账号切换失败"
        val failedTarget = target ?: active
        if (AutomationFailure.requiresUser(error)) {
            if (!work.setPaused(true, attempt)) return
            log.error(error) { "自动运行需要人工处理：$message" }
            publish("需要处理：$message", failedTarget)
            if ((error as? AuthException)?.code != AuthErrorCodeEnum.SESSION_EXPIRED) SystemUtil.notice(message)
            return
        }
        val stopped = work.stopWorking(attempt) ?: return
        if (error is AuthException && error.code == AuthErrorCodeEnum.CLIENT_IDENTITY_TIMEOUT && failedTarget != null) {
            synchronized(this) {
                if (stopped != revision) return
                starting = false
                target = null
                active = null
                plans.clear()
                restartRequested = false
                restartPlatform = false
                timedOutTarget = failedTarget
                retryNotBefore = 0L
            }
            publish("$message，跳过当前工作时段", failedTarget)
            return
        }
        val delay = synchronized(this) {
            if (stopped != revision) return
            val seconds = recoveryBackoff.failed()
            starting = false
            target = null
            plans.clear()
            restartRequested = true
            restartPlatform = restartPlatform || AutomationFailure.requiresPlatformRestart(error)
            retryNotBefore = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds)
            seconds
        }
        log.warn(error) { "自动运行失败，${delay}秒后恢复：$message" }
        publish("${delay}秒后恢复：$message", failedTarget)
    }
}
