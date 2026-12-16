package club.xiaojiawei.hs.sdk


/**
 * 外部插件包在加载类之前，须在 JAR 清单中声明相同的 SDK 要求。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class PluginDescriptor constructor(
    id: PluginId?,
    name: String?,
    version: String?,
    apiMajor: Int,
    minimumApiRevision: Int,
    /**
     * 插件作者的展示名称。
     */
    val author: String = "",
    /**
     * 插件用途的展示说明。
     */
    val description: String = ""
) {
    /**
     * 插件的稳定唯一标识。
     */
    val id: PluginId = SdkChecks.nonBlank(id, "id")
    /**
     * 插件展示名称。
     */
    val name: String = SdkChecks.nonBlank(name, "name")
    /**
     * 插件自身发布版本。
     */
    val version: String = SdkChecks.nonBlank(version, "version")
    /**
     * 插件要求的 SDK 主版本。
     */
    val apiMajor: Int = apiMajor
    /**
     * 插件要求的最低 SDK 修订号。
     */
    val minimumApiRevision: Int = minimumApiRevision


    /**
     * 四参数构造使用基线修订号 0。
     */
    constructor(id: PluginId?, name: String?, version: String?, apiMajor: Int) :
            this(id, name, version, apiMajor, BASELINE_API_REVISION)

    init {
        ApiVersion(apiMajor, minimumApiRevision)
    }

    /**
     * 将主版本和最低修订号组成插件要求的 SDK 契约版本。
     */
    fun requiredApi(): ApiVersion = ApiVersion(apiMajor, minimumApiRevision)

    companion object {
        /**
         * 当前 SDK 契约主版本。
         */
        const val CURRENT_API_MAJOR = 1
        /**
         * 插件未声明最低修订号时使用的基线。
         */
        const val BASELINE_API_REVISION = ApiVersion.BASELINE_API_REVISION
    }

    /**
     * 插件的稳定唯一标识。
     */
    fun id(): PluginId = id

    /**
     * 插件展示名称。
     */
    fun name(): String = name

    /**
     * 插件自身发布版本，与 SDK 契约版本独立。
     */
    fun version(): String = version

    /**
     * 插件要求的 SDK 主版本。
     */
    fun apiMajor(): Int = apiMajor

    /**
     * 插件要求的最低 SDK 修订号。
     */
    fun minimumApiRevision(): Int = minimumApiRevision

    override fun equals(other: Any?): Boolean = other is PluginDescriptor &&
            java.util.Objects.equals(id, other.id) &&
            java.util.Objects.equals(name, other.name) &&
            java.util.Objects.equals(version, other.version) &&
            author == other.author &&
            description == other.description &&
            java.util.Objects.equals(apiMajor, other.apiMajor) &&
            java.util.Objects.equals(minimumApiRevision, other.minimumApiRevision)

    override fun hashCode(): Int {
        var result = 0
        result = 31 * result + java.util.Objects.hashCode(id)
        result = 31 * result + java.util.Objects.hashCode(name)
        result = 31 * result + java.util.Objects.hashCode(version)
        result = 31 * result + java.util.Objects.hashCode(apiMajor)
        result = 31 * result + java.util.Objects.hashCode(minimumApiRevision)
        result = 31 * result + author.hashCode()
        result = 31 * result + description.hashCode()
        return result
    }

    override fun toString(): String =
        "PluginDescriptor[id=$id, name=$name, version=$version, apiMajor=$apiMajor, minimumApiRevision=$minimumApiRevision, author=$author, description=$description]"
}
