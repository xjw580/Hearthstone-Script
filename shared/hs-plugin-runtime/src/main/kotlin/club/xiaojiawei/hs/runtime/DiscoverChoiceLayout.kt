package club.xiaojiawei.hs.runtime

import club.xiaojiawei.hs.api.*

/**
 * 按当前选择协议确定候选槽位布局。
 * @author 肖嘉威
 * @date 2026/10/24
 */
object DiscoverChoiceLayout {
    fun trinketLayout(view: ChoiceView): Boolean {
        val tags = view.source?.tags
        val flag = tags?.get("BACON_IS_MAGIC_ITEM_DISCOVER") ?: tags?.get("3565")
        return flag?.toIntOrNull()?.let { it != 0 } ?: view.isTrinketSelection
    }

    /**
     * 四张及以上共用亮边颜色，投影保留实际候选数。
     */
    fun borderGroup(count: Int): Int {
        require(count >= 2) { "选择就绪检查至少需要两个候选" }
        return count.coerceAtMost(4)
    }

    fun borderSuffix(count: Int): String = when (borderGroup(count)) {
        2 -> "two"
        3 -> "three"
        else -> "four"
    }

    fun requireSupported(snapshot: GameSnapshot, playerId: Int, choiceId: Int): ChoiceSnapshot {
        if (snapshot.syncStatus != SyncStatusEnum.SYNCHRONIZED)
            throw IllegalArgumentException("游戏观察尚未同步")
        val offered = snapshot.choices.values.filter { it.playerId == playerId && it.status == ChoiceStatusEnum.OFFERED }
        val choice = offered.singleOrNull()?.takeIf { it.id == choiceId }
            ?: throw IllegalArgumentException("当前选择请求不唯一或已经结束")
        if (choice.kind == ChoiceKindEnum.UNKNOWN)
            throw IllegalArgumentException("选择类型尚未识别")
        if (choice.kind != ChoiceKindEnum.GENERAL)
            throw IllegalArgumentException("此布局只支持普通选择")
        if (choice.metadata.visibility != ChoiceVisibilityEnum.SHOWN)
            throw IllegalArgumentException("选择页面尚未展示")
        val view = ChoiceView.choice(snapshot, playerId, choiceId)
        val count = choice.offeredEntityIds.size
        if (choice.minChoices < 1 || choice.maxChoices !in choice.minChoices..count ||
            choice.chosenEntityIds.isNotEmpty() || view.isTimewarpedTavern && count > 7 ||
            snapshot.gameType == "GT_BATTLEGROUNDS" && !view.isTimewarpedTavern && count < 2
        )
            throw IllegalArgumentException("此布局不支持当前候选数量或选择范围")
        if (choice.offeredEntityIds.any { it !in snapshot.entities })
            throw IllegalArgumentException("候选实体尚未解析")
        if (choice.offeredEntityIds.any { snapshot.entities[it]?.timelineChoice != null } &&
            !view.isTimelineChoice)
            throw IllegalArgumentException("时间线选择候选不完整")
        if (snapshot.gameType != "GT_BATTLEGROUNDS" && choice.offeredEntityIds.any {
                snapshot.entities[it]?.cardType == CardTypeEnum.BATTLEGROUND_TRINKET
            }) throw IllegalArgumentException("饰品选择只用于酒馆对局")
        // 采用协议候选顺序，不按实体标识或 ZONE_POSITION 排序。
        return choice
    }
}
