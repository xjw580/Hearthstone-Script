package club.xiaojiawei.hs.log

import club.xiaojiawei.hs.log.ProtocolEvent.*

/**
 * 完整客户端对象树只证明预期行集合，不能代替这些行已经到达日志的证据。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class OptionsManifest(val packetId: Long, options: List<Option>) {
    val options: List<Option> = java.util.List.copyOf(options)
    init {
        require(packetId >= 0) { "negative options packet id" }
        var rows = 0
        this.options.forEachIndexed { index, option ->
            require(option.index == index) { "noncontiguous option index" }
            require(option.type in OPTION_TYPES) { "unknown manifest option type" }
            validateValue(option.entity, option.error, option.errorParam)
            validateKeyword(option.powerKeyword)
            rows += 1 + validateTargets(option.targets)
            option.subOptions.forEachIndexed { subIndex, sub ->
                require(sub.index == subIndex) { "noncontiguous sub-option index" }
                validateValue(sub.entity, sub.error, sub.errorParam)
                validateKeyword(sub.powerKeyword)
                rows += 1 + validateTargets(sub.targets)
                requireRowLimit(rows)
            }
            requireRowLimit(rows)
        }
    }
    fun packetId() = packetId
    fun options() = options
    override fun equals(other: Any?) = other is OptionsManifest && packetId == other.packetId && options == other.options
    override fun hashCode() = java.util.Objects.hash(packetId, options)
    override fun toString() = "OptionsManifest(packetId=$packetId, options=$options)"
    companion object {
        private const val MAX_ROWS = 16_384
        private val OPTION_TYPES = setOf("PASS", "END_TURN", "POWER")
        private fun requireRowLimit(rows: Int) {
            require(rows <= MAX_ROWS) { "options manifest exceeds row limit" }
        }
        private fun validateTargets(targets: List<OptionTarget>): Int {
            requireRowLimit(targets.size)
            targets.forEachIndexed { index, target ->
                require(target.index == index) { "noncontiguous target index" }
                validateValue(target.entity, target.error, target.errorParam)
            }
            return targets.size
        }
        private fun validateKeyword(keyword: Int?) {
            require(keyword != null && keyword >= 0) { "manifest PowerKeyword must be explicitly known and nonnegative" }
        }
        private fun validateValue(entity: EntityReference?, error: String?, param: String?) {
            val entityId = entity?.entityId
            require(entity == null || (entityId != null && entityId > 0)) {
                "manifest entity id must be resolved and positive; use null for absence"
            }
            require(error != null && error.isNotBlank() && error.none { it.isWhitespace() }) {
                "manifest error must be nonblank and contain no whitespace"
            }
            java.util.Objects.requireNonNull(param, "errorParam")
            if (param!!.isNotEmpty()) param.toInt()
        }
    }
}
