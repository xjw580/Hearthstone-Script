package club.xiaojiawei.hs.app.controller.javafx.settings

import club.xiaojiawei.controls.NotificationManager
import club.xiaojiawei.hs.app.component.ConfigSwitch
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.enums.ConfigEnum.*
import club.xiaojiawei.hs.app.plugin.DesktopSurrenderSettings
import club.xiaojiawei.hs.app.utils.ConfigUtil
import club.xiaojiawei.hs.runtime.SurrenderSettings
import javafx.fxml.FXML
import javafx.scene.control.TextField

/**
 * 传统对战的投降设置。
 * @author 肖嘉威
 * @date 2026/12/18 16:13
 */
class StrategySettingsController {
    @FXML
    protected lateinit var turnLimit: TextField

    @FXML
    protected lateinit var lethal: ConfigSwitch

    @FXML
    protected lateinit var timeoutSeconds: TextField

    @FXML
    protected lateinit var winRateLimit: TextField

    @FXML
    protected lateinit var winStreakLimit: TextField

    @FXML
    protected lateinit var notificationManager: NotificationManager<Any>

    @FXML
    private fun initialize() {
        bind(turnLimit, OVER_TURN_SURRENDER)
        bind(timeoutSeconds, WAR_TIMEOUT_SURRENDER)
        bind(winRateLimit, MAXIMUM_WIN_RATE_LIMIT, SurrenderSettings.RATE_RANGE)
        bind(winStreakLimit, MAXIMUM_WIN_STREAK_LIMIT)
        lethal.statusProperty().addListener { _, _, _ -> DesktopSurrenderSettings.reload() }
    }

    private fun bind(field: TextField, key: ConfigEnum, range: IntRange = SurrenderSettings.LIMIT_RANGE) {
        fun display(value: Int) {
            field.text = if (value == -1 || key == WAR_TIMEOUT_SURRENDER && value == 0) "" else value.toString()
        }

        fun save() {
            val saved = ConfigUtil.getString(key).toInt()
            val value = if (field.text.isBlank()) -1 else field.text.trim().toIntOrNull()
            if (value == null || value !in range) {
                notificationManager.showError("请输入 ${range.first} 至 ${range.last} 的整数", 3)
                display(saved)
                return
            }
            if (saved != value) {
                ConfigUtil.putInt(key, value)
                DesktopSurrenderSettings.reload()
            }
            display(value)
        }

        display(ConfigUtil.getString(key).toInt())
        field.setOnAction { save() }
        field.focusedProperty().addListener { _, _, focused -> if (!focused) save() }
    }
}
