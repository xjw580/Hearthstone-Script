package club.xiaojiawei.hs.log

/**
 * 实体零表示协议中缺省的目标，未解析名称保留给状态重建器。
 * @author 肖嘉威
 * @date 2026/10/24
 */
data class EntityReference(val entityId: Int?, val name: String, val raw: String) {
    init {
        require(entityId == null || entityId >= 0) { "entityId must be nonnegative" }
    }
    fun entityId() = entityId
    fun name() = name
    fun raw() = raw
}
