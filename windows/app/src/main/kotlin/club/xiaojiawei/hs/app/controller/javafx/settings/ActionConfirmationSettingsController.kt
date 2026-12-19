package club.xiaojiawei.hs.app.controller.javafx.settings

import club.xiaojiawei.controls.NotificationManager
import club.xiaojiawei.hs.app.component.Navigation
import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.plugin.ActionConfirmationSettings
import club.xiaojiawei.hs.app.plugin.ConfirmationOperationEnum
import club.xiaojiawei.hs.app.plugin.OperationDefaults
import club.xiaojiawei.hs.sdk.InputReadinessPolicyEnum
import club.xiaojiawei.kt.dsl.*
import club.xiaojiawei.kt.ext.addChildren
import javafx.fxml.FXML
import javafx.fxml.Initializable
import javafx.scene.Node
import javafx.scene.control.TextField
import javafx.scene.control.TitledPane
import javafx.scene.layout.VBox
import java.net.URL
import java.util.*

/**
 * 按操作编辑默认交互检查与结果确认
 *
 * @author 肖嘉威
 * @date 2026/10/28 21:49
 */
class ActionConfirmationSettingsController : Initializable {

    @FXML
    protected lateinit var navigation: Navigation

    @FXML
    protected lateinit var cardConfirmPane: TitledPane

    @FXML
    protected lateinit var notificationManager: NotificationManager<Any>

    private val settings = ActionConfirmationSettings()

    override fun initialize(location: URL?, resources: ResourceBundle?) {
        val groups = ConfirmationOperationEnum.entries.filterNot { it == ConfirmationOperationEnum.TURN_START }
            .groupBy { it.type }
        // 创建操作分组
        val sections = groups.map { (type, operations) ->
            val operationBox = comboBox(operations) {
                styleNormal()
                converter { it?.label ?: "" }
            }.apply { selectionModel.selectFirst() }
            val groupContent = vbox {
                addHBox {
                    +operationBox
                    alignCenter()
                    padding(bottom = 5.0)
                }
                add(OperationEditor(operations.first()))
                styleClass("settings-group")
            }
            // 每个分类只展示当前选中操作的编辑器。
            operationBox.valueProperty().addListener { _, _, operation ->
                if (operation != null) {
                    groupContent.children[1] = OperationEditor(operation)
                }
            }
            val pane = titledPane(type.label) {
                content(vbox {
                    +groupContent
                    styleClass("settings-list")
                })
                styleClass(
                    "titled-pane-ui",
                    "titled-pane-ui-big",
                    "titled-pane-ui-pure",
                    "item-titled-pane"
                )
            }

            pane
        }

        navigation.sections.addAll(0, sections)
    }

    /**
     * 单个操作的确认设置编辑器
     */
    private inner class OperationEditor(
        private val operation: ConfirmationOperationEnum
    ) : VBox() {

        // ==================== 检查选项 ====================

        private val logCheck = settingCheckBox(
            "日志确认",
            "logCheck",
            operation.canEditLogConfirmation
        )

        private val visualCheck = settingCheckBox(
            "视觉确认",
            "visualCheck",
            operation.supportsVisual
        )

        private val targetCheck = settingCheckBox(
            "检查目标可指向",
            "targetCheck",
            operation.supportsTarget
        )

        private val identityCheck = settingCheckBox(
            "身份确认",
            "identityCheck",
            operation.supportsIdentity
        )

        // ==================== 超时输入 ====================

        private val readinessTimeout = settingTimeout(
            "readinessTimeout",
            operation.supportsReadiness
        )

        private val targetTimeout = settingTimeout(
            "targetTimeout",
            operation.supportsTarget
        )

        private val logTimeout = settingTimeout(
            "logTimeout",
            operation.supportsLog
        )

        // ==================== 来源就绪策略 ====================

        private val readinessBox = comboBox(InputReadinessPolicyEnum.entries) {
            styleNormal(StyleSize.SMALL)
            id("readinessBox")
            disable(!operation.supportsReadiness)

            converter {
                when (it) {
                    InputReadinessPolicyEnum.IGNORE -> "不检查"
                    InputReadinessPolicyEnum.REQUIRE_READY -> "要求当前可操作"
                    InputReadinessPolicyEnum.WAIT_UNTIL_READY -> "等待可操作"
                    InputReadinessPolicyEnum.WAIT_THEN_EXECUTE -> "等待并操作"
                    null -> ""
                }
            }
        }

        // ==================== 保存按钮 ====================

        private val saveButton = button("保存") {
            style(styleSize = StyleSize.SMALL)
            id("saveOperation")
            onAction { save() }
        }

        init {
            id = operation.name
            spacing = 8.0
            styleClass.add("h-box")

            readinessTimeout.disableProperty().bind(
                readinessBox.valueProperty().isNotEqualTo(InputReadinessPolicyEnum.WAIT_UNTIL_READY)
                    .and(readinessBox.valueProperty().isNotEqualTo(InputReadinessPolicyEnum.WAIT_THEN_EXECUTE))
            )
            buildLayout()
            load()
        }

        /**
         * 构建编辑器布局
         */
        private fun buildLayout() {
            // 来源就绪设置
            if (operation.supportsReadiness) {
                addChildren(
                    settingRow(
                        settingLabel("来源就绪"),
                        readinessBox,
                        settingLabel("等待上限（ms）"),
                        readinessTimeout
                    )
                )
            }

            if (operation.supportsIdentity) addChildren(settingRow(identityCheck))

            // 目标可指向检查设置
            if (operation.supportsTarget) {
                addChildren(
                    settingRow(
                        targetCheck,
                        settingLabel("等待上限（ms）"),
                        targetTimeout
                    )
                )
            }

            // 日志、视觉确认及保存
            addChildren(
                settingRow(
                    *buildList<Node> {
                        add(logCheck)
                        if (operation.supportsVisual) add(visualCheck)

                        if (operation.supportsLog) {
                            add(settingLabel("日志等待（ms）"))
                            add(logTimeout)
                        }

                        add(saveButton)
                    }.toTypedArray()
                )
            )
        }

        /**
         * 加载操作配置
         */
        private fun load() {
            try {
                val value = settings.defaults(operation)

                logCheck.isSelected = value.log
                visualCheck.isSelected = value.visual
                readinessBox.value = value.sourceReadiness
                targetCheck.isSelected = value.checkTarget
                identityCheck.isSelected = value.checkIdentity

                readinessTimeout.text =
                    value.readinessTimeoutMillis.toString()

                targetTimeout.text =
                    value.targetTimeoutMillis.toString()

                logTimeout.text =
                    value.logTimeoutMillis.toString()
            } catch (failure: Exception) {
                saveButton.isDisable = true
                notifyError("读取失败", failure)
            }
        }

        /**
         * 保存操作配置
         */
        private fun save() {
            try {
                val previous = settings.defaults(operation)

                val defaults = OperationDefaults(
                    log = if (operation.supportsLog) {
                        logCheck.isSelected
                    } else {
                        previous.log
                    },
                    visual = if (operation.supportsVisual) {
                        visualCheck.isSelected
                    } else {
                        previous.visual
                    },
                    sourceReadiness = if (operation.supportsReadiness) {
                        readinessBox.value
                    } else {
                        previous.sourceReadiness
                    },
                    checkTarget = if (operation.supportsTarget) {
                        targetCheck.isSelected
                    } else {
                        previous.checkTarget
                    },
                    readinessTimeoutMillis = if (!readinessTimeout.isDisabled) {
                        millis(readinessTimeout)
                    } else {
                        previous.readinessTimeoutMillis
                    },
                    targetTimeoutMillis = if (operation.supportsTarget) {
                        millis(targetTimeout)
                    } else {
                        previous.targetTimeoutMillis
                    },
                    logTimeoutMillis = if (operation.supportsLog) {
                        millis(logTimeout)
                    } else {
                        previous.logTimeoutMillis
                    },
                    checkIdentity = operation.supportsIdentity && identityCheck.isSelected
                )

                settings.save(operation, defaults)
                notificationManager.showSuccess("保存成功", 1)
            } catch (failure: Exception) {
                notifyError("保存失败", failure)
            }
        }

        /**
         * 解析并校验ms数
         */
        private fun millis(field: TextField): Long =
            field.text.toLongOrNull()
                ?.takeIf { it > 0 }
                ?: throw IllegalArgumentException("等待时间须为正整数ms")

        /**
         * 显示错误通知并记录日志
         */
        private fun notifyError(message: String, failure: Exception) {
            val text = "$message：${failure.message}"
            notificationManager.showError(text, 3)
            log.error { text }
        }
    }

    // ==================== 当前页面专用组件 ====================

    /**
     * 设置复选框
     */
    private fun settingCheckBox(
        text: String,
        controlId: String,
        supported: Boolean
    ) = checkBox(text) {
        styleMain()
        id(controlId)
        disable(!supported)
    }

    /**
     * 设置超时输入框
     */
    private fun settingTimeout(
        controlId: String,
        supported: Boolean
    ) = textField {
        style(styleSize = StyleSize.SMALL)
        id(controlId)
        prefWidth(50.0)
        disable(!supported)
    }

    /**
     * 设置文本标签
     */
    private fun settingLabel(text: String) = label(text) {
        styleNormal(StyleSize.SMALL)
        styleRadius()
    }

    /**
     * 设置横向布局容器
     */
    private fun settingRow(vararg nodes: Node) = flowPane {
        gap(10.0)
        nodes.forEach { add(it) }
    }
}
