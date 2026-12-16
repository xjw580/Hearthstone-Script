package club.xiaojiawei.hs.sdk.cards

import club.xiaojiawei.hs.api.CardId
import club.xiaojiawei.hs.api.CardTypeEnum

/**
 * 招募分支中已知的共享卡池
 * @author 肖嘉威
 * @date 2026/11/21 14:43
 */
class TavernPool(
    cards: Map<CardId, TavernPoolCard>,
    available: Map<CardId, Int>,
    slotsByTier: Map<Int, List<CardTypeEnum>>,
    /**
     * 本分支在当前刷新结算后适用的常规刷新价格。
     */
    val refreshCost: Int,
    reservations: Map<SimEntityRef, List<CardId>> = emptyMap(),
) {
    /**
     * 仅包含本局开放种族和当前玩法允许抽到的商品，每种商品须有对应的卡牌基础定义。
     */
    val cards = frozenMap(cards)
    /**
     * 每种商品可供抽取的剩余副本数，须扣除所有玩家和货架已占用的副本。
     */
    val available = frozenMap(available)
    /**
     * 各酒馆等级从左到右的随从、酒馆法术席位。缺少当前等级时需单独提供刷新结果。
     */
    val slotsByTier = frozenMap(slotsByTier.mapValues { frozenList(it.value) })
    /**
     * 当前分支可归还副本的实体及其实际占用的卡号。初始化时需包含已知货架和己方持有的全部占用。
     * 同一卡号可重复出现。无占用的衍生物省略。
     */
    val reservations = frozenMap(reservations.mapValues { frozenList(it.value) })

    init {
        require(refreshCost >= 0 && this.available.keys == this.cards.keys && this.available.values.all { it >= 0 })
        require(this.slotsByTier.all { (tier, slots) -> tier > 0 && slots.all {
            it == CardTypeEnum.MINION || it == CardTypeEnum.BATTLEGROUND_SPELL
        } })
        val totals = this.available.toMutableMap()
        for (ids in this.reservations.values) for (id in ids) {
            val current = requireNotNull(totals[id]) { "占用副本不属于本局卡池：$id" }
            require(current < Int.MAX_VALUE) { "卡池副本数溢出：$id" }
            totals[id] = current + 1
        }
    }

    /**
     * 更新本分支的空闲和占用副本，原卡池可继续用于其他分支。
     */
    fun withInventory(available: Map<CardId, Int>, reservations: Map<SimEntityRef, List<CardId>>) =
        TavernPool(cards, available, slotsByTier, refreshCost, reservations)

    /**
     * 归还本玩家指定实体占用的所有副本。忽略没有占用的实体，金色随从按其实际合成副本归还。
     */
    fun release(refs: Collection<SimEntityRef>): TavernPool {
        if (refs.none { it in reservations }) return this
        val counts = available.toMutableMap()
        val held = reservations.toMutableMap()
        for (ref in refs) for (id in held.remove(ref).orEmpty()) {
            counts[id] = Math.incrementExact(counts.getValue(id))
        }
        return withInventory(counts, held)
    }
}

/**
 * 本局共享卡池中一种商品的上架条件和价格
 * @author 肖嘉威
 * @date 2026/11/21 14:43
 */
class TavernPoolCard(
    /**
     * 能够抽到此商品的最低酒馆等级。
     */
    val tier: Int,
    /**
     * 上架时拖购按钮在己方持续折扣光环生效之前的费用。
     */
    val cost: Int,
    /**
     * 每个剩余副本的相对抽取权重，常规等权副本使用 1。
     */
    val weight: Int = 1,
    tags: Map<String, Int> = emptyMap(),
    /**
     * 本局的酒馆法术是否属于可使随从获得属性值的候选池。明确指定时优先使用此值，未知时按已有规则判断。
     */
    val grantsMinionStats: Boolean? = null,
) {
    /**
     * 商品的基础属性修正，例如 ATK、HEALTH 或 BACON_SELL_VALUE。招募方的永久酒馆增益在上架时另行结算。
     */
    val tags = frozenMap(tags)

    init {
        require(tier > 0 && cost >= 0 && weight > 0)
    }
}
