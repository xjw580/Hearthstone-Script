package club.xiaojiawei.hs.sdk

import club.xiaojiawei.hs.api.*
import club.xiaojiawei.hs.sdk.cards.*
import java.time.Instant
import java.time.Duration
import club.xiaojiawei.hs.log.GameHistory

/**
 * 决策输入及实时配置视图。
 * 宿主在派发或执行前验证选择归属、就绪状态及合法性。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class DecisionContext private constructor(
    /**
     * 本次决策请求的类型。
     */
    val requestKind: RequestKindEnum,
    /**
     * 本次请求的初始游戏快照；调用 [observe] 不会更新此快照。
     */
    val snapshot: GameSnapshot,
    /**
     * 本次决策所属的玩家 ID。
     */
    val playerId: PlayerId,
    decisionId: DecisionId,
    /**
     * 普通选择或英雄选择请求的选择 ID；其他请求为 null。
     */
    val choiceId: ChoiceId?,
    /**
     * 本次策略决策的截止时间；未设置时限时为 [Instant.MAX]。
     */
    val deadline: Instant,
    /**
     * 本次决策的取消信号；耗时计算应定期检查。
     */
    val cancellation: Cancellation,
    private val rules: ContextRules,
    private val simulationService: SimulationService,
    /**
     * 本次请求的初始观测；调用 [observe] 不会更新此观测。
     */
    val observation: GameObservation,
    private val observations: DecisionObservations?,
    /**
     * 插件配置的只读视图；宿主提供实时配置时可读取保存后的最新值。
     */
    val config: ConfigView,
    private val planningBase: SimulationSession?,
) {
    /**
     * 使用给定规则、模拟服务和初始观测构造一次决策。
     */
    constructor(
        requestKind: RequestKindEnum, snapshot: GameSnapshot, playerId: PlayerId, decisionId: DecisionId,
        choiceId: ChoiceId?, deadline: Instant, cancellation: Cancellation, configSnapshot: Map<String, String>,
        rules: RuleSet = RuleSet.empty(), simulationService: SimulationService = MissingSimulationService,
        observation: GameObservation = GameObservation(
            0, snapshot, GameHistory.empty(snapshot.version.sessionId, snapshot.version.epoch),
            VisualObservation.unavailable("宿主未提供视觉观测"), playerId
        ),
        observations: DecisionObservations? = null, config: ConfigView = ConfigView.fixed(configSnapshot),
        planningBase: SimulationSession? = null,
    ) : this(
        requestKind, snapshot, playerId, decisionId, choiceId, deadline, cancellation,
        ContextRules.Fixed(rules), simulationService, observation, observations, config, planningBase,
    )

    /**
     * 使用策略会话的配置与宿主服务构造决策，调用模拟时才获取该会话的规则。
     */
    constructor(
        requestKind: RequestKindEnum, snapshot: GameSnapshot, playerId: PlayerId, decisionId: DecisionId,
        choiceId: ChoiceId?, deadline: Instant, cancellation: Cancellation, context: PluginContext,
        observation: GameObservation, observations: DecisionObservations? = null,
    ) : this(
        requestKind, snapshot, playerId, decisionId, choiceId, deadline, cancellation,
        context.ruleSource, context.services.simulation, observation, observations, context.config, null,
    )

    /**
     * 本次决策的非空标识，用于关联动作及其反馈。
     */
    val decisionId: DecisionId = SdkChecks.nonBlank(decisionId, "decisionId")

    /**
     * 读取当前配置的不可变快照；后续保存不会改变已取得的 Map。
     */
    val configSnapshot: Map<String, String> get() = config.snapshot()


    init {
        require(playerId > 0) { "playerId must be positive" }
        observation.simulatedTurnActions?.let {
            require(it.snapshot === snapshot && it.playerId == playerId) { "模拟候选必须属于本次决策的快照和玩家" }
        }
        if (requestKind == RequestKindEnum.CHOICE || requestKind == RequestKindEnum.HERO_SELECTION) {
            require(choiceId != null && choiceId >= 0) { "choice request requires a non-negative choiceId" }
        } else require(choiceId == null) { "choiceId is only valid for a choice request" }
    }

    /**
     * 当前时间等于截止时间即视为过期；使用宿主或测试时钟。
     */
    fun isExpired(now: Instant): Boolean = !now.isBefore(deadline)

    /**
     * 获取根据游戏日志估算的当前回合剩余时间，单位为秒；无法确定时返回正无穷大。
     * 此值仅供策略参考，不影响宿主的决策时限和动作执行。
     */
    fun remainingTurnTime(): Double = observations?.remainingTurnTime() ?: Double.POSITIVE_INFINITY

    /**
     * 获取宿主当前观测，不更新本上下文的 [snapshot]、[me] 或 [actions]。
     * 使用返回观测的查询接口及 [GameObservation.action] 构造基于新状态的动作。
     * @throws UnsupportedOperationException 宿主未接入实时观测。
     * @throws java.util.concurrent.CancellationException 本次决策已取消。
     */
    fun observe(): GameObservation {
        cancellation.throwIfCancelled()
        return observations?.observe() ?: throw UnsupportedOperationException("此上下文未接入实时观测")
    }

    /**
     * 等待指定实体的指定操作在视觉上就绪，不执行该操作。
     * @param entityId 等待的来源实体 ID，不是目标实体 ID。
     * @param interaction 要检查的操作类别。
     * @param timeout 最长等待时长，不能为负数。
     * @return 就绪、超时、上下文失效或观测不可用；就绪不代表动作一定合法。
     */
    fun awaitReady(entityId: EntityId, interaction: InteractionKindEnum, timeout: Duration): AwaitReadyResult {
        cancellation.throwIfCancelled()
        require(!timeout.isNegative) { "等待时长不能为负数" }
        return observations?.awaitReady(entityId, interaction, timeout)
            ?: AwaitReadyResult.Unavailable("此上下文未接入实时观测")
    }

    /**
     * 将动作包装为决策并绑定依据的观测，不立即执行。
     * @param basedOn 默认使用本次请求的初始观测；刷新后应传新观测或调用新观测的 action。
     * @param interaction 本次动作的交互设置，null 使用宿主默认值。
     * @param confirmation 本次动作的确认方式，null 使用宿主默认值。
     * @param confirmationTimeout 进入日志确认阶段后的等待时长，不是策略决策预算。
     */
    fun action(
        action: GameAction,
        basedOn: GameObservation = observation,
        interaction: InteractionOptions? = null,
        confirmation: ConfirmationOptions? = null,
        confirmationTimeout: Duration? = null,
    ): Decision.Action = Decision.Action(action, confirmationTimeout, confirmation, basedOn, interaction)

    /**
     * 将动作绑定到观测；strictMode 为 true 时，首次发送前要求日志版本完全一致。
     */
    fun action(
        action: GameAction,
        basedOn: GameObservation = observation,
        interaction: InteractionOptions? = null,
        confirmation: ConfirmationOptions? = null,
        confirmationTimeout: Duration? = null,
        strictMode: Boolean,
    ): Decision.Action = Decision.Action(action, confirmationTimeout, confirmation, basedOn, interaction, strictMode)

    /**
     * 本次请求快照中的我方玩家视图；调用 [observe] 不会刷新它。
     */
    val me: PlayerView get() = snapshot.player(playerId)

    /**
     * 普通对战的对方玩家；身份信息不完整或处于酒馆模式时为 null。
     */
    val opponent: PlayerView? get() = me.opponent

    /**
     * 按实体 ID 查询本次请求的快照；未观测到该实体时返回 null。
     */
    fun entity(entityId: EntityId): EntitySnapshot? = snapshot.entities[entityId]

    /**
     * 用本次快照和插件规则打开独立模拟会话；信息不足或规则不支持时返回对应结果。
     */
    fun simulation(options: SimulationOptions = SimulationOptions()): SimulationOpenResult =
        simulationService.open(snapshot, rules.value, options)

    /**
     * 用独立随机种子推演本次决策。实战从本次观测导入，离线招募保留分支中的实体、卡池和效果。
     */
    fun planningSimulation(seed: Long): SimulationOpenResult =
        planningBase?.forkForPlanning(seed) ?: simulation(SimulationOptions(seed = seed, traceEnabled = false))

    /**
     * 当前观测或离线分支可表达的合法回合动作。回合策略优先使用 [actions]。
     */
    val legalActions: List<GameAction> get() = observation.simulatedTurnActions?.all ?: LegalActions.available(snapshot, playerId)

    /**
     * 读取酒馆阶段、商店和阵容；应先通过视图的 isBattlegrounds 判断对局模式。
     */
    val battlegrounds: BattlegroundsView get() = snapshot.battlegrounds(playerId)

    /**
     * 当前英雄选择请求可用的动作；非英雄选择请求返回空列表。
     */
    val heroSelections: List<GameAction.SelectHero>
        get() = if (requestKind == RequestKindEnum.HERO_SELECTION)
            BattlegroundsActions.heroSelections(snapshot, playerId) else emptyList()

    /**
     * 当前回合请求的动作查询；非回合请求返回空视图，可通过 coverage 查看原因。
     */
    val actions: TurnActions
        get() = if (requestKind == RequestKindEnum.TURN) observation.simulatedTurnActions ?: TurnActions.available(snapshot, playerId)
        else TurnActions.empty(snapshot, playerId)

    /**
     * 提交当前合法的星舰发射；发射时机由回合策略决定。
     */
    fun launchStarship(entityId: EntityId): Decision.Action {
        val candidate = actions.starshipLaunchCandidates.singleOrNull { it.power.id == entityId }
        requireNotNull(candidate) { "当前没有该星舰的合法发射动作：$entityId" }
        return action(candidate.action)
    }

    /**
     * 当前普通选择请求的视图；非选择请求返回 NOT_REQUESTED 状态。
     */
    val choice: ChoiceView
        get() = if (requestKind == RequestKindEnum.CHOICE) ChoiceView.choice(snapshot, playerId, choiceId!!)
        else ChoiceView.notRequested(snapshot, playerId)

    /**
     * 当前换牌请求的视图；非换牌请求返回 NOT_REQUESTED 状态。
     */
    val mulligan: ChoiceView
        get() = if (requestKind == RequestKindEnum.MULLIGAN) ChoiceView.mulligan(snapshot, playerId)
        else ChoiceView.notRequested(snapshot, playerId)

    /**
     * 选择一个当前候选实体并生成决策；未就绪时返回 Wait。仍须满足请求的选择数量范围。
     */
    fun choose(card: EntitySnapshot): Decision = choose { listOf(card) }

    /**
     * 选择多个当前候选实体；未就绪时返回 Wait，重复、越界或数量不合法属于调用错误。
     */
    fun choose(cards: Iterable<EntitySnapshot>): Decision = choose { cards }

    /**
     * 仅在选择就绪时调用 [select]，将返回的候选实体包装为绑定当前观测的决策。
     * 回调可直接读取 candidates、minChoices 和 maxChoices；结果必须满足数量范围且不能重复。
     * 未就绪时不调用回调，直接返回带原因的 Wait。
     */
    fun choose(select: ChoiceView.Preparation.Ready.() -> Iterable<EntitySnapshot>): Decision =
        when (val prepared = choice.prepare()) {
            is ChoiceView.Preparation.Waiting -> Decision.Wait(prepared.reason)
            is ChoiceView.Preparation.Ready -> action(prepared.choose(prepared.select()))
        }

    /**
     * 提交需要替换的起手牌；传入的是要换掉的牌，空集合表示全部保留。未就绪时返回 Wait。
     */
    fun replace(cards: Iterable<EntitySnapshot>): Decision = replace { cards }

    /**
     * 换牌就绪后调用 [select] 决定要替换哪些牌，并生成绑定当前观测的决策。
     * 回调只会收到完整候选；返回数量必须在 minChoices 到 maxChoices 之间。
     * 未就绪时直接返回 Wait，不调用回调。
     */
    fun replace(select: ChoiceView.Preparation.Ready.() -> Iterable<EntitySnapshot>): Decision =
        when (val prepared = mulligan.prepare()) {
            is ChoiceView.Preparation.Waiting -> Decision.Wait(prepared.reason)
            is ChoiceView.Preparation.Ready -> action(prepared.replace(prepared.select()))
        }

    override fun equals(other: Any?): Boolean = other is DecisionContext &&
            java.util.Objects.equals(requestKind, other.requestKind) &&
            java.util.Objects.equals(snapshot, other.snapshot) &&
            java.util.Objects.equals(playerId, other.playerId) &&
            java.util.Objects.equals(decisionId, other.decisionId) &&
            java.util.Objects.equals(choiceId, other.choiceId) &&
            java.util.Objects.equals(deadline, other.deadline) &&
            java.util.Objects.equals(cancellation, other.cancellation) &&
            java.util.Objects.equals(
                configSnapshot,
                other.configSnapshot
            ) && rules == other.rules && simulationService == other.simulationService && planningBase == other.planningBase &&
            observation.simulatedTurnActions?.all == other.observation.simulatedTurnActions?.all

    override fun hashCode(): Int {
        var result = 0
        result = 31 * result + java.util.Objects.hashCode(requestKind)
        result = 31 * result + java.util.Objects.hashCode(snapshot)
        result = 31 * result + java.util.Objects.hashCode(playerId)
        result = 31 * result + java.util.Objects.hashCode(decisionId)
        result = 31 * result + java.util.Objects.hashCode(choiceId)
        result = 31 * result + java.util.Objects.hashCode(deadline)
        result = 31 * result + java.util.Objects.hashCode(cancellation)
        result = 31 * result + java.util.Objects.hashCode(configSnapshot)
        result = 31 * result + rules.hashCode()
        result = 31 * result + simulationService.hashCode()
        result = 31 * result + planningBase.hashCode()
        result = 31 * result + observation.simulatedTurnActions?.all.hashCode()
        return result
    }

    override fun toString(): String =
        "DecisionContext[requestKind=$requestKind, snapshot=$snapshot, playerId=$playerId, decisionId=$decisionId, choiceId=$choiceId, deadline=$deadline, cancellation=$cancellation, configSnapshot=$configSnapshot]"
}
