package club.xiaojiawei.hs.log

/**
 * 日志协议的不可变观测事件，不持有可变游戏对象或执行行为。
 * @author 肖嘉威
 * @date 2026/10/24
 */
sealed interface ProtocolEvent {
    /**
     * 返回产生此事件的原始日志记录。
     */
    fun record(): LogRecord
    /**
     * 协议实体观测的类型。
     */
    enum class EntityKindEnum { GAME, PLAYER, CREATE, UPDATE, SHOW, CHANGE }
    /**
     * 日志中的时间线重置标记。
     */
    enum class ResetMarkerEnum { GAME_RESET_BLOCK, RESET_GAME }
    /**
     * 选择界面的展示状态。
     */
    enum class ChoiceDisplayEnum { WAITING, SHOWN, HIDING, HIDDEN }

    /**
     * 观测到对局创建。
     */
    data class GameCreated(val record: LogRecord, val taskList: Int? = null) : ProtocolEvent {
        override fun record() = record
    }

    /**
     * 对局元数据随权威 CREATE_GAME 进入同一纪元，不推进动画状态。
     */
    data class GameTypeObserved(val record: LogRecord, val gameType: String) : ProtocolEvent {
        override fun record() = record
    }

    /**
     * 观测到时间线重置标记；authoritative 表示该标记可作为权威重置。
     */
    data class TimelineResetObserved(
        val record: LogRecord,
        val marker: ResetMarkerEnum,
        val authoritative: Boolean = false,
    ) : ProtocolEvent {
        override fun record() = record
        /**
         * 返回观测到的重置标记。
         */
        fun marker() = marker
    }

    /**
     * 观测到实体及其标签信息。
     */
    class EntityUpsert(val record: LogRecord, val entityId: Int, val kind: EntityKindEnum, val cardId: String?, val name: String?, val playerId: Int?, tags: Map<String, String>, descriptorTags: Map<String, String> = emptyMap()) : ProtocolEvent {
        val tags: Map<String, String> = java.util.Map.copyOf(tags)
        /**
         * 描述符可能滞后于 TAG_CHANGE，只能补全尚未观测的标签。
         */
        val descriptorTags: Map<String, String> = java.util.Map.copyOf(descriptorTags)
        override fun record() = record
        /**
         * 返回实体的协议编号。
         */
        fun entityId() = entityId
        /**
         * 返回实体观测类型。
         */
        fun kind() = kind
        /**
         * 返回卡牌编号；未提供时为 null。
         */
        fun cardId() = cardId
        /**
         * 返回实体名称。
         */
        fun name() = name
        /**
         * 返回玩家协议编号。
         */
        fun playerId() = playerId
        /**
         * 返回实体的协议标签。
         */
        fun tags() = tags
        /**
         * 返回实体描述符中携带的标签。
         */
        fun descriptorTags() = descriptorTags
        override fun equals(other: Any?): Boolean = other is EntityUpsert && record == other.record && entityId == other.entityId && kind == other.kind && cardId == other.cardId && name == other.name && playerId == other.playerId && tags == other.tags && descriptorTags == other.descriptorTags
        override fun hashCode() = java.util.Objects.hash(record, entityId, kind, cardId, name, playerId, tags, descriptorTags)
        override fun toString() = "EntityUpsert(record=$record, entityId=$entityId, kind=$kind, cardId=$cardId, name=$name, playerId=$playerId, tags=$tags, descriptorTags=$descriptorTags)"
    }

    /**
     * 观测到实体标签变化。
     */
    data class TagChanged(val record: LogRecord, val entity: EntityReference, val tag: String, val value: String) : ProtocolEvent {
        override fun record() = record
        /**
         * 返回协议实体引用。
         */
        fun entity() = entity
        /**
         * 返回协议标签名称。
         */
        fun tag() = tag
        /**
         * 返回协议标签值。
         */
        fun value() = value
    }

    /**
     * 权威伤害元数据中的受击实体及实际伤害，防止的伤害为零。
     * @property record 包含受击实体的原始日志行。
     * @property target 受击实体的协议引用。
     * @property amount 实际伤害，包含护甲吸收的点数。
     */
    data class DamageObserved(
        val record: LogRecord,
        val target: EntityReference,
        val amount: Int,
    ) : ProtocolEvent {
        init { require(amount >= 0) }
        override fun record() = record
    }

    /**
     * 观测到实体隐藏及其区域。
     */
    data class EntityHidden(val record: LogRecord, val entity: EntityReference, val zone: String?) : ProtocolEvent {
        override fun record() = record
        /**
         * 返回协议实体引用。
         */
        fun entity() = entity
        /**
         * 返回协议区域名称；未提供时为 null。
         */
        fun zone() = zone
    }

    /**
     * 观测到协议效果块开始。
     */
    data class BlockStarted constructor(val record: LogRecord, val type: String, val entity: EntityReference?, val target: EntityReference?, val triggerKeyword: String?, val subOption: Int? = null) : ProtocolEvent {
        override fun record() = record
        /**
         * 返回协议类型。
         */
        fun type() = type
        /**
         * 返回协议实体引用。
         */
        fun entity() = entity
        /**
         * 返回目标实体引用；未提供时为 null。
         */
        fun target() = target
        /**
         * 返回触发关键字；未提供时为 null。
         */
        fun triggerKeyword() = triggerKeyword
    }

    /**
     * 观测到协议效果块结束。
     */
    data class BlockEnded(val record: LogRecord) : ProtocolEvent {
        override fun record() = record
    }

    /**
     * 观测到玩家的候选选择及数量范围。
     */
    class ChoicesOffered(val record: LogRecord, val choiceId: Int, val playerName: String, val taskList: Int?, val source: EntityReference?, entityIds: List<Int>, val minChoices: Int, val maxChoices: Int, val choiceType: String) : ProtocolEvent {
        val entityIds: List<Int> = java.util.List.copyOf(entityIds)
        override fun record() = record
        /**
         * 返回协议选择请求编号。
         */
        fun choiceId() = choiceId
        /**
         * 返回玩家名称。
         */
        fun playerName() = playerName
        /**
         * 返回关联的客户端任务列表编号。
         */
        fun taskList() = taskList
        /**
         * 返回来源实体引用；未提供时为 null。
         */
        fun source() = source
        /**
         * 返回协议中的实体编号列表。
         */
        fun entityIds() = entityIds
        /**
         * 返回最少选择数量。
         */
        fun minChoices() = minChoices
        /**
         * 返回最多选择数量。
         */
        fun maxChoices() = maxChoices
        /**
         * 返回协议选择类型。
         */
        fun choiceType() = choiceType
        override fun equals(other: Any?): Boolean = other is ChoicesOffered && record == other.record && choiceId == other.choiceId && playerName == other.playerName && taskList == other.taskList && source == other.source && entityIds == other.entityIds && minChoices == other.minChoices && maxChoices == other.maxChoices && choiceType == other.choiceType
        override fun hashCode() = java.util.Objects.hash(record, choiceId, playerName, taskList, source, entityIds, minChoices, maxChoices, choiceType)
        override fun toString() = "ChoicesOffered(record=$record, choiceId=$choiceId, playerName=$playerName, taskList=$taskList, source=$source, entityIds=$entityIds, minChoices=$minChoices, maxChoices=$maxChoices, choiceType=$choiceType)"
    }

    /**
     * 观测到玩家选择的实体。
     */
    class EntitiesChosen(val record: LogRecord, val choiceId: Int, val playerName: String, entityIds: List<Int>) : ProtocolEvent {
        val entityIds: List<Int> = java.util.List.copyOf(entityIds)
        override fun record() = record
        /**
         * 返回协议选择请求编号。
         */
        fun choiceId() = choiceId
        /**
         * 返回玩家名称。
         */
        fun playerName() = playerName
        /**
         * 返回协议中的实体编号列表。
         */
        fun entityIds() = entityIds
        override fun equals(other: Any?): Boolean = other is EntitiesChosen && record == other.record && choiceId == other.choiceId && playerName == other.playerName && entityIds == other.entityIds
        override fun hashCode() = java.util.Objects.hash(record, choiceId, playerName, entityIds)
        override fun toString() = "EntitiesChosen(record=$record, choiceId=$choiceId, playerName=$playerName, entityIds=$entityIds)"
    }

    /**
     * 观测到选择界面的展示状态变化。
     */
    data class ChoiceVisibilityChanged(val record: LogRecord, val choiceId: Int, val visibility: ChoiceDisplayEnum, val taskList: Int?) : ProtocolEvent {
        override fun record() = record
        /**
         * 返回协议选择请求编号。
         */
        fun choiceId() = choiceId
        /**
         * 返回选择界面的展示状态。
         */
        fun visibility() = visibility
        /**
         * 返回关联的客户端任务列表编号。
         */
        fun taskList() = taskList
    }

    /**
     * 客户端开始打印并执行一个任务片段；任务片段与因果效果块分别计数。
     */
    data class TaskListStarted(val record: LogRecord, val taskList: Int) : ProtocolEvent {
        override fun record() = record
        /**
         * 返回关联的客户端任务列表编号。
         */
        fun taskList() = taskList
    }

    /**
     * 观测到客户端任务片段结束。
     */
    data class TaskListEnded(val record: LogRecord, val taskList: Int) : ProtocolEvent {
        override fun record() = record
        /**
         * 返回关联的客户端任务列表编号。
         */
        fun taskList() = taskList
    }

    /**
     * 观测到玩家编号和名称的关联。
     */
    data class PlayerNamed(val record: LogRecord, val playerId: Int, val playerName: String) : ProtocolEvent {
        override fun record() = record
        /**
         * 返回玩家协议编号。
         */
        fun playerId() = playerId
        /**
         * 返回玩家名称。
         */
        fun playerName() = playerName
    }

    /**
     * 观测到客户端选项包开始。
     */
    data class OptionsStarted(val record: LogRecord, val packetId: Long) : ProtocolEvent {
        override fun record() = record
        /**
         * 返回协议选项包编号。
         */
        fun packetId() = packetId
    }

    /**
     * 观测到客户端选项包及其选项。
     */
    class OptionsOffered(val record: LogRecord, val packetId: Long, options: List<Option>) : ProtocolEvent {
        val options: List<Option> = java.util.List.copyOf(options)
        override fun record() = record
        /**
         * 返回协议选项包编号。
         */
        fun packetId() = packetId
        /**
         * 返回选项包中的选项列表。
         */
        fun options() = options
        override fun equals(other: Any?): Boolean = other is OptionsOffered && record == other.record && packetId == other.packetId && options == other.options
        override fun hashCode() = java.util.Objects.hash(record, packetId, options)
        override fun toString() = "OptionsOffered(record=$record, packetId=$packetId, options=$options)"
    }

    /**
     * 日志中一项客户端选项及其目标和分支。
     */
    class Option constructor(val index: Int, val type: String?, val entity: EntityReference?, val error: String?, val errorParam: String?, targets: List<OptionTarget>, subOptions: List<SubOption>, val powerKeyword: Int? = null) {
        val targets: List<OptionTarget> = java.util.List.copyOf(targets)
        val subOptions: List<SubOption> = java.util.List.copyOf(subOptions)
        init { require(powerKeyword == null || powerKeyword >= 0) { "negative power keyword" } }
        /**
         * 返回在所属协议列表中的索引。
         */
        fun index() = index
        /**
         * 返回协议类型。
         */
        fun type() = type
        /**
         * 返回协议实体引用。
         */
        fun entity() = entity
        /**
         * 返回客户端提供的错误标识。
         */
        fun error() = error
        /**
         * 返回客户端提供的错误参数。
         */
        fun errorParam() = errorParam
        /**
         * 返回选项的目标列表。
         */
        fun targets() = targets
        /**
         * 返回选项的子选项列表。
         */
        fun subOptions() = subOptions
        /**
         * 返回协议能力关键字；未提供时为 null。
         */
        fun powerKeyword() = powerKeyword
        override fun equals(other: Any?): Boolean = other is Option && index == other.index && type == other.type && entity == other.entity && error == other.error && errorParam == other.errorParam && targets == other.targets && subOptions == other.subOptions && powerKeyword == other.powerKeyword
        override fun hashCode() = java.util.Objects.hash(index, type, entity, error, errorParam, targets, subOptions, powerKeyword)
        override fun toString() = "Option(index=$index, type=$type, entity=$entity, error=$error, errorParam=$errorParam, targets=$targets, subOptions=$subOptions, powerKeyword=$powerKeyword)"
    }

    /**
     * 日志中一项客户端子选项及其目标。
     */
    class SubOption constructor(val index: Int, val entity: EntityReference?, val error: String?, val errorParam: String?, targets: List<OptionTarget>, val powerKeyword: Int? = null) {
        val targets: List<OptionTarget> = java.util.List.copyOf(targets)
        init { require(powerKeyword == null || powerKeyword >= 0) { "negative power keyword" } }
        /**
         * 返回在所属协议列表中的索引。
         */
        fun index() = index
        /**
         * 返回协议实体引用。
         */
        fun entity() = entity
        /**
         * 返回客户端提供的错误标识。
         */
        fun error() = error
        /**
         * 返回客户端提供的错误参数。
         */
        fun errorParam() = errorParam
        /**
         * 返回选项的目标列表。
         */
        fun targets() = targets
        /**
         * 返回协议能力关键字；未提供时为 null。
         */
        fun powerKeyword() = powerKeyword
        override fun equals(other: Any?): Boolean = other is SubOption && index == other.index && entity == other.entity && error == other.error && errorParam == other.errorParam && targets == other.targets && powerKeyword == other.powerKeyword
        override fun hashCode() = java.util.Objects.hash(index, entity, error, errorParam, targets, powerKeyword)
        override fun toString() = "SubOption(index=$index, entity=$entity, error=$error, errorParam=$errorParam, targets=$targets, powerKeyword=$powerKeyword)"
    }

    /**
     * 日志中选项目标及其错误信息。
     */
    data class OptionTarget(val index: Int, val entity: EntityReference?, val error: String?, val errorParam: String?) {
        /**
         * 返回在所属协议列表中的索引。
         */
        fun index() = index
        /**
         * 返回协议实体引用。
         */
        fun entity() = entity
        /**
         * 返回客户端提供的错误标识。
         */
        fun error() = error
        /**
         * 返回客户端提供的错误参数。
         */
        fun errorParam() = errorParam
    }

    /**
     * GameState 提前报告的动作块或回合结束信号，仅用于确认受理，不参与棋盘归并或历史记录。
     */
    data class ActionResponse(val signal: ProtocolEvent, val topLevel: Boolean) : ProtocolEvent {
        init {
            require(signal is BlockStarted || signal is TagChanged)
        }

        override fun record() = signal.record()
    }

    /**
     * 观测到客户端发送的选项、目标和位置。
     */
    data class OptionSent(val record: LogRecord, val optionIndex: Int, val subOptionIndex: Int, val targetEntityId: Int, val position: Int) : ProtocolEvent {
        override fun record() = record
        /**
         * 返回发送的选项索引。
         */
        fun optionIndex() = optionIndex
        /**
         * 返回发送的子选项索引。
         */
        fun subOptionIndex() = subOptionIndex
        /**
         * 返回发送的目标实体编号。
         */
        fun targetEntityId() = targetEntityId
        /**
         * 返回发送的目标位置。
         */
        fun position() = position
    }

    /**
     * 观测到已有客户端选项失效。
     */
    data class OptionsInvalidated(
        val record: LogRecord,
        val reason: String,
        val cause: CauseEnum = CauseEnum.OPTIONS_PACKET
    ) : ProtocolEvent {
        /**
         * 客户端选项失效的来源。
         */
        enum class CauseEnum { OPTIONS_PACKET, UPSTREAM_STATE_ADVANCED }
        override fun record() = record
        /**
         * 返回状态原因。
         */
        fun reason() = reason
    }

}
