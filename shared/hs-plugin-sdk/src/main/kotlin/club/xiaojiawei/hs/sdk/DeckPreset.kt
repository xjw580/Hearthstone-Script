package club.xiaojiawei.hs.sdk


/**
 * 建议卡组信息；宿主不能仅凭卡组代码声称已选中该卡组。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class DeckPreset(
    name: String?,
    deckCode: String?
) {
    /**
     * 推荐卡组的展示名称。
     */
    val name: String = SdkChecks.nonBlank(name, "deck name")
    /**
     * 可用于导入炉石卡组的代码。
     */
    val deckCode: String = SdkChecks.nonBlank(deckCode, "deck code")


    /**
     * 推荐卡组的展示名称。
     */
    fun name(): String = name

    /**
     * 可用于导入炉石卡组的代码。
     */
    fun deckCode(): String = deckCode

    override fun equals(other: Any?): Boolean = other is DeckPreset &&
            java.util.Objects.equals(name, other.name) &&
            java.util.Objects.equals(deckCode, other.deckCode)

    override fun hashCode(): Int {
        var result = 0
        result = 31 * result + java.util.Objects.hashCode(name)
        result = 31 * result + java.util.Objects.hashCode(deckCode)
        return result
    }

    override fun toString(): String = "DeckPreset[name=$name, deckCode=$deckCode]"
}
