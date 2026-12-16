package club.xiaojiawei.hs.common.geometry

/**
 * 战场随从检测布局的对局模式。
 * @author 肖嘉威
 * @date 2026/12/3 20:57
 */
enum class MinionLayoutModeEnum(val fileName: String, private val label: String) {
    CONSTRUCTED("minion_layout_constructed.json", "传统对战随从布局"),
    BATTLEGROUNDS("minion_layout_battlegrounds.json", "酒馆战棋随从布局");

    override fun toString() = label

    companion object {
        fun fromGameType(gameType: String) = if (gameType == "GT_BATTLEGROUNDS") BATTLEGROUNDS else CONSTRUCTED
    }
}
