package club.xiaojiawei.hs.app.initializer

import club.xiaojiawei.hs.app.enums.ModeEnum
import club.xiaojiawei.hs.app.interfaces.ModeStrategy

/**
 * @author 肖嘉威
 * @date 2023/7/4 11:33
 */
class BaseInitializer : AbstractInitializer() {

    private fun toCamelCase(snakeCase: String): String {
        return snakeCase.split("_")
            .joinToString("") { it.lowercase().replaceFirstChar { char -> char.uppercase() } }
    }

    override fun exec() {
        ModeEnum.entries.filter { it.hasStrategy }.forEach {
            it.modeStrategy =
                Class.forName("club.xiaojiawei.hs.app.strategy.mode." + toCamelCase(it.name) + "ModeStrategy").kotlin.objectInstance as ModeStrategy<*>?
        }
    }

}
