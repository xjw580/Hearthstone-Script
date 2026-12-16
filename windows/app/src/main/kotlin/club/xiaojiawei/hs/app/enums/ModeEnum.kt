package club.xiaojiawei.hs.app.enums

import club.xiaojiawei.hs.app.interfaces.ModeStrategy
import club.xiaojiawei.hs.runtime.GameScreenEnum

/**
 * @author 肖嘉威
 * @date 2022/11/25 0:10
 */
enum class ModeEnum(val hasStrategy: Boolean = true) {

    STARTUP,
    LOGIN,
    HUB,
    TOURNAMENT,
    PACKOPENING,
    COLLECTIONMANAGER,
    ADVENTURE,
    LETTUCE_MAP,
    BACON,
    BACON_COLLECTION,
    GAMEPLAY,
    GAME_MODE,
    FATAL_ERROR,
    DRAFT,
    PVP_DUNGEON_RUN,
    FRIENDLY,
    TAVERN_BRAWL,
    LUCKY_DRAW,
    JOURNAL,
    UNKNOW(hasStrategy = false);

    val screen = GameScreenEnum.valueOf(name)
    val comment: String get() = screen.label
    var modeStrategy: ModeStrategy<*>? = null

    companion object {
        fun fromString(string: String): ModeEnum? = GameScreenEnum.parse(string)?.let { valueOf(it.name) }
    }

}
