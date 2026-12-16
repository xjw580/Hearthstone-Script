package club.xiaojiawei.hs.api

/**
 * 固定快照中一个协议玩家的只读查询。归属由 CONTROLLER 判断。
 * 区域为空不保证信息完整；已观测位置优先排序，然后按实体标识排序。
 * 列表下标不能替代观测位置或输入坐标。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class PlayerView(
    snapshot: GameSnapshot?,
    playerId: PlayerId
) {
    /**
     * 此视图所属的固定游戏快照。
     */
    val snapshot: GameSnapshot = java.util.Objects.requireNonNull(snapshot, "snapshot")!!

    /**
     * 此视图对应的玩家协议编号。
     */
    val playerId: PlayerId = playerId

    init {
        ApiChecks.positive(playerId, "playerId")
    }

    /**
     * 对应的玩家实体；未观测到时为 null，存在多个匹配时抛出异常。
     */
    val entity: EntitySnapshot?
        get() = unique { it.cardType == CardTypeEnum.PLAYER && it.tag(GameTags.PLAYER_ID) == playerId }

    /**
     * 读取玩家标签，缺失的布尔值和整数分别返回 false 和 0，其他类型返回 null。
     */
    fun <T : Any> tag(key: TagKey<T>): T? = key.read(entity?.tags?.get(key.name))

    /**
     * 读取玩家布尔标签状态，缺失时返回 FALSE。
     */
    fun flag(key: TagKey<Boolean>): FlagStateEnum = FlagStateEnum.from(tag(key))

    /**
     * 判断玩家布尔标签是否为 TRUE。
     */
    fun isTrue(key: TagKey<Boolean>): Boolean = flag(key).isTrue

    /**
     * 判断玩家布尔标签是否为 FALSE。
     */
    fun isFalse(key: TagKey<Boolean>): Boolean = flag(key).isFalse

    /**
     * 判断玩家布尔标签是否为 UNKNOWN。
     */
    fun isUnknown(key: TagKey<Boolean>): Boolean = flag(key).isUnknown

    /**
     * 本回合的基础资源量。
     */
    val resources: Int
        get() = number(GameTags.RESOURCES)

    /**
     * 本回合已消耗的资源量。
     */
    val resourcesUsed: Int
        get() = number(GameTags.RESOURCES_USED)

    /**
     * 本回合获得的临时资源量。
     */
    val temporaryResources: Int
        get() = number(GameTags.TEMP_RESOURCES)

    /**
     * 本回合因过载锁定的资源量。
     */
    val overloadLocked: Int
        get() = number(GameTags.OVERLOAD_LOCKED)

    /**
     * 下回合需要承担的过载量。
     */
    val overloadOwed: Int
        get() = number(GameTags.OVERLOAD_OWED)

    /**
     * 当前疲劳计数。
     */
    val fatigue: Int
        get() = number(GameTags.FATIGUE)

    /**
     * 回合时间限制，单位为秒。
     */
    val timeout: Int
        get() = number(GameTags.TIMEOUT)

    /**
     * 玩家实体记录的回合数。
     */
    val turn: Int
        get() = number(GameTags.TURN)

    /**
     * 本回合已抽取的牌数。
     */
    val cardsDrawnThisTurn: Int
        get() = number(GameTags.NUM_CARDS_DRAWN_THIS_TURN)

    /**
     * 本回合已使用的牌数。
     */
    val cardsPlayedThisTurn: Int
        get() = number(GameTags.NUM_CARDS_PLAYED_THIS_TURN)

    /**
     * 战场格数上限优先采用玩家的正数覆盖值，其次采用对局覆盖值，均未指定时为 0。
     */
    val maxSlotsPerPlayerOverride: Int
        get() = entity?.maxSlotsPerPlayerOverride?.takeIf { it > 0 }
            ?: snapshot.gameEntity?.maxSlotsPerPlayerOverride ?: 0

    /**
     * 是否轮到该玩家行动。
     */
    val currentPlayer: Boolean
        get() = isTrue(GameTags.CURRENT_PLAYER)

    /**
     * 是否为先手玩家。
     */
    val firstPlayer: Boolean
        get() = isTrue(GameTags.FIRST_PLAYER)

    /**
     * 玩家的原始换牌状态，未观测时为空字符串。
     */
    val mulliganState: String
        get() = tag(GameTags.MULLIGAN_STATE).orEmpty()

    /**
     * 玩家的原始对局状态，未观测时为空字符串。
     */
    val playState: String
        get() = tag(GameTags.PLAYSTATE).orEmpty()

    /**
     * 可用资源等于基础资源加临时资源减已用资源，最低为零，不重复扣除锁定过载。
     */
    val availableResources: Int
        get() {
            val available = (resources.toLong() + temporaryResources - resourcesUsed).coerceAtLeast(0L)
            return Math.toIntExact(available)
        }

    /**
     * 普通对战中的另一名协议玩家；信息不足或酒馆模式下为 null。
     */
    val opponent: PlayerView?
        get() {
            // 酒馆的另一个协议玩家承载酒保及对手实体，不代表当前对战玩家。
            if (snapshot.gameType == "GT_BATTLEGROUNDS") return null
            val players = snapshot.entities.values.filter { it.cardType == CardTypeEnum.PLAYER }
            check(players.size <= 2) { "普通对战存在超过两个协议玩家实体" }
            if (players.size < 2) return null
            val ids = players.map { it.tag(GameTags.PLAYER_ID)?.takeIf { id -> id > 0 } ?: return null }
            check(ids.distinct().size == ids.size) { "协议玩家的 PLAYER_ID 重复：$ids" }
            return ids.singleOrNull { it != playerId }?.let(snapshot::player)
        }

    /**
     * 区域标记为无效的实体。
     */
    val invalid: EntityList
        get() = inZone(ZoneEnum.INVALID)

    /**
     * 场上全部实体，包含随从、英雄、英雄技能、武器和地标等。
     */
    val play: EntityList
        get() = inZone(ZoneEnum.PLAY)

    /**
     * 牌库中的牌。
     */
    val deck: EntityList
        get() = inZone(ZoneEnum.DECK)

    /**
     * 手牌。
     */
    val hand: EntityList
        get() = inZone(ZoneEnum.HAND)

    /**
     * 墓地中的牌。
     */
    val graveyard: EntityList
        get() = inZone(ZoneEnum.GRAVEYARD)

    /**
     * 已移出游戏的实体。
     */
    val removedFromGame: EntityList
        get() = inZone(ZoneEnum.REMOVEDFROMGAME)

    /**
     * 暂存区中的实体，例如发现候选。
     */
    val setAside: EntityList
        get() = inZone(ZoneEnum.SETASIDE)

    /**
     * 奥秘区域中的牌，包含奥秘和任务等。
     */
    val secrets: EntityList
        get() = inZone(ZoneEnum.SECRET)

    /**
     * 佣兵战纪技能区域中的实体。
     */
    val mercenaryAbilities: EntityList
        get() = inZone(ZoneEnum.LETTUCE_ABILITY)

    /**
     * 装饰区域中的实体，例如宠物。
     */
    val cosmetics: EntityList
        get() = inZone(ZoneEnum.COSMETIC)

    /**
     * 区域未识别的实体。
     */
    val unknown: EntityList
        get() = inZone(ZoneEnum.UNKNOWN)

    /**
     * 场上的随从。
     */
    val minions: EntityList
        get() = inPlay { it.cardType == CardTypeEnum.MINION }

    /**
     * 场上的地标。
     */
    val locations: EntityList
        get() = inPlay { it.cardType == CardTypeEnum.LOCATION }

    /**
     * 占据战场位置的随从和地标。
     */
    val board: EntityList
        get() = inPlay { it.cardType == CardTypeEnum.MINION || it.cardType == CardTypeEnum.LOCATION }

    /**
     * 查询该玩家控制的指定区域实体，按区域位置、实体 ID 排序。
     */
    fun inZone(zone: ZoneEnum): EntityList = select { it.isIn(zone) }

    /**
     * 场上唯一的英雄；不存在时为 null。
     */
    val hero: EntitySnapshot?
        get() = uniqueInPlay(CardTypeEnum.HERO)

    /**
     * 场上英雄的主要技能。英雄装备多个技能时，通过主技能实体编号或额外技能槽识别。
     */
    val heroPower: EntitySnapshot?
        get() {
            val powers = inPlay { it.cardType == CardTypeEnum.HERO_POWER }
            val primary = hero?.tags?.let { it["HERO_POWER_ENTITY"] ?: it["1646"] }?.toIntOrNull()
            if (primary != null && primary > 0) return powers.singleOrNull { it.id == primary }
            val extra = hero?.tags?.let { it["ADDITIONAL_HERO_POWER_ENTITY_1"] ?: it["4029"] }?.toIntOrNull()
            return powers.singleOrNull { power ->
                power.id != extra && (power.tags["ADDITIONAL_HERO_POWER_INDEX"] ?: power.tags["3919"])?.toIntOrNull()
                    .let { it == null || it == 0 }
            }
        }

    /**
     * 场上英雄的第二技能；无法唯一确定时为 null。
     */
    val additionalHeroPower: EntitySnapshot?
        get() {
            val powers = inPlay { it.cardType == CardTypeEnum.HERO_POWER }
            val extra = hero?.tags?.let { it["ADDITIONAL_HERO_POWER_ENTITY_1"] ?: it["4029"] }?.toIntOrNull()
            if (extra != null && extra > 0) return powers.singleOrNull { it.id == extra }
            return powers.singleOrNull {
                (it.tags["ADDITIONAL_HERO_POWER_INDEX"] ?: it.tags["3919"])?.toIntOrNull() == 1
            }
        }

    /**
     * 场上唯一的武器；不存在时为 null。
     */
    val weapon: EntitySnapshot?
        get() = uniqueInPlay(CardTypeEnum.WEAPON)

    private fun inPlay(filter: (EntitySnapshot) -> Boolean): EntityList =
        select { it.isIn(ZoneEnum.PLAY) && filter(it) }

    private fun number(key: TagKey<Int>): Int = tag(key) ?: 0
    private fun select(filter: (EntitySnapshot) -> Boolean): EntityList = EntityList.copyOf(
        snapshot.entities.values
            .filter { it.isControlledBy(playerId) && filter(it) }.sortedWith(POSITION_ORDER)
    )

    private fun uniqueInPlay(type: CardTypeEnum): EntitySnapshot? = unique {
        it.isControlledBy(playerId) && it.isIn(ZoneEnum.PLAY) && it.cardType == type
    }

    private fun unique(filter: (EntitySnapshot) -> Boolean): EntitySnapshot? {
        val matches = snapshot.entities.values.filter(filter).take(2)
        check(matches.size <= 1) { "玩家 $playerId 的唯一实体查询匹配到多个实体：${matches.map { it.id }}" }
        return matches.firstOrNull()
    }

    companion object {
        private val POSITION_ORDER = compareBy<EntitySnapshot> { it.zonePosition }.thenBy { it.id }
    }

    override fun equals(other: Any?): Boolean = other is PlayerView &&
            java.util.Objects.equals(snapshot, other.snapshot) &&
            java.util.Objects.equals(playerId, other.playerId)

    override fun hashCode(): Int {
        var result = 0
        result = 31 * result + java.util.Objects.hashCode(snapshot)
        result = 31 * result + java.util.Objects.hashCode(playerId)
        return result
    }

    override fun toString(): String = "PlayerView[snapshot=$snapshot, playerId=$playerId]"
}
