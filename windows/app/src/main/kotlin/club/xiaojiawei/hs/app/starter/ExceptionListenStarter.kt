package club.xiaojiawei.hs.app.starter

import club.xiaojiawei.hs.app.config.LISTEN_LOG_THREAD_POOL
import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.core.Core
import club.xiaojiawei.hs.app.core.TaskManager
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.listener.WorkRuleListener
import club.xiaojiawei.hs.app.plugin.*
import club.xiaojiawei.hs.app.service.AutomationBlockedException
import club.xiaojiawei.hs.app.service.AutomationFailure
import club.xiaojiawei.hs.app.service.WorkAccountCoordinator
import club.xiaojiawei.hs.app.status.Mode
import club.xiaojiawei.hs.app.utils.ConfigUtil
import club.xiaojiawei.hs.app.utils.GameUtil
import club.xiaojiawei.hs.automation.GameWorkflow
import club.xiaojiawei.hs.automation.ModeNavigation
import club.xiaojiawei.hs.automation.OfflineReconnectMonitor
import club.xiaojiawei.hs.automation.PowerLogIdleMonitor
import club.xiaojiawei.hs.common.geometry.VisualLayoutEnum
import club.xiaojiawei.hs.common.util.isFalse
import club.xiaojiawei.hs.runtime.GameResponseUnavailable
import club.xiaojiawei.hs.vision.capture.SharedFrames
import club.xiaojiawei.hs.runtime.visual.PageControls
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * @author 肖嘉威
 * @date 2024/9/28 21:58
 */
class ExceptionListenStarter : AbstractStarter() {

    private var errorScheduledFuture: ScheduledFuture<*>? = null
    private var offlineScheduledFuture: ScheduledFuture<*>? = null
    private val workflow = GameWorkflow()
    private var offlineTask: GameWorkflow.Task? = null

    @Volatile
    private var offlineMonitor: OfflineReconnectMonitor<OfflineFrame>? = null
    private var offlineFrames: SharedFrames.Lease? = null

    init {
        TaskManager.addTask(this)
    }

    private fun closeListener() {
        closeOfflineListener()
        errorScheduledFuture?.let {
            it.isDone.isFalse {
                it.cancel(true)
                errorScheduledFuture = null
            }
        }
    }

    @Synchronized
    override fun execStart(task: StarterTask) {
        if (!task.ownsNode) return
        closeListener()
        if (!WorkRuleListener.working) return
        log.info { "开始监听异常情况" }
        Core.powerIdle.reset()
        val interval = PowerLogIdleMonitor.CHECK_INTERVAL_MINUTES
        errorScheduledFuture = LISTEN_LOG_THREAD_POOL.scheduleWithFixedDelay({
            if (!isListening(task)) return@scheduleWithFixedDelay
            val minutes = Core.powerIdle.expiredMinutes { ConfigUtil.getLong(ConfigEnum.IDLE_MAXIMUM_TIME) }
            if (minutes != null && isListening(task)) {
                log.info { "Power 日志超过${minutes}分钟没有新增，准备重启游戏" }
                Core.restart()
                Core.powerIdle.reset()
            }
        }, interval, interval, TimeUnit.MINUTES)
        startOfflineListener(task)
    }

    private fun isListening(task: StarterTask) = task.ownsNode && WorkRuleListener.working

    @Synchronized
    private fun startOfflineListener(task: StarterTask) {
        if (!isListening(task)) return
        val attempt = task.attempt ?: WorkAccountCoordinator.revision
        val work = workflow.begin(GameWorkflow.KindEnum.RECONNECT, attempt, null) {
            isListening(task) && WorkAccountCoordinator.revision == attempt
        } ?: return
        offlineTask = work
        try {
            secondsMillis(ConfigEnum.OFFLINE_CHECK_INTERVAL)
            secondsMillis(ConfigEnum.OFFLINE_RECONNECT_TIMEOUT)
            val templates = ConfirmationTemplates.shared
            templates.prepare(ResultTemplates.OFFLINE)
            val disconnectReady = templates.status(ResultTemplates.DISCONNECTED).state == ConfigurationStateEnum.READY
            val matchingErrorReady =
                templates.status(ResultTemplates.MATCHING_ERROR).state == ConfigurationStateEnum.READY
            val frames = SharedGameFrames.shared.acquire(100)
            offlineFrames = frames
            fun current(sample: OfflineFrame): Boolean = work.isCurrent() && Mode.requestScreen() == sample.page &&
                    frames.isCurrent(sample.frame) &&
                    OfflineReconnectMonitor.isFresh(Duration.between(sample.frame.capturedAt, Instant.now()))

            fun click(sample: OfflineFrame, send: (() -> Unit) -> Boolean): Boolean {
                fun checkCurrent() {
                    work.checkCurrent()
                    if (!current(sample)) throw StaleOfflineFrame()
                }
                return try {
                    DesktopRequestGate.shared.acquire(::checkCurrent).use {
                        send(::checkCurrent)
                    }
                } catch (_: StaleOfflineFrame) {
                    false
                }
            }

            fun cancelReconnect(sample: OfflineFrame) = click(sample) { check ->
                val frame = frames.inputBoundary() ?: return@click false
                if (!current(sample.copy(frame = frame)) ||
                    !templates.matches(ResultTemplates.RECONNECTING, frame, reporter = null) ||
                    templates.matches(ResultTemplates.OFFLINE_INDICATOR, frame, reporter = null)
                ) return@click false
                val width = frame.image.width
                val height = frame.image.height
                val locator = DesktopGameLayout.locator(width, height, VisualLayoutEnum.LARGE_SCREEN)
                val button = ModeNavigation.requireInput(locator, PageControls.Connection.CANCEL_RECONNECT, null)
                GameUtil.reconnectAction(button, width, height, check)
            }

            val matchingErrorDialog = if (matchingErrorReady) {
                val recovery = OpenCvMatchingErrorRecovery(
                    clickConfirm = { button, width, height, checkCurrent ->
                        if (!GameUtil.reconnectAction(button, width, height, checkCurrent)) {
                            throw GameResponseUnavailable("开始游戏错误弹窗未接收输入")
                        }
                    },
                    initialFrameTimeout = Duration.ofSeconds(2),
                )
                OfflineReconnectMonitor.Dialog<OfflineFrame>(
                    matches = { templates.matches(ResultTemplates.MATCHING_ERROR, it.frame, reporter = null) },
                    dismiss = { sample ->
                        try {
                            DesktopRequestGate.shared.tryAcquire()?.use {
                                recovery.open {
                                    work.checkCurrent()
                                    if (Mode.requestScreen() != sample.page || !frames.isCurrent(sample.frame)) {
                                        throw StaleOfflineFrame()
                                    }
                                }.use { it.dismissIfPresent() }
                            } ?: false
                        } catch (_: StaleOfflineFrame) {
                            false
                        }
                    },
                )
            } else null
            val monitor = OfflineReconnectMonitor<OfflineFrame>(
                frameId = { it.frame.id },
                capturedAt = { it.frame.capturedAt },
                intervalMillis = { secondsMillis(ConfigEnum.OFFLINE_CHECK_INTERVAL) },
                timeoutMillis = { secondsMillis(ConfigEnum.OFFLINE_RECONNECT_TIMEOUT) },
                latestFrame = {
                    val page = Mode.requestScreen()
                    frames.latest().takeIf { frames.captureFailure == null }?.let { OfflineFrame(it, page) }
                },
                isCurrent = ::current,
                matchesOffline = { templates.matches(ResultTemplates.OFFLINE, it.frame, reporter = null) },
                matchesDisconnected = {
                    templates.matches(
                        ResultTemplates.OFFLINE_INDICATOR,
                        it.frame,
                        reporter = null
                    )
                },
                reconnectingDialog = OfflineReconnectMonitor.Dialog(
                    matches = { templates.matches(ResultTemplates.RECONNECTING, it.frame, reporter = null) },
                    dismiss = ::cancelReconnect,
                ),
                clickReconnect = { sample ->
                    click(sample) { GameUtil.reconnectAction(PageControls.Connection.RECONNECT, it) }
                },
                disconnectDialog = if (disconnectReady) {
                    OfflineReconnectMonitor.Dialog(
                        matches = { templates.matches(ResultTemplates.DISCONNECTED, it.frame, reporter = null) },
                        dismiss = { sample ->
                            click(sample) { check ->
                                val frame = sample.frame
                                val button = templates.popupButton(PageControls.Connection.CONFIRM_DISCONNECTED, frame)
                                GameUtil.reconnectAction(button, frame.image.width, frame.image.height, check)
                            }
                        },
                    )
                } else null,
                matchingErrorDialog = matchingErrorDialog,
                restart = { sample ->
                    if (current(sample)) {
                        OfflineReconnectMonitor.restartAfterTimeout { Core.restart() }
                        true
                    } else false
                },
                isActive = work::isCurrent,
            )
            offlineMonitor = monitor
            scheduleOffline(monitor, 0)
        } catch (failure: Exception) {
            closeOfflineListener()
            if (AutomationFailure.isCancellation(failure)) return
            OfflineReconnectMonitor.reportUnavailable(failure)
            if (!AutomationFailure.requiresUser(failure)) {
                offlineScheduledFuture = LISTEN_LOG_THREAD_POOL.schedule({
                    startOfflineListener(task)
                }, 10, TimeUnit.SECONDS)
            }
        }
    }

    private fun secondsMillis(key: ConfigEnum): Long {
        val seconds = ConfigUtil.getString(key).toIntOrNull()
        if (seconds == null || seconds < 1) throw AutomationBlockedException("${key.name}必须为正整数秒")
        return seconds * 1_000L
    }

    @Synchronized
    private fun scheduleOffline(monitor: OfflineReconnectMonitor<OfflineFrame>, delay: Long) {
        if (offlineMonitor !== monitor) return
        offlineScheduledFuture = LISTEN_LOG_THREAD_POOL.schedule({
            val next = monitor.pollOrRetry(AutomationFailure::isCancellation, AutomationFailure::requiresUser)
            if (next == null) closeOfflineListener(monitor) else scheduleOffline(monitor, next)
        }, delay, TimeUnit.MILLISECONDS)
    }

    @Synchronized
    private fun closeOfflineListener(expected: OfflineReconnectMonitor<OfflineFrame>? = offlineMonitor) {
        if (offlineMonitor !== expected) return
        offlineTask?.cancel()
        offlineTask = null
        offlineMonitor?.close()
        offlineMonitor = null
        offlineScheduledFuture?.cancel(true)
        offlineScheduledFuture = null
        offlineFrames?.close()
        offlineFrames = null
    }

    @Synchronized
    override fun stopAll() {
        super.stopAll()
        closeListener()
    }

    private data class OfflineFrame(val frame: SharedFrame, val page: RequestScreen)
    private class StaleOfflineFrame : Exception()

}
