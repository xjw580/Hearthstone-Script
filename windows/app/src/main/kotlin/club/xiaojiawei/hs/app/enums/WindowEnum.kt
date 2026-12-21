package club.xiaojiawei.hs.app.enums

import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.consts.PROGRAM_NAME
import javafx.stage.Screen
import javafx.stage.StageStyle

/**
 * @author 肖嘉威
 * @date 2023/10/1 10:37
 */

private fun formatTitle(title: String): String = "${PROGRAM_NAME}-$title"

@Suppress("ktlint:standard:property-naming")
val SCREEN_WIDTH = Screen.getPrimary().bounds.width

@Suppress("ktlint:standard:property-naming")
val SCREEN_HEIGHT = Screen.getPrimary().bounds.height

enum class WindowEnum(
    val fxmlName: String,
    val title: String = "",
    val width: Double = -1.0,
    val height: Double = -1.0,
    val x: Double = -1.0,
    val y: Double = -1.0,
    val initXY: Boolean = true,
    val cache: Boolean = true,
    val alwaysOnTop: Boolean = false,
    val initStyle: StageStyle = StageStyle.DECORATED,
) {
    SETTINGS(
        "settings/settings.fxml",
        formatTitle("设置"),
        width = 695.0,
        height = 450.0,
    ),
    INIT_SETTINGS(
        "settings/initSettings.fxml",
        "初始设置"
    ),
    ADVANCED_SETTINGS(
        "settings/advancedSettings.fxml",
        "高级设置"
    ),
    ACCOUNT_MANAGEMENT(
        "settings/accountManagement.fxml",
        "账号管理"
    ),
    PLUGIN_SETTINGS(
        "settings/pluginSettings.fxml",
        "插件设置"
    ),
    STRATEGY_SETTINGS(
        "settings/strategySettings.fxml",
        "策略设置"
    ),
    CONFIRMATION_SETTINGS(
        "settings/confirmationSettings.fxml",
        "动作确认"
    ),
    CARD_CATALOG_SETTINGS(
        "settings/cardCatalogSettings.fxml",
        "卡牌资料"
    ),
    DEVELOPER_SETTINGS(
        "settings/developerSettings.fxml",
        "开发者选项"
    ),
    ABOUT(
        "settings/about.fxml", "关于", alwaysOnTop = true
    ),
    ANDROID_PROMOTION(
        "androidPromotion.fxml",
        formatTitle("安卓端"),
        alwaysOnTop = true,
        cache = false
    ),
    MAIN(
        "main.fxml",
        PROGRAM_NAME,
        215.0,
        652.0,
        SCREEN_WIDTH - 210.0,
        (SCREEN_HEIGHT - 652.0) / 2,
        alwaysOnTop = true,
    ),
    GAME_FRAME("gameFrame.fxml", title = formatTitle("游戏画面"), cache = false, alwaysOnTop = true),
    WORK_RULE_SETTINGS(
        "workRuleSettings.fxml",
        formatTitle("工作规则设置"),
        alwaysOnTop = true,
        cache = false
    ),
    STARTUP(
        "startup.fxml",
        formatTitle("启动页"),
        558.0,
        400.0,
    ),
    VERSION_MSG(
        "versionMsg.fxml",
        formatTitle("版本说明"),
        width = 550.0,
        cache = false,
    ),
    STATISTICS(
        "statistics.fxml",
        formatTitle("数据统计"),
        cache = false,
    ),
    GAME_DATA_ANALYSIS(
        "gameDataAnalysis.fxml",
        formatTitle("对局查看"),
        x = 0.0,
        y = 0.0,
        cache = false,
        alwaysOnTop = true,
    ),
    GAME_WINDOW_MODAL(
        "gameWindowModal.fxml",
        cache = false,
        alwaysOnTop = true,
        initStyle = StageStyle.TRANSPARENT,
    ),
    GAME_WINDOW_CONTROL_MODAL(
        "gameWindowModal.fxml",
        cache = false,
        alwaysOnTop = true,
        initStyle = StageStyle.TRANSPARENT,
    ), ;

    companion object {
        fun fromString(str: String?): WindowEnum? {
            if (str.isNullOrBlank()) return null
            return try {
                valueOf(str.uppercase())
            } catch (e: Exception) {
                log.error(e) { }
                null
            }
        }
    }
}
