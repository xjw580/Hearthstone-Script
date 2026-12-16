package club.xiaojiawei.hs.app.component

import club.xiaojiawei.controls.NotificationManager
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.service.Service
import club.xiaojiawei.hs.app.utils.ConfigUtil
import club.xiaojiawei.hs.app.utils.runUI
import club.xiaojiawei.hs.common.util.isFalse
import javafx.beans.property.ObjectProperty
import javafx.beans.property.SimpleObjectProperty
import javafx.scene.control.CheckBox

/**
 * @author 肖嘉威
 * @date 2025/3/24 17:46
 */
open class ConfigCheckBox : CheckBox() {
    var config: ConfigEnum? = null
        set(value) {
            isDisable = value?.isEnable != true
            value?.let {
                interceptChange = true
                isSelected = ConfigUtil.getBoolean(it)
                interceptChange = false
            }
            field = value
        }

    private var notificationManagerProperty: ObjectProperty<NotificationManager<Any>> = SimpleObjectProperty()

    var notificationManager: NotificationManager<Any>?
        get() = notificationManagerProperty.get()
        set(value) {
            notificationManagerProperty.set(value)
        }

    fun notificationManagerProperty(): ObjectProperty<NotificationManager<Any>>? {
        return notificationManagerProperty
    }

    private var interceptChange = false

    init {
        selectedProperty().addListener { _, oldValue, newValue ->
            config?.let {
                interceptChange.isFalse {
                    statusChangeCallback(oldValue, newValue)
                }
            }
        }
    }

    protected open fun statusChangeCallback(
        oldValue: Boolean,
        newValue: Boolean,
    ) {
        config?.let {
            ConfigUtil.putBoolean(it, newValue)
        }
        var res = true
        config?.service?.let { service ->
            res = (service as Service<Boolean>).intelligentStartStop(newValue)
            service.valueChanged(oldValue, newValue)
        }
        if (res) {
            notificationManager?.let { nm ->
                runUI {
                    nm.showSuccess("设置成功", 1)
                }
            }
        } else {
            config?.let {
                ConfigUtil.putBoolean(it, oldValue)
                interceptChange = true
                isSelected = oldValue
                interceptChange = false
            }
            notificationManager?.let { nm ->
                runUI {
                    nm.showError("设置失败", 3)
                }
            }
        }
    }
}
