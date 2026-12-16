package club.xiaojiawei.hs.app.component

import club.xiaojiawei.controls.NotificationManager
import club.xiaojiawei.controls.NumberField
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.service.Service
import club.xiaojiawei.hs.app.utils.ConfigUtil
import club.xiaojiawei.hs.app.utils.runUI
import club.xiaojiawei.hs.common.util.isFalse

/**
 * @author 肖嘉威
 * @date 2025/3/24 17:46
 */
open class ConfigNumberField : NumberField() {
    var config: ConfigEnum? = null
        set(value) {
            isDisable = value?.isEnable != true
            isEditable = value?.isEnable == true
            value?.let {
                promptText = it.defaultValue
                text = ConfigUtil.getString(it)
            }
            field = value
        }

    var notificationManager: NotificationManager<Any>? = null

    private var interceptChange = false

    init {
        textProperty().addListener { _, oldValue, newValue ->
            config?.let {
                interceptChange.isFalse {
                    val newValueI = newValue.toIntOrNull()
                    if (newValueI != null) {
                        val oldValueI = oldValue.toIntOrNull() ?: newValueI
                        statusChangeCallback(oldValueI, newValueI)
                    }
                }
            }
        }
    }

    protected open fun statusChangeCallback(
        oldValue: Int,
        newValue: Int,
    ) {
        config?.let {
            ConfigUtil.putInt(it, newValue)
        }
        var res = true
        config?.service?.let { service ->
            res = (service as Service<Int>).intelligentStartStop(newValue)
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
                ConfigUtil.putInt(it, oldValue)
                interceptChange = true
                text = oldValue.toString()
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
