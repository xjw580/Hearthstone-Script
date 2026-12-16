package club.xiaojiawei.hs.app.injection

/**
 * 游戏注入能力及其依赖
 * @author 肖嘉威
 * @date 2026/11/11 16:08
 */
enum class InjectionFeatureEnum(vararg dependencies: InjectionFeatureEnum) {
    CONNECTION,
    MOUSE_HOOK(CONNECTION),
    LIMIT_MOUSE_RANGE(CONNECTION),
    LOG_HOOK(CONNECTION),
    PRESENT_DRAW(CONNECTION),
    MOUSE_TRACK(PRESENT_DRAW),
    CAPTURE(CONNECTION);

    /**
     * 包含自身及前置能力，前置能力排在自身之前。
     */
    val requiredFeatures: Set<InjectionFeatureEnum> = buildSet {
        dependencies.forEach { addAll(it.requiredFeatures) }
        add(this@InjectionFeatureEnum)
    }
}
