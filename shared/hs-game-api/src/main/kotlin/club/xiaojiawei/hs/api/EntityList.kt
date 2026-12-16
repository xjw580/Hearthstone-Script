package club.xiaojiawei.hs.api

/**
 * 对实体观测执行即时求值的不可变查询。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class EntityList private constructor(source: Collection<EntitySnapshot?>?) : java.util.AbstractList<EntitySnapshot>(),
    java.util.RandomAccess {
    private val values: List<EntitySnapshot> = ApiChecks.immutableList(source)
    override fun get(index: Int): EntitySnapshot = values[index]
    override val size: Int get() = values.size
    /**
     * 按条件筛选实体并保持原顺序。
     */
    fun filter(predicate: (EntitySnapshot) -> Boolean): EntityList = copyOf(values.filter(predicate))
    /**
     * 筛选指定卡牌编号的实体；编号不能为空白。
     */
    fun withCardId(cardId: CardId): EntityList {
        require(!ApiChecks.isBlank(cardId)) { "cardId must not be blank" }
        return filter { cardId == it.cardId }
    }

    /**
     * 筛选指定卡牌类型的实体。
     */
    fun ofType(type: CardTypeEnum): EntityList = filter { it.cardType == type }
    /**
     * 筛选指定主种族的实体。
     */
    fun ofRace(race: CardRaceEnum): EntityList = filter { it.cardRace == race }
    /**
     * 筛选指定区域的实体。
     */
    fun inZone(zone: ZoneEnum): EntityList = filter { it.isIn(zone) }
    /**
     * 筛选由指定玩家控制的实体。
     */
    fun controlledBy(playerId: PlayerId): EntityList = filter { it.isControlledBy(playerId) }
    /**
     * 筛选类型化标签值等于指定值的实体。
     */
    fun <T : Any> withTag(key: TagKey<T>, expected: T): EntityList = filter { it.tag(key) == expected }
    /**
     * 筛选布尔标签状态等于指定状态的实体。
     */
    fun withFlag(key: TagKey<Boolean>, state: FlagStateEnum): EntityList = filter { it.flag(key) == state }

    /**
     * 筛选费用不高于上限的实体。
     */
    fun costAtMost(maximum: Int): EntityList {
        ApiChecks.nonNegative(maximum, "maximum")
        return filter { it.cost <= maximum }
    }

    /**
     * 筛选费用不低于下限的实体。
     */
    fun costAtLeast(minimum: Int): EntityList {
        ApiChecks.nonNegative(minimum, "minimum")
        return filter { it.cost >= minimum }
    }

    /**
     * 筛选费用位于闭区间内的实体。
     */
    fun costBetween(minimum: Int, maximum: Int): EntityList {
        ApiChecks.nonNegative(minimum, "minimum")
        require(maximum >= minimum) { "maximum must not be less than minimum" }
        return filter { it.cost in minimum..maximum }
    }

    /**
     * 查找指定实体 ID；不存在时返回 null。
     */
    fun findById(entityId: EntityId): EntitySnapshot? = values.firstOrNull { it.id == entityId }
    /**
     * 按当前顺序排列的实体 ID。
     */
    val ids: List<EntityId> get() = ApiChecks.immutableList(values.map { it.id })
    /**
     * 保留前 maximum 个实体；上限必须非负。
     */
    fun limit(maximum: Int): EntityList {
        ApiChecks.nonNegative(maximum, "maximum")
        return if (maximum >= size) this else copyOf(values.take(maximum))
    }

    /**
     * 按费用升序排列，相同费用保持原顺序。
     */
    fun sortedByCost(): EntityList = sortedByNumber { it.cost }

    /**
     * 按攻击力升序排列，相同攻击力保持原顺序。
     */
    fun sortedByAttack(): EntityList = sortedByNumber { it.attack }
    /**
     * 按比较器排序并返回新的实体列表。
     */
    fun sorted(comparator: Comparator<in EntitySnapshot>): EntityList =
        copyOf(values.sortedWith(comparator))

    /**
     * 费用最低的实体；集合为空时返回 null。
     */
    val cheapest: EntitySnapshot? get() = minBy { it.cost }

    /**
     * 费用最高的实体；集合为空时返回 null。
     */
    val mostExpensive: EntitySnapshot? get() = maxBy { it.cost }

    /**
     * 攻击力最高的实体；集合为空时返回 null。
     */
    val highestAttack: EntitySnapshot? get() = maxBy { it.attack }

    /**
     * 剩余生命最低的实体；按实体 health 属性比较，集合为空时返回 null。
     */
    val lowestHealth: EntitySnapshot? get() = minBy { it.health }

    /**
     * 按指定数值选取最小的实体；跳过选择器返回的 null，并列时保留首个实体。
     */
    fun minBy(value: (EntitySnapshot) -> Int?): EntitySnapshot? = extreme(value, false)

    /**
     * 按指定数值选取最大的实体；跳过选择器返回的 null，并列时保留首个实体。
     */
    fun maxBy(value: (EntitySnapshot) -> Int?): EntitySnapshot? = extreme(value, true)
    private fun extreme(value: (EntitySnapshot) -> Int?, maximum: Boolean): EntitySnapshot? {
        var selected: EntitySnapshot? = null
        var selectedValue = 0
        for (entity in values) {
            val candidate = value(entity) ?: continue
            if (selected == null || if (maximum) candidate > selectedValue else candidate < selectedValue) {
                selected = entity
                selectedValue = candidate
            }
        }
        return selected
    }

    private fun sortedByNumber(value: (EntitySnapshot) -> Int?): EntityList =
        sorted(compareBy<EntitySnapshot, Int?>(nullsLast(), value))

    companion object {
        private val EMPTY = EntityList(emptyList())
        /**
         * 返回空实体列表。
         */
        fun empty(): EntityList = EMPTY
        /**
         * 按传入顺序创建实体列表。
         */
        fun of(vararg values: EntitySnapshot): EntityList = copyOf(values.toList())
        /**
         * 复制实体集合；集合及其元素不得为 null。
         */
        fun copyOf(values: Collection<EntitySnapshot?>?): EntityList {
            val checked = java.util.Objects.requireNonNull(values, "values")!!
            return if (checked is EntityList) checked else if (checked.isEmpty()) EMPTY else EntityList(checked)
        }
    }
}
