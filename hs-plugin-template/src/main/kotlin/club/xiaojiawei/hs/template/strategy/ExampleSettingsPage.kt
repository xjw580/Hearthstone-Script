package club.xiaojiawei.hs.template.strategy

import club.xiaojiawei.hs.sdk.config.PluginConfig
import club.xiaojiawei.hs.sdk.config.PluginConfigPage
import club.xiaojiawei.kt.ext.runUILater
import javafx.scene.Node
import javafx.scene.control.Button
import javafx.scene.control.CheckBox
import javafx.scene.control.Label
import javafx.scene.control.TextField
import javafx.scene.layout.VBox

/**
 * 示例插件配置页面。
 * @author 肖嘉威
 * @date 2026/10/24
 */
internal class ExampleSettingsPage(private val config: PluginConfig) : PluginConfigPage {
    private val initial = ExampleConfiguration.parse(config.snapshot())
    private val enabled = CheckBox("启用示例策略").apply { isSelected = initial.enabled }
    private val maxKeepCost = TextField(initial.maxKeepCost.toString())
    private val status = Label()
    private val save = Button("保存配置")
    private val content = VBox(10.0, enabled, Label("起手保留最高费用"), maxKeepCost, save, status)

    init {
        save.setOnAction {
            val value = maxKeepCost.text.toIntOrNull()
            if (value == null || value !in 0..20) {
                status.text = "起手保留最高费用应为 0–20 的整数"
            } else {
                config.put("enabled", enabled.isSelected.toString())
                config.put("mulligan.maxKeepCost", value.toString())
                save.isDisable = true
                config.save().whenComplete { _, failure ->
                    runUILater {
                        save.isDisable = false
                        status.text =
                            if (failure == null) "配置已保存" else "保存失败：${failure.cause?.message ?: failure.message}"
                    }
                }
            }
        }
    }

    override fun content(): Node = content
}
