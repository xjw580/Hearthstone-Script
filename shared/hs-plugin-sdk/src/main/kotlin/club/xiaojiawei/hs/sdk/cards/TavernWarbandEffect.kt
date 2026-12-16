package club.xiaojiawei.hs.sdk.cards

/**
 * 酒馆战队的种族、属性与衍生效果
 * @author 肖嘉威
 * @date 2026/12/2 17:55
 */
sealed interface TavernWarbandEffect : Effect {
    /**
     * 每种随从类型选取一名友方随从，按来源的两个脚本数值强化攻血。
     * @property duration 属性附魔的持续时间。
     * @property growsWithTurnSpells 本回合施放的酒馆法术是否提高本次奖励。
     */
    data class BuffEachType(val duration: EffectDurationEnum, val growsWithTurnSpells: Boolean = false) :
        TavernWarbandEffect

    /**
     * 每有一个友方随从类型，来源就获得卡面攻血和一个随机额外关键词。
     */
    data object GainStatsAndKeywordPerType : TavernWarbandEffect

    /**
     * 移除本次攻击目标拥有的额外关键词。
     */
    data object StripAttackTargetKeywords : TavernWarbandEffect

    /**
     * 按观察到的卡面增长量永久提高来源对后续召唤的攻击力奖励。
     */
    data object ImproveSummonAttack : TavernWarbandEffect

    /**
     * 消灭选定随从，令来源获得持续到下回合的召唤亡语。
     * @property count 亡语召唤的数量。
     */
    data class SacrificeForDeathrattle(val count: Int) : TavernWarbandEffect

    /**
     * 为亡语的控制者召唤消灭前随从的复制，保留其附魔和能力。
     * @property minion 已移除外部光环的随从快照。
     * @property count 要召唤的复制数量。
     */
    data class SummonSacrificed(val minion: SimEntity, val count: Int) : TavernWarbandEffect

    /**
     * 从友方非时空扭曲随从中随机选择一名，将其原始版置入手牌。
     * @property count 同一随从的复制张数。
     */
    data class GainPlainCopies(val count: Int) : TavernWarbandEffect

    /**
     * 将两名攻击力最低的友方随从的属性值各乘以指定倍数。
     * @property factor 属性倍数。
     */
    data class MultiplyLowestAttackStats(val factor: Int) : TavernWarbandEffect

    /**
     * 将触发事件中的酒馆法术再次施放到原目标左边的随从。
     */
    data object RepeatSpellOnLeft : TavernWarbandEffect
}
