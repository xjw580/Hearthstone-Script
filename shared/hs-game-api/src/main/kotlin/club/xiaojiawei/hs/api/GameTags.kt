package club.xiaojiawei.hs.api

/**
 * 类型化协议标签，覆盖旧标签、玩家身份与待生效过载。
 * 正数标记保留协议存在性语义；原始未知标签仍可读取。
 * @author 肖嘉威
 * @date 2026/10/24
 */
object GameTags {
    /**
     * 从完整酒馆伤害记录累计的英雄受伤点数，包含护甲吸收的伤害。
     */
    val TAVERN_HERO_DAMAGE_TAKEN: TagKey<Int> = TagKey.nonNegativeInteger("TAVERN_HERO_DAMAGE_TAKEN")
    /**
     * 换牌状态。
     */
    val MULLIGAN_STATE: TagKey<String> = TagKey.text("MULLIGAN_STATE")
    /**
     * 当前游戏步骤。
     */
    val STEP: TagKey<String> = TagKey.text("STEP")
    /**
     * 下一游戏步骤。
     */
    val NEXT_STEP: TagKey<String> = TagKey.text("NEXT_STEP")
    /**
     * 玩家对局状态。
     */
    val PLAYSTATE: TagKey<String> = TagKey.text("PLAYSTATE")
    /**
     * 基础资源量。
     */
    val RESOURCES: TagKey<Int> = TagKey.nonNegativeInteger("RESOURCES")
    /**
     * 本回合已使用的资源量。
     */
    val RESOURCES_USED: TagKey<Int> = TagKey.nonNegativeInteger("RESOURCES_USED")
    /**
     * 本回合锁定的过载资源量。
     */
    val OVERLOAD_LOCKED: TagKey<Int> = TagKey.nonNegativeInteger("OVERLOAD_LOCKED")
    /**
     * 本回合的临时资源量。
     */
    val TEMP_RESOURCES: TagKey<Int> = TagKey.nonNegativeInteger("TEMP_RESOURCES")
    /**
     * 回合时间限制，单位为秒。
     */
    val TIMEOUT: TagKey<Int> = TagKey.nonNegativeInteger("TIMEOUT")
    /**
     * 回合数。
     */
    val TURN: TagKey<Int> = TagKey.nonNegativeInteger("TURN")
    /**
     * 本回合已抽取的牌数。
     */
    val NUM_CARDS_DRAWN_THIS_TURN: TagKey<Int> = TagKey.nonNegativeInteger("NUM_CARDS_DRAWN_THIS_TURN")
    /**
     * 本回合已使用的牌数。
     */
    val NUM_CARDS_PLAYED_THIS_TURN: TagKey<Int> = TagKey.nonNegativeInteger("NUM_CARDS_PLAYED_THIS_TURN")
    /**
     * 战场格数上限的覆盖值。
     */
    val MAX_SLOTS_PER_PLAYER_OVERRIDE: TagKey<Int> = TagKey.nonNegativeInteger("MAX_SLOTS_PER_PLAYER_OVERRIDE")
    /**
     * 生命值上限。
     */
    val HEALTH: TagKey<Int> = TagKey.nonNegativeInteger("HEALTH")
    /**
     * 耐久度。
     */
    val DURABILITY: TagKey<Int> = TagKey.nonNegativeInteger("DURABILITY")
    /**
     * 攻击力。
     */
    val ATK: TagKey<Int> = TagKey.nonNegativeInteger("ATK")
    /**
     * 法力值消耗。
     */
    val COST: TagKey<Int> = TagKey.nonNegativeInteger("COST")
    /**
     * 已受到的伤害。
     */
    val DAMAGE: TagKey<Int> = TagKey.nonNegativeInteger("DAMAGE")
    /**
     * 护甲值。
     */
    val ARMOR: TagKey<Int> = TagKey.nonNegativeInteger("ARMOR")
    /**
     * 生成时间计数。
     */
    val SPAWN_TIME_COUNT: TagKey<Int> = TagKey.nonNegativeInteger("SPAWN_TIME_COUNT")
    /**
     * 休眠唤醒条件附魔。
     */
    val DORMANT_AWAKEN_CONDITION_ENCHANT: TagKey<Int> = TagKey.nonNegativeInteger("DORMANT_AWAKEN_CONDITION_ENCHANT")
    /**
     * 卡牌品质。
     */
    val PREMIUM: TagKey<Int> = TagKey.nonNegativeInteger("PREMIUM")
    /**
     * 创建者实体 ID。
     */
    val CREATOR: TagKey<EntityId> = TagKey.nonNegativeInteger("CREATOR")
    /**
     * 地标使用后的冷却回合数。
     */
    val LOCATION_ACTION_COOLDOWN: TagKey<Int> = TagKey.nonNegativeInteger("LOCATION_ACTION_COOLDOWN")
    /**
     * 过载量。
     */
    val OVERLOAD: TagKey<Int> = TagKey.nonNegativeInteger("OVERLOAD")
    /**
     * 在场回合数。
     */
    val NUM_TURNS_IN_PLAY: TagKey<Int> = TagKey.nonNegativeInteger("NUM_TURNS_IN_PLAY")
    /**
     * 在手牌中的回合数。
     */
    val NUM_TURNS_IN_HAND: TagKey<Int> = TagKey.nonNegativeInteger("NUM_TURNS_IN_HAND")
    /**
     * 本回合已攻击的次数。
     */
    val NUM_ATTACKS_THIS_TURN: TagKey<Int> = TagKey.nonNegativeInteger("NUM_ATTACKS_THIS_TURN")
    /**
     * 疲劳计数。
     */
    val FATIGUE: TagKey<Int> = TagKey.nonNegativeInteger("FATIGUE")
    /**
     * 附着目标实体 ID。
     */
    val ATTACHED: TagKey<EntityId> = TagKey.nonNegativeInteger("ATTACHED")
    /**
     * 下回合承担的过载量。
     */
    val OVERLOAD_OWED: TagKey<Int> = TagKey.nonNegativeInteger("OVERLOAD_OWED")
    /**
     * 区域内位置。
     */
    val ZONE_POSITION: TagKey<Int> = TagKey.nonNegativeInteger("ZONE_POSITION")
    /**
     * 控制者的玩家协议编号。
     */
    val CONTROLLER: TagKey<PlayerId> = TagKey.nonNegativeInteger("CONTROLLER")
    /**
     * 玩家协议编号。
     */
    val PLAYER_ID: TagKey<PlayerId> = TagKey.nonNegativeInteger("PLAYER_ID")
    /**
     * 法术伤害加成。
     */
    val SPELLPOWER: TagKey<Int> = TagKey.integer("SPELLPOWER")
    /**
     * 是否为当前行动玩家。
     */
    val CURRENT_PLAYER: TagKey<Boolean> = TagKey.flag("CURRENT_PLAYER")
    /**
     * 是否为先手玩家。
     */
    val FIRST_PLAYER: TagKey<Boolean> = TagKey.flag("FIRST_PLAYER")
    /**
     * 是否已揭示。
     */
    val REVEALED: TagKey<Boolean> = TagKey.positiveFlag("REVEALED")
    /**
     * 是否为可交互对象。
     */
    val INTERACTABLE_OBJECT: TagKey<Boolean> = TagKey.positiveFlag("INTERACTABLE_OBJECT")
    /**
     * 是否为酒馆三连候选。
     */
    val BACON_TRIPLE_CANDIDATE: TagKey<Boolean> = TagKey.positiveFlag("BACON_TRIPLE_CANDIDATE")
    /**
     * 卡牌是否受到禁止打出的效果。
     */
    val LITERALLY_UNPLAYABLE: TagKey<Boolean> = TagKey.positiveFlag("LITERALLY_UNPLAYABLE")
    /**
     * 是否显示卡牌不可打出的视觉效果，例如手牌上的铁链。
     */
    val UNPLAYABLE_VISUALS: TagKey<Boolean> = TagKey.positiveFlag("UNPLAYABLE_VISUALS")
    /**
     * 是否被冻结。
     */
    val FROZEN: TagKey<Boolean> = TagKey.positiveFlag("FROZEN")
    /**
     * 是否已疲劳。
     */
    val EXHAUSTED: TagKey<Boolean> = TagKey.positiveFlag("EXHAUSTED")
    /**
     * 是否被沉默。
     */
    val SILENCED: TagKey<Boolean> = TagKey.positiveFlag("SILENCED")
    /**
     * 是否具有法术迸发。
     */
    val SPELLBURST: TagKey<Boolean> = TagKey.positiveFlag("SPELLBURST")
    /**
     * 是否具有嘲讽。
     */
    val TAUNT: TagKey<Boolean> = TagKey.positiveFlag("TAUNT")
    /**
     * 是否具有圣盾。
     */
    val DIVINE_SHIELD: TagKey<Boolean> = TagKey.positiveFlag("DIVINE_SHIELD")
    /**
     * 是否具有亡语。
     */
    val DEATHRATTLE: TagKey<Boolean> = TagKey.positiveFlag("DEATHRATTLE")
    /**
     * 是否具有剧毒。
     */
    val POISONOUS: TagKey<Boolean> = TagKey.positiveFlag("POISONOUS")
    /**
     * 是否具有光环。
     */
    val AURA: TagKey<Boolean> = TagKey.positiveFlag("AURA")
    /**
     * 是否具有潜行。
     */
    val STEALTH: TagKey<Boolean> = TagKey.positiveFlag("STEALTH")
    /**
     * 是否具有风怒。
     */
    val WINDFURY: TagKey<Boolean> = TagKey.positiveFlag("WINDFURY")
    /**
     * 是否具有超级风怒。
     */
    val MEGA_WINDFURY: TagKey<Boolean> = TagKey.positiveFlag("MEGA_WINDFURY")
    /**
     * 是否具有战吼。
     */
    val BATTLECRY: TagKey<Boolean> = TagKey.positiveFlag("BATTLECRY")
    /**
     * 是否具有发现。
     */
    val DISCOVER: TagKey<Boolean> = TagKey.positiveFlag("DISCOVER")
    /**
     * 是否具有相邻增益。
     */
    val ADJACENT_BUFF: TagKey<Boolean> = TagKey.positiveFlag("ADJACENT_BUFF")
    /**
     * 是否不能成为法术目标。
     */
    val CANT_BE_TARGETED_BY_SPELLS: TagKey<Boolean> = TagKey.positiveFlag("CANT_BE_TARGETED_BY_SPELLS")
    /**
     * 是否不能成为英雄技能目标。
     */
    val CANT_BE_TARGETED_BY_HERO_POWERS: TagKey<Boolean> = TagKey.positiveFlag("CANT_BE_TARGETED_BY_HERO_POWERS")
    /**
     * 是否不能成为对手的目标。
     */
    val CANT_BE_TARGETED_BY_OPPONENTS: TagKey<Boolean> = TagKey.positiveFlag("CANT_BE_TARGETED_BY_OPPONENTS")
    /**
     * 是否具有法术和英雄技能不可指定效果。
     */
    val ELUSIVE: TagKey<Boolean> = TagKey.positiveFlag("ELUSIVE")
    /**
     * 是否免疫。
     */
    val IMMUNE: TagKey<Boolean> = TagKey.positiveFlag("IMMUNE")
    /**
     * 磁力关键字，正数表示具有磁力。
     */
    val MAGNETIC: TagKey<Boolean> = TagKey.positiveFlag("MAGNETIC")
    /**
     * 是否具有模块化标记。
     */
    val MODULAR: TagKey<Boolean> = TagKey.positiveFlag("MODULAR")
    /**
     * 是否具有泰坦标记。
     */
    val TITAN: TagKey<Boolean> = TagKey.positiveFlag("TITAN")
    /**
     * 是否处于休眠状态。
     */
    val DORMANT: TagKey<Boolean> = TagKey.positiveFlag("DORMANT")
    /**
     * 是否可被突袭随从攻击。
     */
    val ATTACKABLE_BY_RUSH: TagKey<Boolean> = TagKey.positiveFlag("ATTACKABLE_BY_RUSH")
    /**
     * 攻击时是否免疫。
     */
    val IMMUNE_WHILE_ATTACKING: TagKey<Boolean> = TagKey.positiveFlag("IMMUNE_WHILE_ATTACKING")
    /**
     * 是否具有复生。
     */
    val REBORN: TagKey<Boolean> = TagKey.positiveFlag("REBORN")
    /**
     * 是否具有触发视觉效果标记。
     */
    val TRIGGER_VISUAL: TagKey<Boolean> = TagKey.positiveFlag("TRIGGER_VISUAL")
    /**
     * 是否具有吸血。
     */
    val LIFESTEAL: TagKey<Boolean> = TagKey.positiveFlag("LIFESTEAL")
    /**
     * 是否为硬币牌。
     */
    val COIN_CARD: TagKey<Boolean> = TagKey.positiveFlag("COIN_CARD")
    /**
     * 是否具有不可触碰标记。
     */
    val UNTOUCHABLE: TagKey<Boolean> = TagKey.positiveFlag("UNTOUCHABLE")
    /**
     * 是否具有突袭。
     */
    val RUSH: TagKey<Boolean> = TagKey.positiveFlag("RUSH")
    /**
     * 是否具有冲锋。
     */
    val CHARGE: TagKey<Boolean> = TagKey.positiveFlag("CHARGE")
    /**
     * 是否不能攻击。
     */
    val CANT_ATTACK: TagKey<Boolean> = TagKey.positiveFlag("CANT_ATTACK")
    /**
     * 是否为星舰组件。
     */
    val STARSHIP_PIECE: TagKey<Boolean> = TagKey.positiveFlag("STARSHIP_PIECE")
    /**
     * 是否为星舰。
     */
    val STARSHIP: TagKey<Boolean> = TagKey.positiveFlag("STARSHIP")
    /**
     * 是否为发射台。
     */
    val LAUNCHPAD: TagKey<Boolean> = TagKey.positiveFlag("LAUNCHPAD")
    /**
     * 是否隐藏属性数值。
     */
    val HIDE_STATS: TagKey<Boolean> = TagKey.positiveFlag("HIDE_STATS")
    /**
     * 是否隐藏费用。
     */
    val HIDE_COST: TagKey<Boolean> = TagKey.positiveFlag("HIDE_COST")
    /**
     * 是否具有噩梦奖励标记。
     */
    val IS_NIGHTMARE_BONUS: TagKey<Boolean> = TagKey.positiveFlag("IS_NIGHTMARE_BONUS")
    /**
     * 黑暗之赐实体 ID。
     */
    val DARK_GIFT_ENTITY: TagKey<EntityId> = TagKey.nonNegativeInteger("DARK_GIFT_ENTITY")
    /**
     * 是否具有黑暗之赐。
     */
    val HAS_DARK_GIFT: TagKey<Boolean> = TagKey.positiveFlag("HAS_DARK_GIFT")
    /**
     * 额外随从战吼的基础次数。
     */
    val EXTRA_MINION_BATTLECRIES_BASE: TagKey<Int> = TagKey.nonNegativeInteger("EXTRA_MINION_BATTLECRIES_BASE")
    /**
     * 是否可交易。
     */
    val TRADEABLE: TagKey<Boolean> = TagKey.positiveFlag("TRADEABLE")
    /**
     * 是否具有抉择。
     */
    val CHOOSE_ONE: TagKey<Boolean> = TagKey.positiveFlag("CHOOSE_ONE")
    /**
     * 是否可锻造。
     */
    val FORGE: TagKey<Boolean> = TagKey.positiveFlag("FORGE")
    /**
     * 卡牌类型。
     */
    val CARDTYPE: TagKey<CardTypeEnum> = TagKey.enumeration("CARDTYPE", CardTypeEnum::class.java, CardTypeEnum::fromTag)
    /**
     * 实体所在区域。
     */
    val ZONE: TagKey<ZoneEnum> = TagKey.enumeration("ZONE", ZoneEnum::class.java, ZoneEnum::fromTag)
    /**
     * 卡牌主种族。
     */
    val CARDRACE: TagKey<CardRaceEnum> = TagKey.enumeration("CARDRACE", CardRaceEnum::class.java, CardRaceEnum::fromTag)
    private val ALL: List<TagKey<*>> = java.util.List.of(
        MULLIGAN_STATE, STEP, NEXT_STEP, PLAYSTATE, RESOURCES,
        RESOURCES_USED, OVERLOAD_LOCKED, TEMP_RESOURCES, TIMEOUT, TURN,
        NUM_CARDS_DRAWN_THIS_TURN, NUM_CARDS_PLAYED_THIS_TURN, MAX_SLOTS_PER_PLAYER_OVERRIDE, HEALTH, DURABILITY, ATK,
        COST, DAMAGE, ARMOR, SPAWN_TIME_COUNT, DORMANT_AWAKEN_CONDITION_ENCHANT,
        PREMIUM, CREATOR, LOCATION_ACTION_COOLDOWN, OVERLOAD, NUM_TURNS_IN_PLAY,
        NUM_TURNS_IN_HAND, NUM_ATTACKS_THIS_TURN, FATIGUE, ATTACHED, OVERLOAD_OWED, ZONE_POSITION,
        CONTROLLER, PLAYER_ID, SPELLPOWER, CURRENT_PLAYER, FIRST_PLAYER,
        REVEALED, INTERACTABLE_OBJECT, BACON_TRIPLE_CANDIDATE, LITERALLY_UNPLAYABLE, UNPLAYABLE_VISUALS,
        FROZEN, EXHAUSTED, SILENCED, SPELLBURST, TAUNT, DIVINE_SHIELD,
        DEATHRATTLE, POISONOUS, AURA, STEALTH, WINDFURY,
        MEGA_WINDFURY, BATTLECRY, DISCOVER, ADJACENT_BUFF, CANT_BE_TARGETED_BY_SPELLS,
        CANT_BE_TARGETED_BY_HERO_POWERS, CANT_BE_TARGETED_BY_OPPONENTS, ELUSIVE, IMMUNE, MAGNETIC, MODULAR,
        TITAN, DORMANT, ATTACKABLE_BY_RUSH, IMMUNE_WHILE_ATTACKING, REBORN,
        TRIGGER_VISUAL, LIFESTEAL, COIN_CARD, UNTOUCHABLE, RUSH,
        CHARGE, CANT_ATTACK, STARSHIP_PIECE, STARSHIP, LAUNCHPAD,
        HIDE_STATS, HIDE_COST, IS_NIGHTMARE_BONUS, DARK_GIFT_ENTITY, HAS_DARK_GIFT, EXTRA_MINION_BATTLECRIES_BASE,
        TRADEABLE, CHOOSE_ONE,
        FORGE, CARDTYPE, ZONE, CARDRACE
    )
    private val BY_NAME: Map<String, TagKey<*>> = java.util.Map.copyOf(ALL.associateBy { it.name })
    /**
     * 已定义的类型化标签键。
     */
    val all: List<TagKey<*>> get() = ALL
    /**
     * 按协议名称查找标签键；未定义时返回 null。
     */
    fun find(name: String): TagKey<*>? =
        BY_NAME[name]
}
