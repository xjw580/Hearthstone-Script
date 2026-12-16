package club.xiaojiawei.hs.runtime

import club.xiaojiawei.hs.runtime.visual.PageControls

/**
 * 游戏页面、页面日志值和控件路径
 * @author 肖嘉威
 * @date 2026/10/28 21:58
 */
enum class GamePageEnum(
    val mode: String,
    val operation: ConfirmationOperationEnum,
    val parent: GamePageEnum? = null,
    val entryControls: List<PageControlRef> = emptyList(),
    val backControl: PageControlRef? = null,
) {
    HUB("HUB", ConfirmationOperationEnum.ENTER_HUB),
    TOURNAMENT(
        "TOURNAMENT",
        ConfirmationOperationEnum.ENTER_TOURNAMENT,
        HUB,
        listOf(PageControls.Hub.CONSTRUCTED),
        PageControls.Constructed.BACK
    ),
    BACON(
        "BACON", ConfirmationOperationEnum.ENTER_BACON, HUB,
        listOf(PageControls.Hub.BATTLEGROUNDS), PageControls.Battlegrounds.BACK
    ),
    BACON_COLLECTION(
        "BACON_COLLECTION", ConfirmationOperationEnum.ENTER_BACON_COLLECTION, BACON,
        backControl = PageControls.BattlegroundsCollection.BACK
    ),
    COLLECTION(
        "COLLECTIONMANAGER",
        ConfirmationOperationEnum.ENTER_COLLECTION,
        HUB,
        listOf(PageControls.Hub.COLLECTION),
        PageControls.Collection.BACK
    ),
    GAME_MODE(
        "GAME_MODE", ConfirmationOperationEnum.ENTER_GAME_MODE, HUB,
        listOf(PageControls.Hub.OTHER_MODES), PageControls.OtherModes.BACK
    ),
    ADVENTURE(
        "ADVENTURE",
        ConfirmationOperationEnum.ENTER_ADVENTURE,
        GAME_MODE,
        listOf(
            PageControls.OtherModes.ADVENTURE,
            PageControls.OtherModes.CHOOSE
        ),
        PageControls.Adventure.BACK
    ),
    PRACTICE(
        "ADVENTURE", ConfirmationOperationEnum.ENTER_PRACTICE, ADVENTURE,
        listOf(PageControls.Adventure.PRACTICE)
    ),
    PRACTICE_DECK(
        "ADVENTURE", ConfirmationOperationEnum.ENTER_PRACTICE_DECK, PRACTICE,
        listOf(PageControls.Adventure.CHOOSE), PageControls.Constructed.BACK
    ),
    PRACTICE_OPPONENT(
        "ADVENTURE",
        ConfirmationOperationEnum.ENTER_PRACTICE_OPPONENT,
        PRACTICE_DECK,
        backControl = PageControls.Adventure.OPPONENT_BACK
    ),
    DRAFT(
        "DRAFT", ConfirmationOperationEnum.ENTER_DRAFT, HUB,
        listOf(PageControls.Hub.ARENA), PageControls.Arena.BACK
    ),
    TAVERN_BRAWL(
        "TAVERN_BRAWL",
        ConfirmationOperationEnum.ENTER_TAVERN_BRAWL,
        GAME_MODE,
        listOf(
            PageControls.OtherModes.TAVERN_BRAWL,
            PageControls.OtherModes.CHOOSE
        ),
        PageControls.TavernBrawl.BACK
    ),
    PACKOPENING(
        "PACKOPENING", ConfirmationOperationEnum.ENTER_PACKOPENING, HUB,
        listOf(PageControls.Hub.PACK_OPENING), PageControls.PackOpening.BACK
    ),
    JOURNAL(
        "JOURNAL", ConfirmationOperationEnum.ENTER_JOURNAL, HUB,
        listOf(PageControls.Hub.JOURNAL), PageControls.Journal.BACK
    ),
    LUCKY_DRAW(
        "LUCKY_DRAW", ConfirmationOperationEnum.ENTER_LUCKY_DRAW, HUB,
        listOf(PageControls.Hub.LUCKY_DRAW), PageControls.LuckyDraw.BACK
    ),
    FRIENDLY("FRIENDLY", ConfirmationOperationEnum.ENTER_FRIENDLY),
    LETTUCE_MAP(
        "LETTUCE_MAP", ConfirmationOperationEnum.ENTER_LETTUCE_MAP, GAME_MODE,
        backControl = PageControls.Mercenaries.BACK
    ),
    PVP_DUNGEON_RUN("PVP_DUNGEON_RUN", ConfirmationOperationEnum.ENTER_PVP_DUNGEON_RUN);

    fun satisfies(target: GamePageEnum): Boolean = this == target || this == PRACTICE && target == ADVENTURE
}

/**
 * 从确定来源页面进入相邻页面的控件序列
 * @author 肖嘉威
 * @date 2026/10/28 21:58
 */
data class PageNavigationStep(
    val source: GamePageEnum,
    val destination: GamePageEnum,
    val controls: List<PageControlRef>
)

data class PageControlRef(val id: String)
