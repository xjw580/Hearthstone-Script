package club.xiaojiawei.hs.sdk

import club.xiaojiawei.hs.api.ChoiceId
import club.xiaojiawei.hs.api.PlayerId
import club.xiaojiawei.hs.api.EntityId
import club.xiaojiawei.hs.api.EntitySnapshot
import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.api.PlayerView
import club.xiaojiawei.hs.api.StateVersion
import club.xiaojiawei.hs.api.TurnActions
import club.xiaojiawei.hs.api.GameAction
import club.xiaojiawei.hs.api.ChoiceView
import java.time.Duration
import club.xiaojiawei.hs.log.GameHistory
import java.time.Instant

/**
 * 策略读取的固定日志、历史与视觉观测
 * @author 肖嘉威
 * @date 2026/10/28 20:54
 */
class GameObservation(
    /**
     * 本次观测的标识。
     */
    val id: ObservationId,
    /**
     * 本次观测的游戏状态快照。
     */
    val snapshot: GameSnapshot,
    /**
     * 截止本次观测的游戏日志历史。
     */
    val history: GameHistory,
    /**
     * 本次观测中的视觉结果。
     */
    val visual: VisualObservation,
    /**
     * 此观测所属的玩家 ID。
     */
    val playerId: PlayerId,
    /**
     * 视觉观测的修订号。
     */
    val visualRevision: Long = 0,
    /**
     * 离线模拟器为当前分支枚举的全部回合候选。宿主观测从客户端选项读取动作。
     */
    simulatedActions: List<GameAction>? = null,
) {
    internal val simulatedTurnActions = simulatedActions?.let { TurnActions.simulated(snapshot, playerId, it) }

    /**
     * 当前候选动作所属的局面版本。客户端选项尚未到达时为 null，离线候选使用分支的当前步。
     */
    val actionVersion: StateVersion? get() = if (simulatedTurnActions == null) snapshot.options.version else snapshot.version

    /**
     * 本次历史观测的事件游标，可用于后续查询新增事件。
     */
    val eventCursor get() = history.cursor

    /**
     * 本观测中我方玩家的只读视图。
     */
    val me: PlayerView get() = snapshot.player(playerId)

    /**
     * 普通对战的对方玩家；身份信息不完整或酒馆模式下返回 null。
     */
    val opponent: PlayerView? get() = me.opponent

    /**
     * 查询本观测中的实体；实体不存在时返回 null。
     */
    fun entity(entityId: EntityId): EntitySnapshot? = snapshot.entities[entityId]

    /**
     * 与本观测绑定的回合动作视图。离线观测使用模拟器在该步枚举的候选。
     */
    val actions: TurnActions by lazy { simulatedTurnActions ?: TurnActions.available(snapshot, playerId) }

    /**
     * 本观测中的我方换牌视图；是否可选应检查 prepare 的结果。
     */
    val mulligan: ChoiceView get() = ChoiceView.mulligan(snapshot, playerId)

    /**
     * 按协议选择 ID 取得我方普通选择视图；ID 不是候选位置。
     */
    fun choice(choiceId: ChoiceId): ChoiceView = ChoiceView.choice(snapshot, playerId, choiceId)

    /**
     * 生成以本观测为依据的动作决策，不立即操作游戏。
     * @param interaction 交互设置，null 继承宿主设置。
     * @param confirmation 确认方式，null 继承宿主设置。
     * @param confirmationTimeout 日志确认阶段的等待时长；null 使用宿主默认值。
     */
    fun action(
        action: GameAction,
        interaction: InteractionOptions? = null,
        confirmation: ConfirmationOptions? = null,
        confirmationTimeout: Duration? = null,
    ): Decision.Action = Decision.Action(action, confirmationTimeout, confirmation, this, interaction)

    /**
     * 将动作绑定到观测；strictMode 为 true 时，首次发送前要求日志版本完全一致。
     */
    fun action(
        action: GameAction,
        interaction: InteractionOptions? = null,
        confirmation: ConfirmationOptions? = null,
        confirmationTimeout: Duration? = null,
        strictMode: Boolean,
    ): Decision.Action = Decision.Action(action, confirmationTimeout, confirmation, this, interaction, strictMode)

    /**
     * 读取来源实体的视觉就绪状态，不等待新帧，也不判断目标或动作合法性。
     * 视觉服务不可用、映射过期或尚未观察该实体时返回 UNKNOWN，并附带原因。
     */
    fun readiness(entityId: EntityId, interaction: InteractionKindEnum): InteractionState =
        if (visual.unavailableReason != null) InteractionState(
            ReadinessEnum.UNKNOWN, reason = visual.unavailableReason,
            availability = VisualAvailabilityEnum.UNAVAILABLE
        )
        else if (visual.mappingVersion != snapshot.version) InteractionState(
            ReadinessEnum.UNKNOWN,
            reason = "视觉对象映射已过期"
        )
        else visual.interactions[InteractionKey(entityId, interaction)]
            ?: InteractionState(ReadinessEnum.UNKNOWN, reason = visual.unavailableReason ?: "尚未观察此对象")
}

/**
 * 带采集时间和对象映射版本的视觉结果
 * @author 肖嘉威
 * @date 2026/10/28 20:54
 */
class VisualObservation(
    /**
     * 画面帧标识；未取得画面时为 null。
     */
    val frameId: FrameId?,
    /**
     * 画面采集时间；未取得画面时为 null。
     */
    val capturedAt: Instant?,
    /**
     * 视觉对象映射所依据的状态版本。
     */
    val mappingVersion: StateVersion?,
    interactions: Map<InteractionKey, InteractionState>,
    /**
     * 视觉观测不可用的原因；可用时为 null。
     */
    val unavailableReason: String? = null,
) {
    /**
     * 各来源实体及操作对应的视觉状态。
     */
    val interactions: Map<InteractionKey, InteractionState> = java.util.Map.copyOf(interactions)

    companion object {
        /**
         * 创建没有视觉数据的观测，并保存不可用原因。
         */
        fun unavailable(reason: String) = VisualObservation(null, null, null, emptyMap(), reason)
    }
}

/**
 * 来源实体及其请求的操作
 * @author 肖嘉威
 * @date 2026/10/28 20:54
 */
data class InteractionKey(
    /**
     * 操作来源实体的 ID。
     */
    val entityId: EntityId,
    /**
     * 需要观察的操作类别。
     */
    val kind: InteractionKindEnum,
)

/**
 * 可以观察来源就绪的操作类别
 * @author 肖嘉威
 * @date 2026/10/28 20:54
 */
enum class InteractionKindEnum { PLAY_CARD, ATTACK, USE_POWER }

/**
 * 来源边框的就绪结论
 * @author 肖嘉威
 * @date 2026/10/28 20:54
 */
enum class ReadinessEnum { READY, NOT_READY, UNKNOWN }

/**
 * 条件边框提示，与操作合法性分别表达
 * @author 肖嘉威
 * @date 2026/10/28 20:54
 */
enum class ConditionHintEnum { ACTIVE, INACTIVE, UNKNOWN, NOT_APPLICABLE }

/**
 * 当前来源的视觉状态
 * @author 肖嘉威
 * @date 2026/10/28 20:54
 */
data class InteractionState(
    /**
     * 来源是否已在视觉上就绪。
     */
    val readiness: ReadinessEnum,
    /**
     * 条件边框的提示状态。
     */
    val conditionHint: ConditionHintEnum = ConditionHintEnum.UNKNOWN,
    /**
     * 观测结论或不可用状态的说明。
     */
    val reason: String = "",
    /**
     * 视觉能力的可用状态。
     */
    val availability: VisualAvailabilityEnum = VisualAvailabilityEnum.AVAILABLE,
)

/**
 * 视觉能力和配置可用性，与本帧是否识别成功分别表达
 */
enum class VisualAvailabilityEnum { AVAILABLE, UNCONFIGURED, UNSUPPORTED, UNAVAILABLE }

/**
 * 本次指向交互中的目标结论
 * @author 肖嘉威
 * @date 2026/10/28 20:54
 */
enum class TargetabilityEnum { ALLOWED, FORBIDDEN, UNKNOWN }

/**
 * 目标检测所绑定的物理交互及实体
 * @author 肖嘉威
 * @date 2026/10/28 20:54
 */
data class TargetObservation(
    /**
     * 本次物理交互的标识。
     */
    val interactionId: InteractionId,
    /**
     * 操作来源实体的 ID。
     */
    val sourceEntityId: EntityId,
    /**
     * 被检查目标实体的 ID。
     */
    val targetEntityId: EntityId,
    /**
     * 目标检测所使用的画面帧标识。
     */
    val frameId: FrameId,
    /**
     * 画面采集时间。
     */
    val capturedAt: Instant,
    /**
     * 视觉对象映射所依据的状态版本。
     */
    val mappingVersion: StateVersion,
    /**
     * 对目标是否可指向的判断。
     */
    val targetability: TargetabilityEnum,
)
