package club.xiaojiawei.hs.builtin.settings

import club.xiaojiawei.hs.builtin.util.BuiltinPreferences
import club.xiaojiawei.hs.builtin.util.RadicalSettings
import club.xiaojiawei.hs.builtin.util.SearchSettingEnum
import club.xiaojiawei.hs.builtin.util.SearchSettingEnum.*
import club.xiaojiawei.hs.sdk.CardDefinitions
import club.xiaojiawei.hs.sdk.config.PluginConfig
import club.xiaojiawei.hs.sdk.config.PluginConfigPage
import club.xiaojiawei.kt.dsl.label
import club.xiaojiawei.kt.dsl.switch
import club.xiaojiawei.kt.ext.runUILater
import javafx.collections.FXCollections
import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.scene.Node
import javafx.scene.control.Button
import javafx.scene.control.ComboBox
import javafx.scene.control.TextField
import javafx.scene.layout.BorderPane
import javafx.scene.layout.GridPane
import javafx.scene.layout.HBox
import javafx.scene.text.Text
import javafx.util.StringConverter

/**
 * 按策略切换的内置插件设置页面。
 * @author 肖嘉威
 * @date 2026/11/6 20:49
 */
internal class BuiltinSettingsPage(
    private val config: PluginConfig, cards: CardDefinitions, strategies: List<Pair<String, String>>,
) : PluginConfigPage {
    private val radical = lazy { RadicalSettingsPane(RadicalSettings.parse(config.snapshot()).getOrThrow(), cards) }
    private val searchFields = linkedMapOf<String, TextField>()
    private val battlegroundsSimulation = switch {
        status(BuiltinPreferences.battlegroundsSimulationEnabled(config.snapshot()))
    }
    private val battlegroundsSimulationPane = label {
        alignLeft()
        text("启用模拟")
        graphic { battlegroundsSimulation }
    }
    private val status = Text()
    private val save = Button("保存配置").apply {
        id = "builtin-settings-save"
        styleClass.addAll("btn-ui", "btn-ui-small", "btn-ui-normal")
    }
    private val root = BorderPane().apply { padding = Insets(12.0) }

    init {
        val search = GridPane().apply { hgap = 16.0; vgap = 12.0; padding = Insets(16.0); id = "mcts-settings" }
        SearchSettingEnum.entries.forEachIndexed { row, setting ->
            val title = when (setting) {
                ITERATIONS -> "搜索迭代次数"
                DEPTH -> "搜索深度"
                NODES -> "搜索节点上限"
                MAX_MILLIS -> "搜索时间上限（毫秒）"
                WORK_LIMIT -> "模拟工作量上限"
                SEED -> "随机种子"
                MULLIGAN_MAX_KEEP_COST -> "起手保留最高费用"
            }
            val key = setting.key
            val input = TextField(config[key] ?: setting.defaultValue).apply {
                id = "mcts-${key.replace('.', '-')}"; prefColumnCount = 12
                styleClass.addAll("text-field-ui", "text-field-ui-small")
            }
            searchFields[key] = input
            search.addRow(row, Text(title), input)
        }
        val battlegrounds = HBox(battlegroundsSimulationPane).apply {
                id = "basic-battlegrounds-settings"
                padding = Insets(16.0)
        }
        val panels = mapOf<String, () -> Node>(
            "basic-constructed" to { radical.value },
            "mcts" to { search },
            "basic-battlegrounds" to { battlegrounds },
        )
        val configurableStrategies = strategies.filter { it.first in panels }
        val selector = ComboBox(FXCollections.observableArrayList(configurableStrategies)).apply {
            id = "builtin-settings-strategy"
            styleClass.addAll("combo-box-ui", "combo-box-ui-small", "combo-box-ui-normal")
            converter = object : StringConverter<Pair<String, String>>() {
                override fun toString(value: Pair<String, String>?) = value?.second.orEmpty()
                override fun fromString(value: String) = configurableStrategies.first { it.second == value }
            }
            prefWidth = 220.0
        }
        selector.valueProperty().addListener { _, _, selected -> root.center = panels[selected?.first]?.invoke() }
        root.top = HBox(selector).apply { padding = Insets(0.0, 0.0, 10.0, 0.0) }
        root.bottom = HBox(12.0, save, status).apply {
            alignment = Pos.CENTER_LEFT
            padding = Insets(10.0, 0.0, 0.0, 0.0)
        }
        selector.selectionModel.selectFirst()
        save.setOnAction {
            val draft = config.snapshot().toMutableMap()
            if (radical.isInitialized()) {
                draft.keys.removeIf { it.startsWith("radical.") }
                draft.putAll(radical.value.settings().values())
            }
            searchFields.forEach { (key, field) -> draft[key] = field.text.trim() }
            draft[BuiltinPreferences.BATTLEGROUNDS_SIMULATION_KEY] = battlegroundsSimulation.status.toString()
            val failure = runCatching {
                RadicalSettings.parse(draft).getOrThrow()
                BuiltinPreferences.validateSearchSettings(draft)
            }.exceptionOrNull()
            if (failure != null) {
                status.text = "保存失败：${failure.message}"
                return@setOnAction
            }
            config.snapshot().keys.filter { it !in draft }.forEach(config::remove)
            draft.forEach(config::put)
            save.isDisable = true
            config.save().whenComplete { _: Unit?, error: Throwable? ->
                runUILater {
                    save.isDisable = false
                    status.text =
                        if (error == null) "配置已保存" else "保存失败：${error.cause?.message ?: error.message}"
                }
            }
        }
    }

    override fun content(): Node = root

    override fun close() {
        if (radical.isInitialized()) radical.value.close()
    }
}
