package club.xiaojiawei.hs.sdk.cards

import club.xiaojiawei.hs.api.CardId
import club.xiaojiawei.hs.api.EntityId
import club.xiaojiawei.hs.api.PlayerId
import club.xiaojiawei.hs.api.GameAction
import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.sdk.Cancellation

/**
 * 实际选择的数据独立于目标规则；集合在边界复制并冻结。
 * @author 肖嘉威
 * @date 2026/10/25
 */
class ActionSelections(
    targets: Map<String, List<SimEntityRef>> = emptyMap(),
    modes: Map<String, ChoiceOptionId> = emptyMap(),
) {
    /**
     * 按目标槽名称索引的已选实体。
     */
    val targets = frozenMap(targets.mapValues { frozenList(it.value) })
    /**
     * 按选择名称索引的已选选项 ID。
     */
    val modes = frozenMap(modes)
    override fun equals(other: Any?): Boolean =
        other is ActionSelections && targets == other.targets && modes == other.modes

    override fun hashCode(): Int = 31 * targets.hashCode() + modes.hashCode()
    override fun toString(): String = "ActionSelections(targets=$targets, modes=$modes)"
}

/**
 * 仅在模拟分支中执行的动作；不能作为真实游戏的输入指令。
 */
sealed interface SimulationAction {
    /**
     * 从准备好的独立战斗阵容开始双方的自动攻击。通过 create 提供 MAIN_START_TRIGGERS 状态，
     * GAME 的 BACON_IN_COMBAT_PHASE 为 1，两个 PLAYER 和其全部战斗随从、能力及站位已就绪。
     * 完成后使用 tavernCombatResult() 读取胜者和幸存随从。
     */
    data class TavernCombat(
        /**
         * 己方战斗玩家编号。
         */
        val playerId: PlayerId,
        /**
         * 对方战斗玩家编号。
         */
        val opponentId: PlayerId,
    ) : SimulationAction

    /**
     * 结算单场酒馆战斗对败方英雄的伤害。胜方酒馆等级与幸存随从星级之和受本轮上限约束。
     * 从自动战斗的 MAIN_CLEANUP 执行，完成后进入 MAIN_NEXT，英雄阵亡时进入 FINAL_GAMEOVER。
     */
    data class SettleTavernCombat(
        /**
         * 本轮对英雄的伤害上限。没有上限时传 null。
         */
        val damageCap: Int?,
    ) : SimulationAction

    /**
     * 结算已准备好的招募阶段开始效果。通过 create 提供战后实体、铸币、商店和待发手牌均已就绪的
     * MAIN_START_TRIGGERS 状态，且开始效果均尚未执行。结算完成后进入 MAIN_ACTION。
     */
    data class StartRecruit(
        /**
         * 本次招募阶段的玩家编号。
         */
        val playerId: PlayerId,
    ) : SimulationAction

    /**
     * 执行当前招募分支中的酒馆动作，使用该分支的实体动作编号。
     */
    data class Recruit(
        /**
         * 当前招募分支中的一项合法动作。
         */
        val action: GameAction,
    ) : SimulationAction
    /**
     * 模拟招募时间结束，结算己方回合结束效果并停在 MAIN_CLEANUP 入口。
     * 通过模拟会话显式执行此动作，不向客户端发送结束回合指令。
     */
    data class EndRecruit(
        /**
         * 结束招募阶段的玩家编号。
         */
        val playerId: PlayerId,
    ) : SimulationAction

    /**
     * 将已结算英雄伤害的战斗结果带回对应玩家的招募分支。玩家存活时准备新一轮商店和铸币，
     * 停在 MAIN_START_TRIGGERS，随后执行 StartRecruit。玩家出局或赢得大厅时进入 FINAL_GAMEOVER。
     */
    data class NextRecruit(
        /**
         * 经 SettleTavernCombat 结算的本轮独立战斗状态。
         */
        val combat: SimulationState,
        /**
         * 开战时大厅是否仅剩本场两位参战玩家。
         */
        val lastOpponent: Boolean,
        /**
         * 特殊玩法的下一轮基础铸币。省略时每轮增加一枚，直至本局铸币收入上限，普通初始上限为十枚。
         * 已安排在招募开始时发放的额外铸币单独结算。
         */
        val startingGold: Int? = null,
        /**
         * 大厅为下一轮安排的对手。配对尚未确定时为空。
         */
        val nextOpponentId: PlayerId? = null,
    ) : SimulationAction

    /**
     * 在模拟分支打出一张牌。
     */
    data class PlayCard(
        /**
         * 要打出的模拟实体。
         */
        val entity: SimEntityRef,
        /**
         * 动作使用的目标及选项。
         */
        val selections: ActionSelections = ActionSelections(),
        /**
         * 从 0 开始的插入位置，省略时放在最右侧。磁力随从放在己方机械左侧时与其合体。
         */
        val position: Int? = null
    ) : SimulationAction

    /**
     * 交易当前客户端选项授权的手牌，使用其牌库动作费用。
     */
    data class Trade(
        /**
         * 选项指定的手牌实体。
         */
        val entity: SimEntityRef.Observed,
    ) : SimulationAction

    /**
     * 在模拟分支使用一个能力。
     */
    data class UsePower(
        /**
         * 需要使用的能力实体。
         */
        val entity: SimEntityRef,
        /**
         * 动作使用的目标及选项。
         */
        val selections: ActionSelections = ActionSelections(),
    ) :
        SimulationAction

    /**
     * 在模拟分支发动攻击。
     */
    data class Attack(
        /**
         * 发起攻击的实体。
         */
        val attacker: SimEntityRef,
        /**
         * 被攻击的实体。
         */
        val target: SimEntityRef,
    ) : SimulationAction
    /**
     * 结束指定玩家的模拟回合。
     */
    data class EndTurn(
        /**
         * 需要结束回合的玩家 ID。
         */
        val playerId: PlayerId,
    ) : SimulationAction
}

/**
 * SAMPLE 使用种子采样随机结果；REQUEST 将随机分支交给调用方选择。
 */
enum class RandomModeEnum { SAMPLE, REQUEST }

/**
 * NEXT_TURN 完成回合交接；CURRENT_TURN 在结束阶段结算后停止，适用于单回合搜索。
 * @author 肖嘉威
 * @date 2026/10/25
 */
enum class TurnTransitionModeEnum { NEXT_TURN, CURRENT_TURN }

/**
 * 模拟会话设置，控制随机采样、轨迹记录及结束回合的推进方式。
 */
data class SimulationOptions(
    /**
     * 随机采样使用的种子。
     */
    val seed: Long = 0,
    /**
     * 随机分支由模拟器采样还是交给调用方选择。
     */
    val randomMode: RandomModeEnum = RandomModeEnum.SAMPLE,
    /**
     * 是否记录结算轨迹。
     */
    val traceEnabled: Boolean = true,
    /**
     * 结束回合后的状态推进方式。
     */
    val turnTransition: TurnTransitionModeEnum = TurnTransitionModeEnum.NEXT_TURN,
    /**
     * 搜索时跳过无法恢复的被动机制；主动动作无法结算时仍返回失败，由搜索排除该动作。
     */
    val skipUnsupported: Boolean = false,
    /**
     * 从真实酒馆招募快照打开会话时提供的共享池。由已有模拟状态创建的会话使用状态自身的卡池。
     */
    val initialTavernPool: TavernPool? = null,
    /**
     * 按观测实体编号提供手牌或酒馆购买按钮在持续光环之外的费用，包含独立费用附魔。
     * 从快照打开会话时，若显示费用已达下限且无法反推原值，可用已知的历史费用补全。
     */
    val initialCostsBeforeAuras: Map<EntityId, Int> = emptyMap(),
    /**
     * 提供本次构筑发现可选的卡号及正权重。调用方按当前职业、赛制、来源和效果筛选候选，
     * 同一结算上下文应返回相同结果。空表表示没有候选，返回 null 时可补充客户端实际展示的选项。
     */
    val discoverPool: ((AbilityContext, Effect.DiscoverCard) -> Map<CardId, Double>?)? = null,
    /**
     * 提供本次构筑随机召唤的候选及正权重。调用方按赛制、来源及效果限定的印刷属性筛选卡池。
     * 同一结算上下文应返回相同结果。空表表示没有候选，返回 null 时请求实际召唤的卡号。
     */
    val randomMinionPool: ((AbilityContext, Effect.SummonRandomMinion) -> Map<CardId, Double>?)? = null,
    /**
     * 提供本次构筑随机获取手牌的卡号及正权重。调用方按当前赛制、来源及效果筛选有效卡池。
     * 每次获取独立采样；同一结算上下文应返回相同结果。空表表示没有候选，返回 null 时请求实际卡号。
     */
    val randomCardPool: ((AbilityContext, Effect.GainRandomCard) -> Map<CardId, Double>?)? = null,
    /**
     * 按被变形的实体和指定印刷费用提供本赛制允许随机变形得到的随从及正权重。
     * 空表表示该费用没有候选。返回 null 时请求客户端结果，同一结算上下文应给出相同的卡池。
     */
    val evolutionPool: ((AbilityContext, SimEntityRef, Int) -> Map<CardId, Double>?)? = null,
    /**
     * 按当前赛制、来源和随机生成禁用规则提供符合筛选条件的法术及正权重。动态费用已折算为费用区间。
     * 没有合法目标的法术仍可被抽中。空表表示该费用没有候选，返回 null 时可补充实际施放的卡号。
     * 同一结算上下文应返回相同卡池。
     */
    val randomSpellPool: ((AbilityContext, RandomSpellFilter) -> Map<CardId, Double>?)? = null,
)

/**
 * 单次结算的效果数量预算与取消信号；预算耗尽通过结果报告。
 */
data class SimulationBudget(
    /**
     * 单次结算最多处理的效果数量。
     */
    val maxEffects: Int = 10_000,
    /**
     * 用于中止模拟结算的取消信号。
     */
    val cancellation: Cancellation = Cancellation.NONE,
)

/**
 * 模拟不支持的具体原因；code 供程序识别，message 供人阅读，卡号及能力标识可为空。
 */
data class SimulationIssue(
    /**
     * 供程序识别的原因代码。
     */
    val code: String,
    /**
     * 供人阅读的原因说明。
     */
    val message: String,
    /**
     * 相关卡牌编号；未知时为 null。
     */
    val cardId: CardId? = null,
    /**
     * 相关能力定义 ID；未知时为 null。
     */
    val abilityId: AbilityId? = null
)

/**
 * 待回答的模拟选项；恢复时使用 key 和 options 中的选项 ID。
 */
class ChoiceRequest(
    /**
     * 恢复选择时使用的请求标识。
     */
    val key: String,
    options: List<ChoiceOptionId>,
    /**
     * 供调用方阅读的请求说明。
     */
    val message: String = ""
) {
    /**
     * 可用于恢复选择的选项 ID。
     */
    val options = frozenList(options)
}

/**
 * 待选择的随机分支；weights 按分支顺序给出相对权重，恢复时传零基下标。
 */
class RandomRequest(
    /**
     * 恢复随机分支时使用的请求标识。
     */
    val key: String,
    weights: List<Double>,
    /**
     * 供调用方阅读的请求说明。
     */
    val message: String = ""
) {
    /**
     * 按分支顺序排列的相对权重。
     */
    val weights = frozenList(weights)
}

/**
 * 缺少继续模拟所需的信息；fields 指定需要补充的字段，entity 可指出相关实体。
 */
class InformationRequest(
    /**
     * 恢复结算时使用的请求标识。
     */
    val key: String,
    /**
     * 需要补充的信息说明。
     */
    val message: String,
    /**
     * 信息关联的实体；没有指定时为 null。
     */
    val entity: SimEntityRef? = null,
    fields: List<String> = emptyList()
) {
    /**
     * 需要补充的字段名称。
     */
    val fields = frozenList(fields)
}

/**
 * 恢复挂起结算所需的回答；key 必须对应当前请求，不得将未知事实当作零值补入。
 */
sealed interface ResolutionInput {
    /**
     * 对模拟选择请求的回答。
     */
    data class Choice(
        /**
         * 对应选择请求的标识。
         */
        val key: String,
        /**
         * 选中的选项 ID。
         */
        val optionId: ChoiceOptionId,
    ) : ResolutionInput
    /**
     * 对随机分支请求的回答。
     */
    data class Random(
        /**
         * 对应随机请求的标识。
         */
        val key: String,
        /**
         * 选中分支的零基下标。
         */
        val outcomeIndex: Int,
    ) : ResolutionInput
    /**
     * 对缺失信息请求的回答。
     */
    class Information(
        /**
         * 对应信息请求的标识。
         */
        val key: String,
        values: Map<String, String>
    ) : ResolutionInput {
        /**
         * 按字段名称索引的补充信息。
         */
        val values = frozenMap(values)
    }
}

/**
 * 中断的模拟结算可继续或分叉；续算不操作真实游戏。
 * @author 肖嘉威
 * @date 2026/10/25
 */
interface ResolutionContinuation {
    /**
     * 提供当前请求需要的输入并继续结算；input 的 key 必须对应待处理请求。
     * 预算或信息仍不足时，返回相应结果，不保证本次调用一定完成。
     */
    fun resume(input: ResolutionInput, budget: SimulationBudget = SimulationBudget()): ResolutionResult

    /**
     * 复制当前分支，供另一条搜索路径独立继续结算。
     */
    fun fork(): ResolutionContinuation
}

/**
 * 一次结算的结果；只有 Completed 表示结算完成，Pending 类结果可通过 continuation 续算。
 */
sealed interface ResolutionResult {
    /**
     * 截至本次返回时已记录的结算轨迹；是否记录由模拟设置控制。
     */
    val trace: ResolutionTrace

    /**
     * 结算完成。
     */
    data class Completed(
        /**
         * 结算后的模拟状态。
         */
        val state: SimulationState,
        override val trace: ResolutionTrace = ResolutionTrace.EMPTY
    ) :
        ResolutionResult

    /**
     * 结算等待调用方选择选项。
     */
    data class PendingChoice(
        /**
         * 需要回答的选择请求。
         */
        val request: ChoiceRequest,
        /**
         * 提供回答后继续结算的入口。
         */
        val continuation: ResolutionContinuation,
        override val trace: ResolutionTrace = ResolutionTrace.EMPTY
    ) : ResolutionResult

    /**
     * 结算等待调用方选择随机分支。
     */
    data class PendingRandom(
        /**
         * 需要回答的随机分支请求。
         */
        val request: RandomRequest,
        /**
         * 提供回答后继续结算的入口。
         */
        val continuation: ResolutionContinuation,
        override val trace: ResolutionTrace = ResolutionTrace.EMPTY
    ) : ResolutionResult

    /**
     * 结算等待调用方补充信息。
     */
    data class PendingInformation(
        /**
         * 需要回答的信息请求。
         */
        val request: InformationRequest,
        /**
         * 提供回答后继续结算的入口。
         */
        val continuation: ResolutionContinuation,
        override val trace: ResolutionTrace = ResolutionTrace.EMPTY
    ) : ResolutionResult

    /**
     * 当前结算遇到不支持的机制。
     */
    data class Unsupported(
        /**
         * 不支持的具体原因。
         */
        val issue: SimulationIssue,
        override val trace: ResolutionTrace = ResolutionTrace.EMPTY
    ) :
        ResolutionResult

    /**
     * 本次结算的效果数量预算已耗尽。
     */
    data class BudgetExhausted(override val trace: ResolutionTrace = ResolutionTrace.EMPTY) : ResolutionResult
    /**
     * 本次模拟结算已取消。
     */
    data class Cancelled(override val trace: ResolutionTrace = ResolutionTrace.EMPTY) : ResolutionResult
}

/**
 * 导入观测的结果：成功得到状态、缺少必要信息，或当前规则不支持。
 */
sealed interface SimulationImportResult {
    /**
     * 成功导入模拟状态。
     */
    data class Imported(
        /**
         * 导入得到的模拟状态。
         */
        val state: SimulationState,
    ) : SimulationImportResult
    /**
     * 导入需要更多信息。
     */
    data class PendingInformation(
        /**
         * 缺失的信息请求。
         */
        val request: InformationRequest,
    ) : SimulationImportResult
    /**
     * 导入遇到不支持的机制。
     */
    data class Unsupported(
        /**
         * 不支持的具体原因。
         */
        val issue: SimulationIssue,
    ) : SimulationImportResult
}

/**
 * 打开模拟会话的结果；只有 Opened 携带可用会话。
 */
sealed interface SimulationOpenResult {
    /**
     * 成功打开模拟会话。
     */
    data class Opened(
        /**
         * 可用于模拟的会话。
         */
        val session: SimulationSession,
    ) : SimulationOpenResult
    /**
     * 打开会话需要更多信息。
     */
    data class PendingInformation(
        /**
         * 缺失的信息请求。
         */
        val request: InformationRequest,
    ) : SimulationOpenResult
    /**
     * 打开会话遇到不支持的机制。
     */
    data class Unsupported(
        /**
         * 不支持的具体原因。
         */
        val issue: SimulationIssue,
    ) : SimulationOpenResult
}

/**
 * 宿主注入的模拟服务接口，SDK 不依赖结算器实现。
 * @author 肖嘉威
 * @date 2026/10/25
 */
interface SimulationService {
    /**
     * 将真实观测导入模拟状态；缺少必要信息或规则不支持时返回对应结果。
     */
    fun importSnapshot(observation: GameSnapshot, rules: RuleSet): SimulationImportResult

    /**
     * 从已有模拟状态创建独立会话；rules 提供卡牌规则，options 控制随机与回合推进。
     */
    fun create(
        state: SimulationState,
        rules: RuleSet,
        options: SimulationOptions = SimulationOptions()
    ): SimulationSession

    /**
     * 先导入观测，再创建模拟会话；导入失败时保留信息缺失或不支持的原因。
     */
    fun open(
        observation: GameSnapshot,
        rules: RuleSet,
        options: SimulationOptions = SimulationOptions()
    ): SimulationOpenResult =
        when (val imported = importSnapshot(observation, rules)) {
            is SimulationImportResult.Imported -> SimulationOpenResult.Opened(create(imported.state, rules, options))
            is SimulationImportResult.PendingInformation -> SimulationOpenResult.PendingInformation(imported.request)
            is SimulationImportResult.Unsupported -> SimulationOpenResult.Unsupported(imported.issue)
        }
}

/** 候选查询保留信息缺失和规则不支持，不能把失败伪装成无动作。 */
sealed interface CandidateResult {
    /**
     * 成功取得候选动作。
     */
    class Available(actions: List<SimulationAction>) : CandidateResult {
        /**
         * 当前可用的候选动作；空列表表示没有候选。
         */
        val actions = frozenList(actions)
    }

    /**
     * 查询候选动作需要更多信息。
     */
    data class PendingInformation(
        /**
         * 缺失的信息请求。
         */
        val request: InformationRequest,
    ) : CandidateResult
    /**
     * 查询候选动作遇到不支持的机制。
     */
    data class Unsupported(
        /**
         * 不支持的具体原因。
         */
        val issue: SimulationIssue,
    ) : CandidateResult
}

/**
 * 每个搜索分支独占一个会话，fork 复制分支状态与随机位置。
 * @author 肖嘉威
 * @date 2026/10/25
 */
interface SimulationSession {
    /**
     * 当前分支的不可变状态；它是模拟结果，不能作为真实观测提交给宿主。
     */
    val state: SimulationState

    /**
     * 复制当前分支，供另一条搜索路径独立继续结算。
     */
    fun fork(): SimulationSession

    /**
     * 从当前状态独立采样推演，使用给定种子，不消耗原分支的随机序列。未提供此能力时返回 Unsupported。
     */
    fun forkForPlanning(seed: Long): SimulationOpenResult = SimulationOpenResult.Unsupported(
        SimulationIssue("PLANNING_UNAVAILABLE", "此模拟会话未提供独立采样")
    )

    /**
     * 查询当前模拟状态中指定玩家的候选动作；Available 中的空列表才表示无候选。
     */
    fun candidates(playerId: PlayerId): CandidateResult

    /**
     * 在当前模拟分支结算一个动作，不发送真实游戏输入。
     * EndTurn 默认包含下一回合初始化；必要信息缺失时使用返回的 continuation 续算。
     * budget 控制效果数量和取消信号，调用方应检查结果是否 Completed。
     */
    fun resolve(action: SimulationAction, budget: SimulationBudget = SimulationBudget()): ResolutionResult

    /**
     * 将真实观测中的 GameAction 映射到模拟根动作并结算；不会发送真实游戏输入。
     */
    fun resolveRoot(action: GameAction, budget: SimulationBudget = SimulationBudget()): ResolutionResult
}
