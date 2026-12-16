package club.xiaojiawei.hs.sdk

import club.xiaojiawei.hs.api.CardId
import club.xiaojiawei.hs.api.CardRaceEnum
import club.xiaojiawei.hs.api.DbfId

/**
 * 插件静态卡牌资料查询。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class CardDefinitions private constructor(
    /**
     * 宿主是否提供静态卡牌目录。
     */
    val availability: AvailabilityEnum,
    /**
     * 目录不可用时的原因。
     */
    val reason: String,
    private val loadAll: () -> List<CardDefinition>,
    private val findByCardId: (CardId) -> List<CardDefinition>,
    private val findByDbfId: (DbfId) -> List<CardDefinition>,
    /**
     * 数据源提供的版本，未提供时为 null。
     */
    val dataVersion: String?,
    /**
     * 数据源提供的语言区域，未提供时为 null。
     */
    val locale: String?,
    private val loadBattlegroundsPool: (() -> Map<CardId, Set<CardRaceEnum>>)? = null,
) {
    /**
     * 静态卡牌目录的可用状态。
     */
    enum class AvailabilityEnum { AVAILABLE, UNAVAILABLE }

    /**
     * 每次访问读取全部记录；查询结果不缓存在目录中。
     */
    val all: List<CardDefinition> get() = SdkChecks.immutableList(loadAll())

    /**
     * 按卡号查询全部匹配记录；未找到时返回空列表，重复记录不会被合并。
     */
    fun byCardId(cardId: CardId): List<CardDefinition> = SdkChecks.immutableList(findByCardId(cardId))

    /**
     * 按数据库编号查询全部匹配记录；未找到时返回空列表。
     */
    fun byDbfId(dbfId: DbfId): List<CardDefinition> = SdkChecks.immutableList(findByDbfId(dbfId))

    /**
     * 按卡号查询唯一记录；没有记录时返回 null，多条匹配时抛出异常。
     */
    fun uniqueByCardId(cardId: CardId): CardDefinition? = unique(byCardId(cardId), "cardId=$cardId")

    /**
     * 按数据库编号查询唯一记录；没有记录时返回 null，多条匹配时抛出异常。
     */
    fun uniqueByDbfId(dbfId: DbfId): CardDefinition? = unique(byDbfId(dbfId), "dbfId=$dbfId")

    /**
     * 查询普通酒馆随从池快照。键为基础随从卡号，值为决定入池资格的种族，空集合表示无种族限制。
     * 宿主未提供卡池查询时返回 null，读取失败时由数据源抛出异常。
     */
    fun battlegroundsMinionPool(): Map<CardId, Set<CardRaceEnum>>? =
        loadBattlegroundsPool?.invoke()?.let { pool ->
            buildMap { pool.forEach { (id, races) -> put(id, SdkChecks.immutableSet(races)) } }
        }

    companion object {
        /**
         * 使用给定记录创建静态卡牌目录。
         */
        fun available(cards: Collection<CardDefinition>): CardDefinitions = available(cards, null, null)

        /**
         * 仅在数据源已明确提供时记录版本与语言区域。
         */
        fun available(cards: Collection<CardDefinition>, dataVersion: String?, locale: String?): CardDefinitions {
            val records = SdkChecks.immutableList(cards)
            return CardDefinitions(
                AvailabilityEnum.AVAILABLE, "", { records },
                { id -> records.filter { it.cardId == id } },
                { id -> records.filter { it.dbfId == id } }, dataVersion, locale
            )
        }

        /**
         * 每次查询调用数据源；读取失败由数据源抛出。提供普通酒馆随从池时传入 battlegroundsPool。
         */
        @JvmOverloads
        fun querying(
            all: () -> List<CardDefinition>,
            byCardId: (CardId) -> List<CardDefinition>,
            byDbfId: (DbfId) -> List<CardDefinition>,
            battlegroundsPool: (() -> Map<CardId, Set<CardRaceEnum>>)? = null,
        ): CardDefinitions =
            CardDefinitions(AvailabilityEnum.AVAILABLE, "", all, byCardId, byDbfId, null, null, battlegroundsPool)

        /**
         * 创建不可用目录并保存原因。
         */
        fun unavailable(reason: String): CardDefinitions =
            CardDefinitions(
                AvailabilityEnum.UNAVAILABLE,
                SdkChecks.nonBlank(reason, "unavailability reason"),
                { emptyList() },
                { emptyList() },
                { emptyList() },
                null,
                null
            )

        private fun unique(values: List<CardDefinition>, key: String): CardDefinition? = when (values.size) {
            0 -> null
            1 -> values.single()
            else -> error("卡牌唯一查询匹配到 ${values.size} 条记录：$key")
        }
    }
}
