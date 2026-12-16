package club.xiaojiawei.hs.app.component

import club.xiaojiawei.controls.NotificationManager
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.interfaces.Comment
import club.xiaojiawei.hs.app.service.Service
import club.xiaojiawei.hs.app.utils.ConfigUtil
import club.xiaojiawei.hs.app.utils.runUI
import javafx.beans.InvalidationListener
import javafx.beans.property.ObjectProperty
import javafx.beans.property.SimpleObjectProperty
import javafx.collections.ListChangeListener
import javafx.fxml.FXMLLoader
import javafx.scene.Node
import javafx.scene.control.ComboBox
import javafx.scene.control.ContentDisplay
import javafx.scene.control.ListCell

/**
 * 配置下拉选择框
 * @author 肖嘉威
 * @date 2026/11/14 21:12
 */
open class ConfigComboBox<T : Any> : ComboBox<T>() {

    var config: ConfigEnum? = null
        set(value) {
            field = value
            isDisable = value?.isEnable != true
            val previous = interceptChange
            interceptChange = true
            try {
                value?.options?.let {
                    @Suppress("UNCHECKED_CAST")
                    items.setAll(it as List<T>)
                }
                loadConfigValue()
            } finally {
                interceptChange = previous
            }
        }

    /**
     * 接管选项变更后的保存及业务处理；设置后不执行默认保存和服务调用。
     * 初始化读取不触发此回调，取消变更时由调用方恢复选项。
     */
    var configChangeHandler: ((T?, T) -> Unit)? = null

    private val notificationManagerProperty = SimpleObjectProperty<NotificationManager<Any>>()

    var notificationManager: NotificationManager<Any>?
        get() = notificationManagerProperty.get()
        set(value) {
            notificationManagerProperty.set(value)
        }

    fun notificationManagerProperty(): ObjectProperty<NotificationManager<Any>> = notificationManagerProperty

    private var interceptChange = false

    private val itemsListener = ListChangeListener<T> { loadConfigValue() }

    private var observedItems = items

    init {
        FXMLLoader(ConfigComboBox::class.java.getResource("/fxml/component/ConfigComboBox.fxml")).apply {
            setRoot(this@ConfigComboBox)
            setController(this@ConfigComboBox)
            load<Any>()
        }
        setCellFactory {
            object : ListCell<T>() {
                private val tipNode by lazy { TipNode() }

                override fun updateItem(item: T?, empty: Boolean) {
                    super.updateItem(item, empty)
                    text = null
                    graphic = null
                    contentDisplay = ContentDisplay.LEFT
                    if (empty || item == null) return
                    if (item is Node) {
                        graphic = item
                        return
                    }
                    text = converter?.toString(item) ?: item.toString()
                    if (item is Enum<*> && item is Comment && item.comment.isNotBlank()) {
                        tipNode.text = item.comment
                        graphic = tipNode
                        contentDisplay = ContentDisplay.RIGHT
                    }
                }
            }
        }
        items.addListener(itemsListener)
        itemsProperty().addListener(InvalidationListener {
            observedItems?.removeListener(itemsListener)
            observedItems = items
            observedItems?.addListener(itemsListener)
            loadConfigValue()
        })
        valueProperty().addListener { _, oldValue, newValue ->
            if (!interceptChange && config != null && newValue != null) {
                val handler = configChangeHandler
                if (handler == null) {
                    statusChangeCallback(oldValue, newValue)
                } else {
                    handler(oldValue, newValue)
                }
            }
        }
    }

    /**
     * 生成选项的配置值，与用于显示的 converter 无关。
     */
    protected open fun toConfigValue(item: T): String =
        config?.optionSerializer?.invoke(item) ?: if (item is Enum<*>) item.name else item.toString()

    private fun loadConfigValue() {
        val key = config ?: return
        val storedValue = ConfigUtil.getString(key)
        val selected = findConfigValue(key, storedValue) ?: findConfigValue(key, key.defaultValue)
        setValueSilently(selected)
    }

    private fun findConfigValue(key: ConfigEnum, storedValue: String): T? {
        val parser = key.optionParser ?: return items?.firstOrNull { toConfigValue(it) == storedValue }
        val parsed = parser(storedValue)
        return items?.firstOrNull { it == parsed }
    }

    private fun setValueSilently(selected: T?) {
        val previous = interceptChange
        interceptChange = true
        try {
            value = selected
        } finally {
            interceptChange = previous
        }
    }

    protected open fun statusChangeCallback(oldValue: T?, newValue: T) {
        val key = config ?: return
        val oldConfigValue = ConfigUtil.getString(key)
        val newConfigValue = toConfigValue(newValue)
        if (oldConfigValue == newConfigValue) return

        ConfigUtil.putString(key, newConfigValue)
        @Suppress("UNCHECKED_CAST")
        val service = key.service as Service<T>?
        val success = service?.intelligentStartStop(newValue) ?: true
        if (success) {
            if (oldValue != null) {
                service?.valueChanged(oldValue, newValue)
            }
            notificationManager?.let { nm ->
                runUI { nm.showSuccess("设置成功", 1) }
            }
        } else {
            ConfigUtil.putString(key, oldConfigValue)
            setValueSilently(oldValue)
            notificationManager?.let { nm ->
                runUI { nm.showError("设置失败", 3) }
            }
        }
    }
}
