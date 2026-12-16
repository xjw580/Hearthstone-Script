package club.xiaojiawei.hs.api

/**
 * 固定快照和玩家下，对 LegalActions 已授权意图的查询。
 * 此视图不为后续观测或不受支持的输入适配器授予权限。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class TurnActions private constructor(
    val snapshot: GameSnapshot, val playerId: PlayerId, actions: List<GameAction>, val coverage: ActionCoverage,
) {
    /**
     * 本快照可表达的全部合法动作，保留每个目标及位置变体。
     */
    val all: List<GameAction> = ApiChecks.immutableList(actions)

    /**
     * 动作及其来源、目标的通用视图；无来源或无目标的动作对应字段为 null。
     */
    val entries: List<Entry> =
        ApiChecks.immutableList(all.map { Entry(it, entity(snapshot, sourceId(it)), entity(snapshot, targetId(it))) })

    /**
     * 出牌候选及关联卡牌、目标；同一张牌可能对应多个合法动作。
     */
    val playCandidates: List<PlayCandidate> = ApiChecks.immutableList(all.filterIsInstance<GameAction.PlayCard>().map {
        PlayCandidate(it, snapshot.entities.getValue(it.entityId), it.targetEntityId?.let(snapshot.entities::getValue))
    })

    /**
     * 攻击候选及非空攻击者、目标；提交时使用候选携带的原始 action。
     */
    val attackCandidates: List<AttackCandidate> =
        ApiChecks.immutableList(all.filterIsInstance<GameAction.Attack>().map {
            AttackCandidate(it, snapshot.entities.getValue(it.attackerId), snapshot.entities.getValue(it.targetId))
        })

    /**
     * 技能候选及来源、可选目标；能力选择等额外信息保存在原始 action 中。
     */
    val powerCandidates: List<PowerCandidate> =
        ApiChecks.immutableList(all.filterIsInstance<GameAction.UsePower>().map {
            PowerCandidate(
                it,
                snapshot.entities.getValue(it.entityId),
                it.targetEntityId?.let(snapshot.entities::getValue)
            )
        })

    /**
     * 客户端当前允许的星舰发射，包含发射台及原始动作。
     */
    val starshipLaunchCandidates: List<PowerCandidate> = ApiChecks.immutableList(powerCandidates.filter {
        it.power.isLaunchpad && it.action.targetEntityId == null && it.action.abilityEntityId == null
    })

    /**
     * 一项出牌候选；target 为 null 表示原动作不指定目标，并非目标信息缺失。
     */
    class PlayCandidate internal constructor(
        val action: GameAction.PlayCard,
        val card: EntitySnapshot,
        val target: EntitySnapshot?
    )

    /**
     * 一项攻击候选，关联的攻击者与目标均来自同一快照。
     */
    class AttackCandidate internal constructor(
        val action: GameAction.Attack,
        val attacker: EntitySnapshot,
        val target: EntitySnapshot
    )

    /**
     * 一项技能候选；power 为动作来源实体，具体子能力 ID 见 action。
     */
    class PowerCandidate internal constructor(
        val action: GameAction.UsePower,
        val power: EntitySnapshot,
        val target: EntitySnapshot?
    )

    /**
     * 当前可表达的出牌动作。
     */
    val plays: List<GameAction.PlayCard>
        get() = ofType()
    /**
     * 当前可表达的攻击动作。
     */
    val attacks: List<GameAction.Attack>
        get() = ofType()
    /**
     * 当前可表达的能力动作。
     */
    val powers: List<GameAction.UsePower>
        get() = ofType()
    /**
     * 当前可表达的交易动作。
     */
    val trades: List<GameAction.Trade>
        get() = ofType()
    /**
     * 当前可表达的锻造动作。
     */
    val forges: List<GameAction.Forge>
        get() = ofType()
    /**
     * 当前可表达的购买动作。
     */
    val buys: List<GameAction.Buy>
        get() = ofType()
    /**
     * 当前可表达的出售动作。
     */
    val sells: List<GameAction.Sell>
        get() = ofType()
    /**
     * 当前可表达的商店刷新动作。
     */
    val refreshes: List<GameAction.Refresh>
        get() = ofType()
    /**
     * 当前可表达的商店冻结或解冻动作。
     */
    val freezes: List<GameAction.Freeze>
        get() = ofType()
    /**
     * 当前可表达的酒馆升级动作。
     */
    val upgrades: List<GameAction.UpgradeTavern>
        get() = ofType()
    /**
     * 当前可表达的随从移动动作。
     */
    val moves: List<GameAction.MoveMinion>
        get() = ofType()
    /**
     * 当前可表达的酒馆机制按钮动作。
     */
    val tavernButtons: List<GameAction.ActivateTavernButton>
        get() = ofType()

    /**
     * 合法动作中明确提供的结束回合动作；没有时返回 null。
     */
    val endTurn: GameAction.EndTurn?
        get() = all.filterIsInstance<GameAction.EndTurn>().firstOrNull()

    /**
     * 至少有一个合法出牌动作的卡牌，按实体 ID 去重。
     */
    val playableCards: EntityList
        get() = entities(entries.filter { it.action is GameAction.PlayCard }) { it.source }

    /**
     * 至少有一个合法攻击动作的来源实体，按实体 ID 去重。
     */
    val attackers: EntityList
        get() = entities(entries.filter { it.action is GameAction.Attack }) { it.source }

    /**
     * 查询指定来源实体的全部动作变体；没有匹配时返回空列表。
     */
    fun forSource(entityId: EntityId): List<Entry> =
        ApiChecks.immutableList(entries.filter { it.source?.id == entityId })

    /**
     * 查询明确不指定目标的动作；不会把缺少合法目标的动作转成无目标动作。
     */
    fun untargetedFor(entityId: EntityId): List<Entry> =
        ApiChecks.immutableList(forSource(entityId).filter { it.target == null })

    /**
     * 目标列表为空不代表允许无目标动作；须保留原动作意图。
     */
    fun targetsFor(entityId: EntityId): EntityList = entities(forSource(entityId)) { it.target }
    private inline fun <reified T : GameAction> ofType(): List<T> = ApiChecks.immutableList(all.filterIsInstance<T>())

    /**
     * 原始动作与本快照中的实体关联；结束回合等动作没有来源实体。
     */
    class Entry internal constructor(val action: GameAction, val source: EntitySnapshot?, val target: EntitySnapshot?)
    companion object {
        /**
         * 将模拟器为该玩家枚举的完整候选绑定到当前分支快照。动作只在此模拟分支有效。
         */
        fun simulated(snapshot: GameSnapshot, playerId: PlayerId, candidates: List<GameAction>): TurnActions {
            ApiChecks.positive(playerId, "playerId")
            return TurnActions(snapshot, playerId, candidates, ActionCoverage.complete())
        }

        /**
         * 根据固定快照和玩家生成动作查询，并附带客户端选项覆盖情况。
         */
        fun available(snapshot: GameSnapshot?, playerId: PlayerId): TurnActions {
            val checked = java.util.Objects.requireNonNull(snapshot, "snapshot")!!
            ApiChecks.positive(playerId, "playerId")
            return TurnActions(
                checked,
                playerId,
                LegalActions.available(checked, playerId),
                ActionCoverage.inspect(checked, playerId)
            )
        }

        /**
         * 生成未请求回合操作的空视图；coverage 标记为 NOT_TURN_REQUEST。
         */
        fun empty(snapshot: GameSnapshot?, playerId: PlayerId): TurnActions {
            val checked = java.util.Objects.requireNonNull(snapshot, "snapshot")!!
            ApiChecks.positive(playerId, "playerId")
            return TurnActions(checked, playerId, emptyList(), ActionCoverage.notRequested())
        }

        private fun entities(entries: List<Entry>, selector: (Entry) -> EntitySnapshot?): EntityList {
            val distinct = LinkedHashMap<EntityId, EntitySnapshot>()
            entries.forEach { selector(it)?.let { e -> distinct.putIfAbsent(e.id, e) } }
            return EntityList.copyOf(distinct.values)
        }

        private fun entity(snapshot: GameSnapshot, id: EntityId?): EntitySnapshot? = snapshot.entities[id]
        private fun sourceId(action: GameAction): EntityId? = when (action) {
            is GameAction.Trade -> action.entityId
            is GameAction.Forge -> action.entityId
            is GameAction.Buy -> action.entityId
            is GameAction.Sell -> action.entityId
            is GameAction.Refresh -> action.entityId
            is GameAction.Freeze -> action.entityId
            is GameAction.UpgradeTavern -> action.entityId
            is GameAction.ActivateTavernButton -> action.entityId
            is GameAction.MoveMinion -> action.entityId
            is GameAction.SelectHero -> action.entityId
            is GameAction.PlayCard -> action.entityId
            is GameAction.Attack -> action.attackerId
            is GameAction.UsePower -> action.entityId
            else -> null
        }

        private fun targetId(action: GameAction): EntityId? = when (action) {
            is GameAction.PlayCard -> action.targetEntityId
            is GameAction.Attack -> action.targetId
            is GameAction.UsePower -> action.targetEntityId
            else -> null
        }
    }
}
