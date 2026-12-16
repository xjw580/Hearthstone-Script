package club.xiaojiawei.hs.sdk


/**
 * SDK 契约版本，与插件发布版本和 Maven 版本独立。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class ApiVersion(
    major: Int,
    revision: Int
) {
    /**
     * SDK 契约主版本；不同主版本互不兼容。
     */
    val major: Int = major
    /**
     * 同一主版本下的契约修订号。
     */
    val revision: Int = revision


    init {
        require(major > 0) { "API major must be positive" }
        require(revision >= BASELINE_API_REVISION) { "API revision must be non-negative" }
    }

    /**
     * 检查当前版本是否支持 required；要求主版本相同且当前修订号不小于所需修订号。
     */
    fun supports(required: ApiVersion?): Boolean {
        val version = java.util.Objects.requireNonNull(required, "required")!!
        return major == version.major && revision >= version.revision
    }

    override fun toString(): String = "$major.$revision"

    companion object {
        /**
         * 未指定最低修订号时使用的基线修订号。
         */
        const val BASELINE_API_REVISION = 0

        /**
         * 当前 SDK 契约版本。
         */
        val CURRENT = ApiVersion(PluginDescriptor.CURRENT_API_MAJOR, BASELINE_API_REVISION)
    }

    /**
     * SDK 契约主版本；不同主版本互不兼容。
     */
    fun major(): Int = major

    /**
     * 同一主版本下的契约修订号。
     */
    fun revision(): Int = revision

    override fun equals(other: Any?): Boolean = other is ApiVersion &&
            java.util.Objects.equals(major, other.major) &&
            java.util.Objects.equals(revision, other.revision)

    override fun hashCode(): Int {
        var result = 0
        result = 31 * result + java.util.Objects.hashCode(major)
        result = 31 * result + java.util.Objects.hashCode(revision)
        return result
    }

}
