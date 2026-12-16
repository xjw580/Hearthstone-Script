package club.xiaojiawei.hs.app.strategy.mode

import club.xiaojiawei.hs.app.bean.GameTaskBase
import club.xiaojiawei.hs.app.bean.GameTaskRes
import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.consts.*
import club.xiaojiawei.hs.app.dll.User32ExDll
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.enums.ModeEnum
import club.xiaojiawei.hs.app.plugin.ConfirmationTemplates
import club.xiaojiawei.hs.app.plugin.ResultTemplates
import club.xiaojiawei.hs.app.plugin.DesktopGameLayout
import club.xiaojiawei.hs.app.plugin.DesktopRequestGate
import club.xiaojiawei.hs.app.plugin.SharedFrame
import club.xiaojiawei.hs.app.plugin.SharedGameFrames
import club.xiaojiawei.hs.app.plugin.UnifiedStrategyManager
import club.xiaojiawei.hs.app.service.AutomationBlockedException
import club.xiaojiawei.hs.app.service.AutomationTask
import club.xiaojiawei.hs.app.statistics.DesktopStatistics
import club.xiaojiawei.hs.app.status.Mode
import club.xiaojiawei.hs.app.status.ScriptStatus
import club.xiaojiawei.hs.app.strategy.AbstractModeStrategy
import club.xiaojiawei.hs.app.utils.*
import club.xiaojiawei.hs.common.geometry.GameLayoutLocator.QuestJournal
import club.xiaojiawei.hs.common.geometry.GameLayoutLocator.QuestSlot
import club.xiaojiawei.hs.common.geometry.PixelRect
import club.xiaojiawei.hs.common.geometry.ProjectedInput
import club.xiaojiawei.hs.common.geometry.VisualLayoutEnum
import club.xiaojiawei.hs.host.statistics.STATISTICS_ZONE
import club.xiaojiawei.hs.runtime.GamePageEnum
import club.xiaojiawei.hs.runtime.PageEntryPreparation
import club.xiaojiawei.hs.runtime.ScreenModeLog
import club.xiaojiawei.hs.runtime.visual.PageControls
import club.xiaojiawei.hs.vision.capture.SharedFrames
import club.xiaojiawei.hs.vision.ocr.TesseractOptions
import java.io.File
import java.nio.file.Path
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.CancellationException

/**
 * 主界面
 * @author 肖嘉威
 * @date 2022/11/25 12:36
 */
object HubModeStrategy : AbstractModeStrategy<Any?>() {

    private data class QuestFrame(
        val journal: QuestJournal,
        val frame: SharedFrame,
        val daily: Map<Int, GameTaskBase>,
        val weekly: Map<Int, GameTaskBase>,
    )

    override fun wantEnter(task: AutomationTask) {
    }

    private fun ocrTask(frame: SharedFrame, instance: TesseractEx, popup: Boolean): QuestFrame? {
        val image = frame.image
        val locator = DesktopGameLayout.locator(image.width, image.height, VisualLayoutEnum.LARGE_SCREEN)
            ?: throw AutomationBlockedException("任务面板布局不可用")

        fun read(rect: PixelRect, name: String): String =
            image.crop(rect.left, rect.top, rect.width, rect.height).use { instance.doOCR(it, name) }
                .filterNot(Char::isWhitespace)

        val layouts = listOf(false, true).mapNotNull { locator.questJournal(eventActive = it, popup = popup) }
        if (layouts.isEmpty()) throw AutomationBlockedException("任务面板布局不可用")
        val journal = layouts.singleOrNull { read(it.dailyTitle, "taskTitle").contains("每日任务") } ?: return null
        fun readSlots(slots: List<QuestSlot>, name: String): Map<Int, GameTaskBase> =
            buildMap {
                slots.forEachIndexed { index, slot ->
                    val description = read(slot.description, name)
                    if (description.length > 5) put(index, GameTaskBase(description))
                }
            }

        return QuestFrame(
            journal, frame,
            readSlots(journal.daily, "dailyDesc"), readSlots(journal.weekly, "weeklyDesc"),
        )
    }

    internal fun handleTask(task: AutomationTask) {
        if (!ConfigUtil.getBoolean(ConfigEnum.AUTO_REFRESH_GAME_TASK)) return
        val popup = when (Mode.currMode) {
            ModeEnum.HUB -> if (Mode.prevMode == ModeEnum.JOURNAL) return else true
            ModeEnum.JOURNAL -> if (Mode.prevMode != ModeEnum.HUB) return else false
            else -> return
        }
        if (File(TESS_DATA_PATH).listFiles().isNullOrEmpty()) {
            log.warn { "tess数据集文件不存在，无法使用自动刷新任务功能" }
            return
        }
        val gameTask = ConfigExUtil.getGameTask()
        val canRefreshDailyTask = gameTask.refreshDailyTime.isBefore(LocalDate.now())
        val canRefreshWeeklyTask = gameTask.refreshWeeklyTime.isBefore(LocalDate.now())
        if (!canRefreshDailyTask && !canRefreshWeeklyTask) return

        val day = LocalDateTime.now().withHour(0).withMinute(0).withSecond(0).withNano(0)
        val latestDay = if (day > gameTask.updateTime) {
            day
        } else gameTask.updateTime

        val records = DesktopStatistics.store.records(
            latestDay.toInstant(STATISTICS_ZONE),
            LocalDateTime.now().plusDays(1).toInstant(STATISTICS_ZONE),
        )
        val minWarCount = 5
        if (records.size < minWarCount) {
            log.info { "对局数小于${minWarCount}把，放弃识别任务" }
            return
        }

        log.info { "准备识别${GAME_CN_NAME}任务" }

        val window = ScriptStatus.gameHWND ?: return
        if (User32ExDll.INSTANCE.IsIconic(window)) return
        SharedGameFrames.shared.acquire(100).use { frames ->
            val ocr = TesseractEx(TesseractOptions(Path.of(TESS_DATA_PATH), CHI_SIM_DATA))
            var shown: QuestFrame? = null
            try {
                checkPage(task)
                val initialFrame = frames.inputBoundary() ?: return
                val before = ocrTask(initialFrame, ocr, popup) ?: run {
                    if (popup) {
                        val checkCurrent = { checkPage(task) }
                        DesktopRequestGate.shared.acquire(checkCurrent).use {
                            GameUtil.leftPageButtonClick(PageControls.Hub.QUESTS, false, checkCurrent)
                        } ?: return
                    } else {
                        if (!ConfirmationTemplates.shared.matches(ResultTemplates.ENTER_JOURNAL, initialFrame)) return
                        val image = initialFrame.image
                        val tab = DesktopGameLayout.locator(image.width, image.height, VisualLayoutEnum.LARGE_SCREEN)
                            ?.journalQuestTab()?.input ?: return
                        if (!clickQuestPixel(task, frames, initialFrame, tab)) return
                    }
                    Thread.sleep(2000L)
                    checkPage(task)
                    ocrTask(frames.inputBoundary() ?: return, ocr, popup)
                } ?: return
                shown = before

                fun merge(observed: Map<Int, GameTaskBase>, saved: List<GameTaskBase>) =
                    observed.mapValues { (_, quest) -> saved.firstOrNull { it.desc == quest.desc } ?: quest }
                        .toMutableMap()

                val daily = merge(before.daily, gameTask.gameTaskRes.dailyTask)
                val weekly = merge(before.weekly, gameTask.gameTaskRes.weeklyTask)
                fun refresh(quests: Map<Int, GameTaskBase>, slots: List<QuestSlot>): Int? {
                    val index = quests.minByOrNull { it.value.time }?.key ?: return null
                    val bounds = slots[index].reroll
                    val button = ProjectedInput(bounds.midpoint(), bounds)
                    return index.takeIf { clickQuestPixel(task, frames, before.frame, button) }
                }

                val dailyIndex = if (canRefreshDailyTask) refresh(daily, before.journal.daily) else null
                if (dailyIndex != null) gameTask.refreshDailyTime = LocalDate.now()
                val weeklyIndex = if (canRefreshWeeklyTask) refresh(weekly, before.journal.weekly) else null
                if (weeklyIndex != null) gameTask.refreshWeeklyTime = LocalDate.now()

                if (dailyIndex != null || weeklyIndex != null) {
                    Thread.sleep(1000L)
                    checkPage(task)
                    shown = frames.inputBoundary()?.let { ocrTask(it, ocr, popup) }
                    shown?.let { after ->
                        dailyIndex?.let { index ->
                            after.daily[index]?.takeIf { it.desc != daily[index]?.desc }?.let { daily[index] = it }
                        }
                        weeklyIndex?.let { index ->
                            after.weekly[index]?.takeIf { it.desc != weekly[index]?.desc }?.let { weekly[index] = it }
                        }
                    }
                }
                gameTask.gameTaskRes = GameTaskRes(daily.values.toList(), weekly.values.toList())
                gameTask.updateTime = LocalDateTime.now()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                log.error(failure) { "读取或刷新游戏任务失败" }
            } finally {
                try {
                    if (popup && task.isCurrent() && window == ScriptStatus.gameHWND &&
                        !User32ExDll.INSTANCE.IsIconic(window)
                    ) {
                        shown?.let { observed ->
                            observed.journal.dismissControl?.input?.let { button ->
                                clickQuestPixel(task, frames, observed.frame, button)
                            }
                        }
                    }
                } finally {
                    ConfigExUtil.storeGameTask(gameTask)
                }
            }
        }
    }

    private fun clickQuestPixel(
        task: AutomationTask,
        frames: SharedFrames.Lease,
        frame: SharedFrame,
        target: ProjectedInput
    ): Boolean {
        fun checkCurrent() {
            checkPage(task)
            if (!frames.isCurrent(frame)) throw CancellationException("任务画面已失效")
        }
        return DesktopRequestGate.shared.acquire(::checkCurrent).use {
            GameUtil.leftPagePixelClick(target, frame.image.width, frame.image.height, ::checkCurrent) != null
        }
    }

    override fun beforeEnter(preparation: PageEntryPreparation) = DesktopLobbyPageEntry.prepare(preparation)

    override fun afterEnter(t: Any?, task: AutomationTask) {
        handleTask(task)
        if (!task.isCurrent()) return

        val runMode = UnifiedStrategyManager.effectivePlan().mode
        val target = RunModeNavigation.fromHub(runMode)
            ?: throw AutomationBlockedException("${runMode.comment}未启用")
        ScreenModeLog.navigatingFrom(GamePageEnum.HUB, target.shared)
        target.mode.modeStrategy?.wantEnter(task)
    }
}
