package club.xiaojiawei.hs.api

/**
 * 仅含数据的动作意图。宿主绑定 StateVersion 并在执行前验证合法性。
 * PlayCard 的 position 是从零开始的插入位置，空值由宿主决定。
 * Mulligan 的 entityIds 表示要替换的牌，空列表表示全部保留。
 * @author 肖嘉威
 * @date 2026/10/24
 */
sealed interface GameAction {
    /**
     * 将可交易手牌放回牌库并抽牌。
     */
    data class Trade(val entityId: EntityId) : GameAction

    /**
     * 将可锻造手牌拖向牌库，支付费用并升级该手牌。
     */
    data class Forge(val entityId: EntityId) : GameAction

    /**
     * 发送本方英雄表情。
     */
    data class SendEmote(val emote: EmoteEnum) : GameAction

    /**

     * 购买指定商店实体；不是打出该实体。

     */
    data class Buy(val entityId: EntityId) : GameAction

    /**

     * 出售我方战场上的随从。

     */
    data class Sell(val entityId: EntityId) : GameAction

    /**

     * 刷新、冻结及升级均绑定当前日志中的按钮实体。冻结按钮也用于解除冻结。

     */
    data class Refresh(val entityId: EntityId) : GameAction
    /**
     * 冻结或解除冻结商店，实体 ID 指向冻结按钮。
     */
    data class Freeze(val entityId: EntityId) : GameAction
    /**
     * 升级酒馆，实体 ID 指向升级按钮。
     */
    data class UpgradeTavern(val entityId: EntityId) : GameAction

    /**

     * 酒馆机制按钮，例如黑暗发现。

     */
    data class ActivateTavernButton(val entityId: EntityId) : GameAction

    /**

     * position 为移动完成后的零基站位。

     */
    data class MoveMinion(val entityId: EntityId, val position: Int) : GameAction

    /**

     * 英雄选择指定选中的英雄，不使用普通对战的换牌语义。

     */
    data class SelectHero(val choiceId: ChoiceId, val entityId: EntityId) : GameAction

    /**
     * 打出一张手牌。
     * 多目标由宿主逐阶段等待、校验和点击；当前 options 只授权首次目标。
     * @param entityId 当前对局中的手牌实体 ID，不是静态卡号。
     * @param targetEntityIds 按客户端选择顺序排列的目标实体 ID；允许重复，无目标时传空列表。
     * @param position 零基插入位置；null 由宿主决定。
     * @param choiceEntityId 抉择分支的实体 ID；普通出牌传 null。
     * @param magneticTargetEntityId 磁力合体的友方机械实体 ID；position 为其左侧插入位置，不属于指向目标。
     */
    class PlayCard(
        entityId: EntityId,
        targetEntityIds: List<EntityId>,
        position: Int?,
        val choiceEntityId: EntityId?,
        val magneticTargetEntityId: EntityId?
    ) : GameAction {
        constructor(entityId: EntityId, targetEntityIds: List<EntityId>, position: Int?, choiceEntityId: EntityId?) :
                this(entityId, targetEntityIds, position, choiceEntityId, null)

        constructor(entityId: EntityId, targetEntityIds: List<EntityId>, position: Int? = null) :
                this(entityId, targetEntityIds, position, null)

        constructor(entityId: EntityId, targetEntityId: EntityId? = null, position: Int? = null) :
                this(entityId, listOfNotNull(targetEntityId), position)

        constructor(card: EntitySnapshot, target: EntitySnapshot? = null, position: Int? = null) :
                this(card.id, target?.id, position)

        /**
         * 动作来源实体的对局内 ID。
         */
        val entityId: EntityId = entityId
        /**
         * 按选择顺序排列的目标实体 ID。
         */
        val targetEntityIds: List<EntityId> = ApiChecks.immutableList(targetEntityIds)
        /**
         * 首次指向的目标；后续目标由宿主按阶段检查。
         */
        val targetEntityId: EntityId? get() = targetEntityIds.firstOrNull()
        /**
         * 零基插入位置；null 表示由宿主决定。
         */
        val position: Int? = position

        init {
            ApiChecks.positive(entityId, "entityId")
            ApiChecks.optionalEntityId(choiceEntityId, "choiceEntityId")
            ApiChecks.optionalEntityId(magneticTargetEntityId, "magneticTargetEntityId")
            require(magneticTargetEntityId == null || position != null && targetEntityIds.isEmpty() && choiceEntityId == null) {
                "磁力合体必须指定位置，不能同时指定指向目标或抉择分支"
            }
            this.targetEntityIds.forEach { ApiChecks.positive(it, "targetEntityIds entry") }
            position?.let { ApiChecks.nonNegative(it, "position") }
        }

        override fun equals(other: Any?): Boolean = other is PlayCard &&
                java.util.Objects.equals(entityId, other.entityId) &&
                targetEntityIds == other.targetEntityIds &&
                java.util.Objects.equals(position, other.position) && choiceEntityId == other.choiceEntityId &&
                magneticTargetEntityId == other.magneticTargetEntityId

        override fun hashCode(): Int {
            var result = 0
            result = 31 * result + java.util.Objects.hashCode(entityId)
            result = 31 * result + targetEntityIds.hashCode()
            result = 31 * result + java.util.Objects.hashCode(position)
            result = 31 * result + java.util.Objects.hashCode(choiceEntityId)
            result = 31 * result + java.util.Objects.hashCode(magneticTargetEntityId)
            return result
        }

        override fun toString(): String =
            "PlayCard[entityId=$entityId, targetEntityIds=$targetEntityIds, position=$position, choiceEntityId=$choiceEntityId, magneticTargetEntityId=$magneticTargetEntityId]"
    }

    /**
     * 让指定实体攻击目标；英雄和随从均使用实体 ID。
     * 此对象只表达意图，构造成功不代表当前允许攻击。
     */
    class Attack(
        attackerId: EntityId,
        targetId: EntityId
    ) : GameAction {
        constructor(attacker: EntitySnapshot, target: EntitySnapshot) : this(attacker.id, target.id)

        /**
         * 攻击者的实体 ID。
         */
        val attackerId: EntityId = attackerId
        /**
         * 攻击目标的实体 ID。
         */
        val targetId: EntityId = targetId

        init {
            ApiChecks.positive(attackerId, "attackerId"); ApiChecks.positive(targetId, "targetId")
        }

        override fun equals(other: Any?): Boolean = other is Attack &&
                java.util.Objects.equals(attackerId, other.attackerId) &&
                java.util.Objects.equals(targetId, other.targetId)

        override fun hashCode(): Int {
            var result = 0
            result = 31 * result + java.util.Objects.hashCode(attackerId)
            result = 31 * result + java.util.Objects.hashCode(targetId)
            return result
        }

        override fun toString(): String = "Attack[attackerId=$attackerId, targetId=$targetId]"
    }

    /**
     * 使用英雄技能、地标或其他可激活能力。
     * @param entityId 能力来源实体 ID。
     * @param targetEntityId 无目标能力传 null。
     * @param abilityEntityId 需要先选择子能力时传对应实体 ID，否则为 null。
     */
    class UsePower constructor(
        entityId: EntityId,
        targetEntityId: EntityId? = null,
        val abilityEntityId: EntityId? = null
    ) : GameAction {
        constructor(power: EntitySnapshot, target: EntitySnapshot? = null, ability: EntitySnapshot? = null) :
                this(power.id, target?.id, ability?.id)

        /**
         * 动作来源实体的对局内 ID。
         */
        val entityId: EntityId = entityId
        /**
         * 目标实体 ID；无目标时为 null。
         */
        val targetEntityId: EntityId? = targetEntityId

        init {
            ApiChecks.positive(entityId, "entityId"); ApiChecks.optionalEntityId(targetEntityId, "targetEntityId")
            ApiChecks.optionalEntityId(abilityEntityId, "abilityEntityId")
        }

        override fun equals(other: Any?): Boolean = other is UsePower &&
                java.util.Objects.equals(entityId, other.entityId) &&
                java.util.Objects.equals(
                    targetEntityId,
                    other.targetEntityId
                ) && abilityEntityId == other.abilityEntityId

        override fun hashCode(): Int {
            var result = 0
            result = 31 * result + java.util.Objects.hashCode(entityId)
            result = 31 * result + java.util.Objects.hashCode(targetEntityId)
            result = 31 * result + java.util.Objects.hashCode(abilityEntityId)
            return result
        }

        override fun toString(): String =
            "UsePower[entityId=$entityId, targetEntityId=$targetEntityId, abilityEntityId=$abilityEntityId]"
    }

    /**
     * 提交普通选择请求的候选实体 ID；此对象不执行输入。
     */
    class Choose(
        choiceId: ChoiceId,
        entityIds: List<EntityId?>?
    ) : GameAction {
        /**
         * 协议选择请求编号。
         */
        val choiceId: ChoiceId = choiceId
        /**
         * 本动作选择的实体 ID。
         */
        val entityIds: List<EntityId> = ApiChecks.entityIds(entityIds, "entityIds")

        init {
            ApiChecks.nonNegative(choiceId, "choiceId")
        }

        override fun equals(other: Any?): Boolean = other is Choose &&
                java.util.Objects.equals(choiceId, other.choiceId) &&
                java.util.Objects.equals(entityIds, other.entityIds)

        override fun hashCode(): Int {
            var result = 0
            result = 31 * result + java.util.Objects.hashCode(choiceId)
            result = 31 * result + java.util.Objects.hashCode(entityIds)
            return result
        }

        override fun toString(): String = "Choose[choiceId=$choiceId, entityIds=$entityIds]"
    }

    /**
     * 提交要替换的起手牌实体 ID；空列表表示全部保留。
     */
    class Mulligan(
        entityIds: List<EntityId?>?
    ) : GameAction {
        /**
         * 本动作选择的实体 ID。
         */
        val entityIds: List<EntityId> = ApiChecks.entityIds(entityIds, "entityIds")

        init {

        }

        override fun equals(other: Any?): Boolean = other is Mulligan &&
                java.util.Objects.equals(entityIds, other.entityIds)

        override fun hashCode(): Int {
            var result = 0
            result = 31 * result + java.util.Objects.hashCode(entityIds)
            return result
        }

        override fun toString(): String = "Mulligan[entityIds=$entityIds]"
    }

    /**
     * 表达结束当前回合的意图。
     */
    class EndTurn(

    ) : GameAction {

        init {

        }

        override fun equals(other: Any?): Boolean = other is EndTurn &&
                true

        override fun hashCode(): Int {
            var result = 0

            return result
        }

        override fun toString(): String = "EndTurn[]"
    }

    /**
     * 表达认输的意图。
     */
    class Concede(

    ) : GameAction {

        init {

        }

        override fun equals(other: Any?): Boolean = other is Concede &&
                true

        override fun hashCode(): Int {
            var result = 0

            return result
        }

        override fun toString(): String = "Concede[]"
    }
}
