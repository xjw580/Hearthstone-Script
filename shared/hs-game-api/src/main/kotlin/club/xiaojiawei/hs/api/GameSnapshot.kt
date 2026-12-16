package club.xiaojiawei.hs.api

/**
 * 由宿主发布的一致、不可变观测。当前玩家为空或步骤为空表示尚未观测。
 * 实体引用可能尚未解析，调用方须检查同步状态和现有证据。
 * 应在一致的读取边界构造；复制并发变化的数据源本身不能建立一致性。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class GameSnapshot constructor(
    version: StateVersion?,
    entities: Map<out EntityId?, EntitySnapshot?>?,
    currentPlayerId: PlayerId?,
    step: String?,
    syncStatus: SyncStatusEnum?,
    choices: Map<out ChoiceKey?, ChoiceSnapshot?>?,
    options: OptionsSnapshot?,
    /**
     * 日志原始游戏类型；空字符串表示尚未观测，未知类型原样保留。
     */
    val gameType: String,
    /**
     * 战斗标记滞后时，客户端已恢复招募的玩家编号。缺少确认时为 null。
     */
    val recoveredRecruitPlayerId: PlayerId?
) {
    /**
     * 此观测所属的会话、纪元和修订号。
     */
    val version: StateVersion = java.util.Objects.requireNonNull(version, "version")!!
    /**
     * 按实体 ID 索引的不可变实体快照。
     */
    val entities: Map<EntityId, EntitySnapshot> = ApiChecks.immutableMap(entities, "entities")
    /**
     * 当前行动玩家的协议编号；未观测时为 null。
     */
    val currentPlayerId: PlayerId? = currentPlayerId
    /**
     * 当前观测到的游戏步骤。
     */
    val step: String = java.util.Objects.requireNonNull(step, "step")!!
    /**
     * 日志状态的同步情况。
     */
    val syncStatus: SyncStatusEnum = java.util.Objects.requireNonNull(syncStatus, "syncStatus")!!
    /**
     * 按玩家和选择编号索引的选择请求。
     */
    val choices: Map<ChoiceKey, ChoiceSnapshot> = ApiChecks.immutableMap(choices, "choices")
    /**
     * 客户端选项包的观测快照。
     */
    val options: OptionsSnapshot = java.util.Objects.requireNonNull(options, "options")!!

    init {
        ApiChecks.optionalEntityId(currentPlayerId, "currentPlayerId")
        this.entities.forEach { (id, entity) -> require(id == entity.id) { "entity map key does not match entity id" } }
        this.choices.forEach { (key, choice) -> require(key == choice.key) { "choice map key does not match choice owner and id" } }
    }

    constructor(
        version: StateVersion?,
        entities: Map<out EntityId?, EntitySnapshot?>?,
        currentPlayerId: PlayerId?,
        step: String?,
        syncStatus: SyncStatusEnum?,
        choices: Map<out ChoiceKey?, ChoiceSnapshot?>?,
        options: OptionsSnapshot?,
        gameType: String = ""
    ) : this(version, entities, currentPlayerId, step, syncStatus, choices, options, gameType, null)

    constructor(
        version: StateVersion?,
        entities: Map<out EntityId?, EntitySnapshot?>?,
        currentPlayerId: PlayerId?,
        step: String?,
        syncStatus: SyncStatusEnum?,
        choices: Map<out ChoiceKey?, ChoiceSnapshot?>?
    ) :
            this(version, entities, currentPlayerId, step, syncStatus, choices, OptionsSnapshot.unavailable())

    /**
     * 按玩家编号和选择编号查找请求；不存在时返回 null。
     */
    fun choice(playerId: PlayerId, choiceId: ChoiceId): ChoiceSnapshot? = choices[ChoiceKey(playerId, choiceId)]

    /**
     * 固定玩家视角；此操作不会推断客户端身份。
     */
    fun player(playerId: PlayerId): PlayerView = PlayerView(this, playerId)

    /**
     * 酒馆专用视角；真实对手与承载商店的酒保分别查询。
     */
    fun battlegrounds(playerId: PlayerId): BattlegroundsView = BattlegroundsView(this, playerId)
    /**
     * 快照中的所有实体。
     */
    val allEntities: EntityList
        get() = EntityList.copyOf(entities.values)
    /**
     * 唯一的游戏实体；未观测到时为 null。
     */
    val gameEntity: EntitySnapshot?
        get() {
            val matches = entities.values.filter { it.cardType == CardTypeEnum.GAME || it.name == "GameEntity" }.take(2)
            check(matches.size <= 1) { "游戏快照存在多个 GameEntity：${matches.map { it.id }}" }
            return matches.firstOrNull()
        }
    /**
     * 游戏实体记录的回合数，未观测时为 0。
     */
    val turn: Int
        get() = gameEntity?.tag(GameTags.TURN) ?: 0
    /**
     * 游戏实体记录的下一步骤，未观测时为空字符串。
     */
    val nextStep: String
        get() = gameEntity?.tag(GameTags.NEXT_STEP).orEmpty()

    override fun equals(other: Any?): Boolean = other is GameSnapshot &&
            java.util.Objects.equals(version, other.version) &&
            java.util.Objects.equals(entities, other.entities) &&
            java.util.Objects.equals(currentPlayerId, other.currentPlayerId) &&
            java.util.Objects.equals(step, other.step) &&
            java.util.Objects.equals(syncStatus, other.syncStatus) &&
            java.util.Objects.equals(choices, other.choices) &&
            java.util.Objects.equals(options, other.options) && gameType == other.gameType &&
            recoveredRecruitPlayerId == other.recoveredRecruitPlayerId

    override fun hashCode(): Int {
        var result = 0
        result = 31 * result + java.util.Objects.hashCode(version)
        result = 31 * result + java.util.Objects.hashCode(entities)
        result = 31 * result + java.util.Objects.hashCode(currentPlayerId)
        result = 31 * result + java.util.Objects.hashCode(step)
        result = 31 * result + java.util.Objects.hashCode(syncStatus)
        result = 31 * result + java.util.Objects.hashCode(choices)
        result = 31 * result + java.util.Objects.hashCode(options)
        result = 31 * result + gameType.hashCode()
        result = 31 * result + java.util.Objects.hashCode(recoveredRecruitPlayerId)
        return result
    }

    override fun toString(): String =
        "GameSnapshot[version=$version, entities=$entities, currentPlayerId=$currentPlayerId, step=$step, syncStatus=$syncStatus, choices=$choices, options=$options, gameType=$gameType]"
}
