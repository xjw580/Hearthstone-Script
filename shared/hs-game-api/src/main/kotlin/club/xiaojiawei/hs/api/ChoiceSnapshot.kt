package club.xiaojiawei.hs.api

/**
 * 归属于指定玩家的一次选择；恢复期间候选列表可以不完整。
 * 完成的选择须在数量限制内选取已提供候选；元数据不证明展示布局。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class ChoiceSnapshot(
    id: ChoiceId,
    playerId: PlayerId,
    sourceEntityId: EntityId?,
    offeredEntityIds: List<EntityId?>?,
    chosenEntityIds: List<EntityId?>?,
    minChoices: Int,
    maxChoices: Int,
    status: ChoiceStatusEnum?,
    metadata: ChoiceMetadata?
) {
    /**
     * 协议选择请求编号。
     */
    val id: ChoiceId = id
    /**
     * 选择请求所属玩家的协议编号。
     */
    val playerId: PlayerId = playerId
    /**
     * 触发选择的实体 ID；未提供时为 null。
     */
    val sourceEntityId: EntityId? = sourceEntityId
    /**
     * 按协议顺序排列的候选实体 ID。
     */
    val offeredEntityIds: List<EntityId> = ApiChecks.entityIds(offeredEntityIds, "offeredEntityIds")
    /**
     * 协议中已经选定的实体 ID。
     */
    val chosenEntityIds: List<EntityId> = ApiChecks.entityIds(chosenEntityIds, "chosenEntityIds")
    /**
     * 协议要求的最少选择数量。
     */
    val minChoices: Int = minChoices
    /**
     * 协议允许的最多选择数量。
     */
    val maxChoices: Int = maxChoices
    /**
     * 选择请求的观测状态。
     */
    val status: ChoiceStatusEnum = java.util.Objects.requireNonNull(status, "status")!!
    /**
     * 选择请求的原始协议元数据。
     */
    val metadata: ChoiceMetadata = java.util.Objects.requireNonNull(metadata, "metadata")!!

    init {
        ApiChecks.nonNegative(id, "id")
        ApiChecks.positive(playerId, "playerId")
        ApiChecks.optionalEntityId(sourceEntityId, "sourceEntityId")
        ApiChecks.nonNegative(minChoices, "minChoices")
        require(maxChoices >= minChoices) { "maxChoices must be at least minChoices" }
        require(this.chosenEntityIds.size <= maxChoices) { "chosenEntityIds exceeds maxChoices" }
        if (status == ChoiceStatusEnum.COMPLETED) {
            require(this.chosenEntityIds.size >= minChoices) { "completed choice does not meet minChoices" }
            require(this.offeredEntityIds.containsAll(this.chosenEntityIds)) { "completed choice includes an entity that was not offered" }
        }
    }

    /**
     * 根据元数据解析的选择类别。
     */
    val kind: ChoiceKindEnum
        get() = metadata.kind
    /**
     * 由玩家编号和选择编号组成的查询键。
     */
    val key: ChoiceKey
        get() = ChoiceKey(playerId, id)

    override fun equals(other: Any?): Boolean = other is ChoiceSnapshot &&
            java.util.Objects.equals(id, other.id) &&
            java.util.Objects.equals(playerId, other.playerId) &&
            java.util.Objects.equals(sourceEntityId, other.sourceEntityId) &&
            java.util.Objects.equals(offeredEntityIds, other.offeredEntityIds) &&
            java.util.Objects.equals(chosenEntityIds, other.chosenEntityIds) &&
            java.util.Objects.equals(minChoices, other.minChoices) &&
            java.util.Objects.equals(maxChoices, other.maxChoices) &&
            java.util.Objects.equals(status, other.status) &&
            java.util.Objects.equals(metadata, other.metadata)

    override fun hashCode(): Int {
        var result = 0
        result = 31 * result + java.util.Objects.hashCode(id)
        result = 31 * result + java.util.Objects.hashCode(playerId)
        result = 31 * result + java.util.Objects.hashCode(sourceEntityId)
        result = 31 * result + java.util.Objects.hashCode(offeredEntityIds)
        result = 31 * result + java.util.Objects.hashCode(chosenEntityIds)
        result = 31 * result + java.util.Objects.hashCode(minChoices)
        result = 31 * result + java.util.Objects.hashCode(maxChoices)
        result = 31 * result + java.util.Objects.hashCode(status)
        result = 31 * result + java.util.Objects.hashCode(metadata)
        return result
    }

    override fun toString(): String =
        "ChoiceSnapshot[id=$id, playerId=$playerId, sourceEntityId=$sourceEntityId, offeredEntityIds=$offeredEntityIds, chosenEntityIds=$chosenEntityIds, minChoices=$minChoices, maxChoices=$maxChoices, status=$status, metadata=$metadata]"
}
