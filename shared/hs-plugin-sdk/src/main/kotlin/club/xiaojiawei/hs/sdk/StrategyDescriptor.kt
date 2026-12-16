package club.xiaojiawei.hs.sdk


/**
 * 不可变策略选择元数据；模式集合为空时不启用自动大厅导航。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class StrategyDescriptor constructor(
    id: StrategyId?,
    displayName: String?,
    supportedModes: Set<RunModeEnum?>?,
    decks: List<DeckPreset?>?,
    /**
     * 供用户了解策略用途的说明。
     */
    val description: String = ""
) {
    /**
     * 插件内稳定且唯一的策略标识。
     */
    val id: StrategyId = SdkChecks.nonBlank(id, "strategy id")
    /**
     * 策略选择界面显示的名称。
     */
    val displayName: String = SdkChecks.nonBlank(displayName, "strategy display name")
    /**
     * 允许自动大厅导航的模式；空集合表示不自动导航。
     */
    val supportedModes: Set<RunModeEnum> = SdkChecks.immutableSet(supportedModes)
    /**
     * 按声明顺序排列的推荐卡组。
     */
    val decks: List<DeckPreset> = SdkChecks.immutableList(decks)


    /**
     * 插件内稳定且唯一的策略标识。
     */
    fun id(): StrategyId = id

    /**
     * 策略选择界面显示的名称。
     */
    fun displayName(): String = displayName

    /**
     * 允许自动大厅导航的模式；空集合表示不自动导航。
     */
    fun supportedModes(): Set<RunModeEnum> = supportedModes

    /**
     * 策略推荐的卡组列表，按声明顺序排列。
     */
    fun decks(): List<DeckPreset> = decks

    /**
     * 供用户了解策略用途的说明。
     */
    fun description(): String = description

    override fun equals(other: Any?): Boolean = other is StrategyDescriptor &&
            java.util.Objects.equals(id, other.id) &&
            java.util.Objects.equals(displayName, other.displayName) &&
            java.util.Objects.equals(supportedModes, other.supportedModes) &&
            java.util.Objects.equals(decks, other.decks) && description == other.description

    override fun hashCode(): Int {
        var result = 0
        result = 31 * result + java.util.Objects.hashCode(id)
        result = 31 * result + java.util.Objects.hashCode(displayName)
        result = 31 * result + java.util.Objects.hashCode(supportedModes)
        result = 31 * result + java.util.Objects.hashCode(decks)
        result = 31 * result + description.hashCode()
        return result
    }

    override fun toString(): String =
        "StrategyDescriptor[id=$id, displayName=$displayName, supportedModes=$supportedModes, decks=$decks, description=$description]"
}
