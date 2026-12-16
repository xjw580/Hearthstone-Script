package club.xiaojiawei.hs.app.controller.javafx

import club.xiaojiawei.controls.ProgressModal
import club.xiaojiawei.hs.app.config.EXTRA_THREAD_POOL
import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.controller.javafx.view.StatisticsView
import club.xiaojiawei.hs.app.interfaces.StageHook
import club.xiaojiawei.hs.app.statistics.DesktopStatistics
import club.xiaojiawei.hs.app.utils.runUI
import club.xiaojiawei.hs.host.statistics.STATISTICS_ZONE
import club.xiaojiawei.hs.host.statistics.StatisticsFilter
import club.xiaojiawei.hs.host.statistics.StatisticsReport
import javafx.fxml.FXML
import javafx.geometry.Pos
import javafx.scene.chart.*
import javafx.scene.control.Label
import javafx.scene.input.MouseEvent
import javafx.scene.layout.StackPane
import javafx.util.StringConverter
import java.time.LocalDate
import kotlin.math.max

/**
 * 对局统计页。
 * @author 肖嘉威
 * @date 2025/3/13 23:52
 */
class StatisticsController : StatisticsView(), StageHook {

    data class StrategyItem(val id: String?, val name: String)

    private var progressContext: ProgressModal.ProgressContext? = null
    private var report: StatisticsReport? = null
    private var initialized = false
    private var syncingDates = false
    private var request = 0L

    override fun onShowing() {
        if (!initialized) {
            initialized = true
            strategyComboBox.converter = object : StringConverter<StrategyItem>() {
                override fun toString(value: StrategyItem?): String = value?.name.orEmpty()
                override fun fromString(value: String): StrategyItem? = null
            }
            val today = LocalDate.now(STATISTICS_ZONE)
            startDate.localDate = today
            endDate.localDate = today
            startDate.dateProperty().addListener { _, _, date -> updateDates { endDate.dateProperty().set(date) } }
            endDate.dateProperty().addListener { _, _, date -> updateDates { startDate.dateProperty().set(date) } }
            strategyComboBox.selectionModel.selectedItemProperty().addListener { _, _, _ -> showTimeline() }
        }
        loadData()
    }

    private fun updateDates(syncOtherDate: () -> Unit) {
        if (syncingDates) return
        if (bindIco.isVisible) {
            syncingDates = true
            try {
                syncOtherDate()
            } finally {
                syncingDates = false
            }
        }
        loadData()
    }

    private fun loadData() {
        val from = startDate.localDate
        val through = endDate.localDate
        val revision = ++request
        if (from != null && through != null && from > through) {
            progressContext?.finish()
            progressContext = null
            return
        }
        val filter = StatisticsFilter(from, through)
        if (progressContext == null) progressContext = mainProgressModal.show()
        EXTRA_THREAD_POOL.submit {
            val result = runCatching { DesktopStatistics.store.report(filter) }
            runUI {
                if (request != revision) return@runUI
                try {
                    result.fold(::render, { failure ->
                        log.error(failure) { "读取对局统计失败" }
                        report = null
                        strategyComboBox.items.clear()
                        listOf(
                            strategyPane,
                            runModePane,
                            wrPane,
                            timePane,
                            durationPane
                        ).forEach { it.children.clear() }
                        listOf(avgWR, totalEXP, totalDuration).forEach { it.text = "—" }
                        totalCount.text = "读取失败"
                    })
                } finally {
                    progressContext?.finish()
                    progressContext = null
                }
            }
        }
    }

    private fun render(reportData: StatisticsReport) {
        val selectedId = strategyComboBox.value?.id
        val strategies = reportData.strategies.map { StrategyItem(it.id, it.name) }
        val all = StrategyItem(null, "所有")
        report = null
        strategyComboBox.items.setAll(listOf(all) + strategies)
        strategyComboBox.selectionModel.select(strategies.firstOrNull { it.id == selectedId } ?: all)
        report = reportData

        strategyPane.children.setAll(pieChart("策略占比", reportData.byStrategy.values.map { games ->
            val name = games.first().strategy?.name ?: "未知"
            PieChart.Data("$name\t${games.size}次", games.size.toDouble())
        }))
        runModePane.children.setAll(pieChart("模式占比", reportData.modeCounts.map { (mode, count) ->
            PieChart.Data("${mode?.comment ?: "未知"}\t${count}次", count.toDouble())
        }))
        wrPane.children.setAll(BarChart(CategoryAxis().apply { label = "策略" }, NumberAxis(0.0, 100.0, 10.0)).apply {
            title = "策略胜率对比"
            isLegendVisible = false
            yAxis.label = "胜率 (%)"
            yAxis.isAutoRanging = false
            data.add(XYChart.Series<String, Number>().apply {
                for ((strategy, rate) in reportData.strategyWinRates) {
                    val percent = rate * 100
                    val point = XYChart.Data<String, Number>(strategy?.name ?: "未知", percent)
                    point.node = chartLabel("${"%.2f".format(percent)}%")
                    this.data.add(point)
                }
            })
        })

        val summary = reportData.summary
        totalCount.text = "${summary.games}（平局 ${summary.ties}，未知 ${summary.unknown}）"
        avgWR.text = summary.winRate?.let { "%.2f%%".format(it * 100) } ?: "—"
        totalEXP.text = summary.experience.toString()
        val minutes = summary.observedTime.toMinutes()
        totalDuration.text = "${minutes / 60}小时${minutes % 60}分钟"
        showTimeline()
    }

    private fun showTimeline() {
        val data = report?.forStrategy(strategyComboBox.value?.id) ?: return
        val hourlyCounts = data.hourlyCounts
        val hours = (0..23).associate { hour -> "${hour}点" to (hourlyCounts[hour] ?: 0) }
        val durations = data.durationCounts.toSortedMap().mapKeys { it.key.toString() }

        timePane.children.setAll(LineChart(CategoryAxis().apply { label = "时间" }, countAxis(hours.values)).apply {
            title = "活跃时间分布"
            isLegendVisible = false
            this.data.add(XYChart.Series<String, Number>().apply {
                for ((hour, count) in hours) this.data.add(XYChart.Data(hour, count))
            })
        })
        durationPane.children.setAll(
            BarChart(
                CategoryAxis().apply { label = "时长（分钟）" }, countAxis(durations.values),
            ).apply {
                title = "每局时长统计"
                isLegendVisible = false
                barGap = 1.0
                this.data.add(XYChart.Series<String, Number>().apply {
                    for ((minutes, count) in durations) {
                        val point = XYChart.Data<String, Number>(minutes, count)
                        point.node = chartLabel(count.toString())
                        this.data.add(point)
                    }
                })
            })
    }

    private fun countAxis(counts: Collection<Int>): NumberAxis {
        val minimum = counts.minOrNull() ?: 0
        val maximum = counts.maxOrNull() ?: 0
        return NumberAxis(
            max(minimum - 1, 0).toDouble(), maximum + 1.0, max((maximum - minimum + 2) / 10, 1).toDouble(),
        ).apply {
            label = "局数"
            isMinorTickVisible = false
        }
    }

    private fun pieChart(title: String, slices: List<PieChart.Data>) = PieChart().apply {
        this.title = title
        data.addAll(slices)
        startAngle = 90.0
    }

    private fun chartLabel(text: String) = StackPane(Label(text).apply {
        style = "-fx-font-size: 12px;-fx-padding: 1 0 0 0;"
    }).apply { alignment = Pos.TOP_CENTER }

    @FXML
    private fun changeStatus(mouseEvent: MouseEvent) {
        bindIco.isVisible = !bindIco.isVisible
        unBindIco.isVisible = !unBindIco.isVisible
    }
}
