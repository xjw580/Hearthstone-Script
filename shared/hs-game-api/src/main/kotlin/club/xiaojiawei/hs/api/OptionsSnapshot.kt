package club.xiaojiawei.hs.api

/**
 * 已观测的客户端选项包；合法性证据不代表界面就绪或执行成功。
 * 索引表示协议列表槽位；隐藏字段 powerKeyword 为空表示未知，零表示普通能力。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class OptionsSnapshot(
    availability: AvailabilityEnum?,
    packetId: OptionsPacketId,
    version: StateVersion?,
    options: List<Option?>?
) {
    /**
     * 选项包的可用状态。
     */
    val availability: AvailabilityEnum = java.util.Objects.requireNonNull(availability, "availability")!!
    /**
     * 协议选项包编号；不可用时为 -1。
     */
    val packetId: OptionsPacketId = packetId
    /**
     * 选项包关联的观测版本；未提供时为 null。
     */
    val version: StateVersion? = version
    /**
     * 按协议顺序保存的选项。
     */
    val options: List<Option> = ApiChecks.immutableList(options)

    init {
        require(packetId >= -1) { "packetId must be nonnegative or absent (-1)" }
        require(availability != AvailabilityEnum.AVAILABLE || packetId >= 0 && version != null) { "Available options need a packet id and evidence version" }
        unique(this.options.map { it.index })
    }

    /**
     * 客户端选项包的观测和可用状态。
     */
    enum class AvailabilityEnum { UNAVAILABLE, PENDING, AVAILABLE, STALE }
    /**
     * 客户端选项中的目标及其协议错误信息。
     */
    class Target(
        index: Int,
        entityId: EntityId?,
        rawEntity: String?,
        error: String?,
        errorParam: String?
    ) {
        /**
         * 选项在所属协议列表中的索引。
         */
        val index: Int = index
        /**
         * 解析出的实体 ID；无法解析时为 null。
         */
        val entityId: EntityId? = entityId
        /**
         * 协议中的原始实体描述。
         */
        val rawEntity: String = java.util.Objects.requireNonNull(rawEntity, "rawEntity")!!
        /**
         * 客户端提供的错误标识。
         */
        val error: String = java.util.Objects.requireNonNull(error, "error")!!
        /**
         * 客户端提供的错误参数。
         */
        val errorParam: String = java.util.Objects.requireNonNull(errorParam, "errorParam")!!

        init {
            check(index, entityId, this.rawEntity, this.error, this.errorParam)
        }

        override fun equals(other: Any?): Boolean = other is Target &&
                java.util.Objects.equals(index, other.index) &&
                java.util.Objects.equals(entityId, other.entityId) &&
                java.util.Objects.equals(rawEntity, other.rawEntity) &&
                java.util.Objects.equals(error, other.error) &&
                java.util.Objects.equals(errorParam, other.errorParam)

        override fun hashCode(): Int {
            var result = 0
            result = 31 * result + java.util.Objects.hashCode(index)
            result = 31 * result + java.util.Objects.hashCode(entityId)
            result = 31 * result + java.util.Objects.hashCode(rawEntity)
            result = 31 * result + java.util.Objects.hashCode(error)
            result = 31 * result + java.util.Objects.hashCode(errorParam)
            return result
        }

        override fun toString(): String =
            "Target[index=$index, entityId=$entityId, rawEntity=$rawEntity, error=$error, errorParam=$errorParam]"
    }

    /**
     * 客户端选项中的分支及其目标。
     */
    class SubOption(
        index: Int,
        entityId: EntityId?,
        rawEntity: String?,
        error: String?,
        errorParam: String?,
        targets: List<Target?>?,
        powerKeyword: Int?
    ) {
        /**
         * 选项在所属协议列表中的索引。
         */
        val index: Int = index
        /**
         * 解析出的实体 ID；无法解析时为 null。
         */
        val entityId: EntityId? = entityId
        /**
         * 协议中的原始实体描述。
         */
        val rawEntity: String = java.util.Objects.requireNonNull(rawEntity, "rawEntity")!!
        /**
         * 客户端提供的错误标识。
         */
        val error: String = java.util.Objects.requireNonNull(error, "error")!!
        /**
         * 客户端提供的错误参数。
         */
        val errorParam: String = java.util.Objects.requireNonNull(errorParam, "errorParam")!!
        /**
         * 此选项关联的目标列表。
         */
        val targets: List<Target> = ApiChecks.immutableList(targets)
        /**
         * 协议中的能力关键字；未提供时为 null。
         */
        val powerKeyword: Int? = powerKeyword

        init {
            check(index, entityId, this.rawEntity, this.error, this.errorParam)
            checkKeyword(powerKeyword)
            unique(this.targets.map { it.index })
        }

        constructor(
            index: Int,
            entityId: EntityId?,
            rawEntity: String?,
            error: String?,
            errorParam: String?,
            targets: List<Target?>?
        ) :
                this(index, entityId, rawEntity, error, errorParam, targets, null)

        override fun equals(other: Any?): Boolean = other is SubOption &&
                java.util.Objects.equals(index, other.index) &&
                java.util.Objects.equals(entityId, other.entityId) &&
                java.util.Objects.equals(rawEntity, other.rawEntity) &&
                java.util.Objects.equals(error, other.error) &&
                java.util.Objects.equals(errorParam, other.errorParam) &&
                java.util.Objects.equals(targets, other.targets) &&
                java.util.Objects.equals(powerKeyword, other.powerKeyword)

        override fun hashCode(): Int {
            var result = 0
            result = 31 * result + java.util.Objects.hashCode(index)
            result = 31 * result + java.util.Objects.hashCode(entityId)
            result = 31 * result + java.util.Objects.hashCode(rawEntity)
            result = 31 * result + java.util.Objects.hashCode(error)
            result = 31 * result + java.util.Objects.hashCode(errorParam)
            result = 31 * result + java.util.Objects.hashCode(targets)
            result = 31 * result + java.util.Objects.hashCode(powerKeyword)
            return result
        }

        override fun toString(): String =
            "SubOption[index=$index, entityId=$entityId, rawEntity=$rawEntity, error=$error, errorParam=$errorParam, targets=$targets, powerKeyword=$powerKeyword]"
    }

    /**
     * 客户端提供的一项操作及其分支和目标。
     */
    class Option(
        index: Int,
        type: String?,
        entityId: EntityId?,
        rawEntity: String?,
        error: String?,
        errorParam: String?,
        targets: List<Target?>?,
        subOptions: List<SubOption?>?,
        powerKeyword: Int?
    ) {
        /**
         * 选项在所属协议列表中的索引。
         */
        val index: Int = index
        /**
         * 协议中的选项类型。
         */
        val type: String = java.util.Objects.requireNonNull(type, "type")!!
        /**
         * 解析出的实体 ID；无法解析时为 null。
         */
        val entityId: EntityId? = entityId
        /**
         * 协议中的原始实体描述。
         */
        val rawEntity: String = java.util.Objects.requireNonNull(rawEntity, "rawEntity")!!
        /**
         * 客户端提供的错误标识。
         */
        val error: String = java.util.Objects.requireNonNull(error, "error")!!
        /**
         * 客户端提供的错误参数。
         */
        val errorParam: String = java.util.Objects.requireNonNull(errorParam, "errorParam")!!
        /**
         * 此选项关联的目标列表。
         */
        val targets: List<Target> = ApiChecks.immutableList(targets)
        /**
         * 此选项关联的子选项列表。
         */
        val subOptions: List<SubOption> = ApiChecks.immutableList(subOptions)
        /**
         * 协议中的能力关键字；未提供时为 null。
         */
        val powerKeyword: Int? = powerKeyword

        init {
            check(index, entityId, this.rawEntity, this.error, this.errorParam)
            checkKeyword(powerKeyword)
            unique(this.targets.map { it.index })
            unique(this.subOptions.map { it.index })
        }

        constructor(
            index: Int, type: String?, entityId: EntityId?, rawEntity: String?, error: String?, errorParam: String?,
            targets: List<Target?>?, subOptions: List<SubOption?>?
        ) :
                this(index, type, entityId, rawEntity, error, errorParam, targets, subOptions, null)

        override fun equals(other: Any?): Boolean = other is Option &&
                java.util.Objects.equals(index, other.index) &&
                java.util.Objects.equals(type, other.type) &&
                java.util.Objects.equals(entityId, other.entityId) &&
                java.util.Objects.equals(rawEntity, other.rawEntity) &&
                java.util.Objects.equals(error, other.error) &&
                java.util.Objects.equals(errorParam, other.errorParam) &&
                java.util.Objects.equals(targets, other.targets) &&
                java.util.Objects.equals(subOptions, other.subOptions) &&
                java.util.Objects.equals(powerKeyword, other.powerKeyword)

        override fun hashCode(): Int {
            var result = 0
            result = 31 * result + java.util.Objects.hashCode(index)
            result = 31 * result + java.util.Objects.hashCode(type)
            result = 31 * result + java.util.Objects.hashCode(entityId)
            result = 31 * result + java.util.Objects.hashCode(rawEntity)
            result = 31 * result + java.util.Objects.hashCode(error)
            result = 31 * result + java.util.Objects.hashCode(errorParam)
            result = 31 * result + java.util.Objects.hashCode(targets)
            result = 31 * result + java.util.Objects.hashCode(subOptions)
            result = 31 * result + java.util.Objects.hashCode(powerKeyword)
            return result
        }

        override fun toString(): String =
            "Option[index=$index, type=$type, entityId=$entityId, rawEntity=$rawEntity, error=$error, errorParam=$errorParam, targets=$targets, subOptions=$subOptions, powerKeyword=$powerKeyword]"
    }

    companion object {
        /**
         * 创建未取得客户端选项包的快照。
         */
        fun unavailable(): OptionsSnapshot = OptionsSnapshot(AvailabilityEnum.UNAVAILABLE, -1, null, emptyList())
        private fun check(index: Int, entityId: EntityId?, rawEntity: String, error: String, errorParam: String) {
            ApiChecks.nonNegative(index, "index")
            ApiChecks.optionalEntityId(entityId, "entityId")
        }

        private fun unique(indices: List<Int>) {
            require(indices.distinct().size == indices.size) { "Duplicate option index" }
        }

        private fun checkKeyword(keyword: Int?) {
            require(keyword == null || keyword >= 0) { "powerKeyword must be nonnegative or unknown" }
        }
    }

    override fun equals(other: Any?): Boolean = other is OptionsSnapshot &&
            java.util.Objects.equals(availability, other.availability) &&
            java.util.Objects.equals(packetId, other.packetId) &&
            java.util.Objects.equals(version, other.version) &&
            java.util.Objects.equals(options, other.options)

    override fun hashCode(): Int {
        var result = 0
        result = 31 * result + java.util.Objects.hashCode(availability)
        result = 31 * result + java.util.Objects.hashCode(packetId)
        result = 31 * result + java.util.Objects.hashCode(version)
        result = 31 * result + java.util.Objects.hashCode(options)
        return result
    }

    override fun toString(): String =
        "OptionsSnapshot[availability=$availability, packetId=$packetId, version=$version, options=$options]"
}
