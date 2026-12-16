package club.xiaojiawei.hs.api

/**
 * 不可变的实体观测，不含模拟规则或操作能力。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class EntitySnapshot(
    id: EntityId,
    cardId: CardId?,
    name: String?,
    tags: Map<out String?, String?>?
) {
    /**
     * 对局内的实体 ID。
     */
    val id: EntityId = id

    /**
     * 卡牌定义编号，身份未知时为空字符串。
     */
    val cardId: CardId = cardId.orEmpty()

    /**
     * 时间线候选的操作含义；普通卡牌为 null。
     */
    val timelineChoice: TimelineChoiceEnum?
        get() = TimelineChoiceEnum.fromCardId(cardId)

    /**
     * 发动关键字。
     */
    val isInteractableObject: Boolean
        get() = GameTags.INTERACTABLE_OBJECT.read(tags["INTERACTABLE_OBJECT"] ?: tags["4089"]) == true

    /**
     * 是否可三连
     */
    val isBaconTripleCandidate: Boolean
        get() = isTrue(GameTags.BACON_TRIPLE_CANDIDATE)

    /**
     * 实体名称；未提供时为空字符串。
     */
    val name: String = name ?: ""

    /**
     * 原始协议标签。
     */
    val tags: Map<String, String> = ApiChecks.immutableMap(tags, "tags")

    init {
        ApiChecks.positive(id, "id")
    }

    /**
     * 所在区域。
     */
    val zone: ZoneEnum
        get() = tag(GameTags.ZONE) ?: ZoneEnum.UNKNOWN

    /**
     * 卡牌类型。
     */
    val cardType: CardTypeEnum = tag(GameTags.CARDTYPE) ?: CardTypeEnum.UNKNOWN

    /**
     * 当前观测的实体类型为普通法术或酒馆法术时返回 true；类型未知时返回 false。
     */
    val isSpell: Boolean
        get() = when (cardType) {
            CardTypeEnum.SPELL, CardTypeEnum.BATTLEGROUND_SPELL -> true
            else -> false
        }

    /**
     * 主要种族。
     */
    val cardRace: CardRaceEnum
        get() = tag(GameTags.CARDRACE) ?: CardRaceEnum.UNKNOWN

    /**
     * 控制者的玩家编号。
     */
    val controllerId: PlayerId
        get() = number(GameTags.CONTROLLER)

    /**
     * 区域内的协议位置，0 表示没有有效位置。
     */
    val zonePosition: Int
        get() = number(GameTags.ZONE_POSITION)

    /**
     * 游戏实体或玩家实体记录的战场格数覆盖值，未指定时为 0。
     */
    val maxSlotsPerPlayerOverride: Int
        get() = GameTags.MAX_SLOTS_PER_PLAYER_OVERRIDE.read(tags["MAX_SLOTS_PER_PLAYER_OVERRIDE"] ?: tags["2017"]) ?: 0

    /**
     * 当前费用。
     */
    val cost: Int
        get() = number(GameTags.COST)

    /**
     * 时空扭曲酒馆选择中此商品的实时时光标记价格；尚未观测到售价时返回 null。
     */
    val timewarpPrice: Int?
        get() = BattlegroundsActions.timewarpPrice(cardId, tags)

    /**
     * 当前攻击力。
     */
    val attack: Int
        get() = number(GameTags.ATK)

    /**
     * 最大生命值；武器和地标也使用 HEALTH 标签。
     */
    val maxHealth: Int
        get() = number(GameTags.HEALTH)

    /**
     * 已受到的伤害。
     */
    val damage: Int
        get() = number(GameTags.DAMAGE)

    /**
     * 护甲值。
     */
    val armor: Int
        get() = number(GameTags.ARMOR)

    /**
     * 创建者的实体编号；没有对应实体时返回 null。
     */
    val creatorId: EntityId?
        get() = positiveReference(GameTags.CREATOR)

    /**
     * 附着目标的实体编号；没有对应实体时返回 null。
     */
    val attachedEntityId: EntityId?
        get() = positiveReference(GameTags.ATTACHED)

    /**
     * 旧协议 DURABILITY 标签记录的耐久值。
     */
    val durability: Int
        get() = number(GameTags.DURABILITY)

    /**
     * 生成时间计数。
     */
    val spawnTimeCount: Int
        get() = number(GameTags.SPAWN_TIME_COUNT)

    /**
     * 休眠唤醒条件附魔的标签值。
     */
    val dormantAwakenConditionEnchant: Int
        get() = number(GameTags.DORMANT_AWAKEN_CONDITION_ENCHANT)

    /**
     * 卡牌品质标签值。
     */
    val premium: Int
        get() = number(GameTags.PREMIUM)

    /**
     * 法术伤害加成，允许负值。
     */
    val spellPower: Int
        get() = number(GameTags.SPELLPOWER)

    /**
     * 地标行动冷却值。
     */
    val locationActionCooldown: Int
        get() = number(GameTags.LOCATION_ACTION_COOLDOWN)

    /**
     * 过载值。
     */
    val overload: Int
        get() = number(GameTags.OVERLOAD)

    /**
     * 在场回合数。
     */
    val turnsInPlay: Int
        get() = number(GameTags.NUM_TURNS_IN_PLAY)

    /**
     * 在手回合数。
     */
    val turnsInHand: Int
        get() = number(GameTags.NUM_TURNS_IN_HAND)

    /**
     * 本回合已攻击的次数。
     */
    val attacksThisTurn: Int
        get() = number(GameTags.NUM_ATTACKS_THIS_TURN)

    /**
     * 是否已揭示。
     */
    val isRevealed: Boolean
        get() = isTrue(GameTags.REVEALED)

    /**
     * 卡牌是否受到禁止打出的效果。
     */
    val isLiterallyUnplayable: Boolean
        get() = isTrue(GameTags.LITERALLY_UNPLAYABLE)

    /**
     * 是否显示卡牌不可打出的视觉效果，例如手牌上的铁链。
     */
    val hasUnplayableVisuals: Boolean
        get() = isTrue(GameTags.UNPLAYABLE_VISUALS)

    /**
     * 是否冻结。
     */
    val isFrozen: Boolean
        get() = isTrue(GameTags.FROZEN)

    /**
     * 是否已耗尽行动。
     */
    val isExhausted: Boolean
        get() = isTrue(GameTags.EXHAUSTED)

    /**
     * 是否被沉默。
     */
    val isSilenced: Boolean
        get() = isTrue(GameTags.SILENCED)

    /**
     * 是否具有法术迸发。
     */
    val isSpellburst: Boolean
        get() = isTrue(GameTags.SPELLBURST)

    /**
     * 是否具有嘲讽。
     */
    val isTaunt: Boolean
        get() = isTrue(GameTags.TAUNT)

    /**
     * 是否具有圣盾。
     */
    val isDivineShield: Boolean
        get() = isTrue(GameTags.DIVINE_SHIELD)

    /**
     * 是否具有亡语。
     */
    val isDeathrattle: Boolean
        get() = isTrue(GameTags.DEATHRATTLE)

    /**
     * 是否具有剧毒。
     */
    val isPoisonous: Boolean
        get() = isTrue(GameTags.POISONOUS)

    /**
     * 是否具有光环。
     */
    val isAura: Boolean
        get() = isTrue(GameTags.AURA)

    /**
     * 是否潜行。
     */
    val isStealth: Boolean
        get() = isTrue(GameTags.STEALTH)

    /**
     * 是否具有风怒。
     */
    val isWindfury: Boolean
        get() = isTrue(GameTags.WINDFURY)

    /**
     * 是否具有超级风怒。
     */
    val isMegaWindfury: Boolean
        get() = isTrue(GameTags.MEGA_WINDFURY)

    /**
     * 是否具有战吼。
     */
    val isBattlecry: Boolean
        get() = isTrue(GameTags.BATTLECRY)

    /**
     * 是否具有发现。
     */
    val isDiscover: Boolean
        get() = isTrue(GameTags.DISCOVER)

    /**
     * 是否具有相邻增益。
     */
    val isAdjacentBuff: Boolean
        get() = isTrue(GameTags.ADJACENT_BUFF)

    /**
     * 实体是否具有指向手牌的标记，实际可选目标仍由本次选项或选择请求决定。
     */
    val canTargetCardsInHand: Boolean
        get() = ((tags["CAN_TARGET_CARDS_IN_HAND"] ?: tags["1508"])?.toIntOrNull() ?: 0) > 0

    /**
     * 是否无法成为法术目标。
     */
    val isCantBeTargetedBySpells: Boolean
        get() = isTrue(GameTags.CANT_BE_TARGETED_BY_SPELLS)

    /**
     * 是否无法成为英雄技能目标。
     */
    val isCantBeTargetedByHeroPowers: Boolean
        get() = isTrue(GameTags.CANT_BE_TARGETED_BY_HERO_POWERS)

    /**
     * 是否无法成为对手指定的目标。
     */
    val isCantBeTargetedByOpponents: Boolean
        get() = isTrue(GameTags.CANT_BE_TARGETED_BY_OPPONENTS)

    /**
     * 是否具有扰魔。
     */
    val isElusive: Boolean
        get() = isTrue(GameTags.ELUSIVE)

    /**
     * 是否免疫。
     */
    val isImmune: Boolean
        get() = isTrue(GameTags.IMMUNE)

    /**
     * 是否具有磁力。
     */
    val isMagnetic: Boolean
        get() = if (GameTags.MAGNETIC.name in tags) isTrue(GameTags.MAGNETIC) else isTrue(GameTags.MODULAR)

    /**
     * 是否为泰坦。
     */
    val isTitan: Boolean
        get() = isTrue(GameTags.TITAN)

    /**
     * 是否休眠。
     */
    val isDormant: Boolean
        get() = isTrue(GameTags.DORMANT)

    /**
     * 是否可被突袭攻击。
     */
    val isAttackableByRush: Boolean
        get() = isTrue(GameTags.ATTACKABLE_BY_RUSH)

    /**
     * 是否在攻击时免疫。
     */
    val isImmuneWhileAttacking: Boolean
        get() = isTrue(GameTags.IMMUNE_WHILE_ATTACKING)

    /**
     * 是否具有复生。
     */
    val isReborn: Boolean
        get() = isTrue(GameTags.REBORN)

    /**
     * 是否具有触发视觉标记。
     */
    val isTriggerVisual: Boolean
        get() = isTrue(GameTags.TRIGGER_VISUAL)

    /**
     * 是否具有吸血。
     */
    val isLifesteal: Boolean
        get() = isTrue(GameTags.LIFESTEAL)

    /**
     * 是否具有幸运币标签。
     */
    val isCoinCard: Boolean
        get() = isTrue(GameTags.COIN_CARD)

    /**
     * 通过幸运币标签识别皮肤变体；经典卡号用于缺少该标签的旧日志。
     */
    val isCoin: Boolean
        get() = isCoinCard || cardId == "GAME_005"

    /**
     * 是否不可触碰。
     */
    val isUntouchable: Boolean
        get() = isTrue(GameTags.UNTOUCHABLE)

    /**
     * 是否具有突袭。
     */
    val isRush: Boolean
        get() = isTrue(GameTags.RUSH)

    /**
     * 是否具有冲锋。
     */
    val isCharge: Boolean
        get() = isTrue(GameTags.CHARGE)

    /**
     * 是否无法攻击。
     */
    val isCantAttack: Boolean
        get() = isTrue(GameTags.CANT_ATTACK)

    /**
     * 是否为星舰组件。
     */
    val isStarshipPiece: Boolean
        get() = isTrue(GameTags.STARSHIP_PIECE)

    /**
     * 是否为星舰。
     */
    val isStarship: Boolean
        get() = isTrue(GameTags.STARSHIP)

    /**
     * 是否为发射台。
     */
    val isLaunchpad: Boolean
        get() = isTrue(GameTags.LAUNCHPAD)

    /**
     * 是否隐藏属性。
     */
    val isHideStats: Boolean
        get() = isTrue(GameTags.HIDE_STATS)

    /**
     * 是否隐藏费用。
     */
    val isHideCost: Boolean
        get() = isTrue(GameTags.HIDE_COST)

    /**
     * 是否具有梦魇加成。
     */
    val isNightmareBonus: Boolean
        get() = isTrue(GameTags.IS_NIGHTMARE_BONUS)

    /**
     * 候选牌对应的黑暗之赐实体编号；未关联时返回 null。
     */
    val darkGiftEntityId: EntityId?
        get() = positiveReference(GameTags.DARK_GIFT_ENTITY)

    /**
     * 是否已获得黑暗之赐强化。
     */
    val isDarkGiftEnhanced: Boolean
        get() = isTrue(GameTags.HAS_DARK_GIFT)

    /**
     * 该随从的额外战吼次数。
     */
    val extraMinionBattlecries: Int
        get() = number(GameTags.EXTRA_MINION_BATTLECRIES_BASE)

    /**
     * 是否可交易。
     */
    val isTradeable: Boolean
        get() = isTrue(GameTags.TRADEABLE)

    /**
     * 是否具有抉择。
     */
    val isChooseOne: Boolean
        get() = isTrue(GameTags.CHOOSE_ONE)

    /**
     * 是否可锻造。
     */
    val isForge: Boolean
        get() = isTrue(GameTags.FORGE)

    /**
     * 缺失的布尔和整数标签分别返回 false 和 0，其他类型返回 null；非法值抛出异常。
     */
    fun <T : Any> tag(key: TagKey<T>): T? {
        return key.read(tags[key.name])
    }

    /**
     * 读取布尔标签状态，缺失时返回 FALSE。
     */
    fun flag(key: TagKey<Boolean>): FlagStateEnum = FlagStateEnum.from(tag(key))

    /**
     * 判断实体布尔标签是否为 TRUE。
     */
    fun isTrue(key: TagKey<Boolean>): Boolean = flag(key).isTrue

    /**
     * 判断实体布尔标签是否为 FALSE。
     */
    fun isFalse(key: TagKey<Boolean>): Boolean = flag(key).isFalse

    /**
     * 判断实体布尔标签是否为 UNKNOWN。
     */
    fun isUnknown(key: TagKey<Boolean>): Boolean = flag(key).isUnknown

    /**
     * 剩余生命为最大生命减去伤害。
     */
    val health: Int
        get() = maxHealth - damage

    /**
     * 判断实体是否位于指定区域。
     */
    fun isIn(zone: ZoneEnum): Boolean = this.zone == zone

    /**
     * 判断实体是否由指定玩家控制。
     */
    fun isControlledBy(playerId: PlayerId): Boolean {
        val controller = controllerId
        return playerId > 0 && controller == playerId
    }

    /**
     * 读取整数标签，缺失时返回 0。
     */
    fun intTag(name: String): Int = TagKey.readInteger(tags[name])

    /**
     * 读取布尔标签，缺失时返回 false；仅接受协议值 0 和 1。
     */
    fun booleanTag(name: String): Boolean = TagKey.readFlag(name, tags[name])

    private fun number(key: TagKey<Int>): Int = tag(key) ?: 0
    private fun positiveReference(key: TagKey<EntityId>): EntityId? {
        val value = tag(key)
        return value?.takeIf { it > 0 }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as EntitySnapshot

        return id == other.id
    }

    override fun hashCode(): Int {
        return id
    }

    override fun toString(): String = "EntitySnapshot[id=$id, cardId=$cardId, name=$name, tags=$tags]"

}
