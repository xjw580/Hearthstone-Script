package club.xiaojiawei.hs.runtime

import club.xiaojiawei.hs.sdk.InteractionKindEnum

/**
 * 宿主按需观察来源就绪的订阅入口
 * @author 肖嘉威
 * @date 2026/10/28 21:24
 */
fun interface InteractionObserver {
    fun watch(entityId: Int, interaction: InteractionKindEnum): InteractionWatch

    companion object {
        val UNAVAILABLE = InteractionObserver { _, _ -> InteractionWatch.Unavailable("宿主未提供交互视觉观察能力") }
    }
}

/**
 * 来源视觉订阅结果
 * @author 肖嘉威
 * @date 2026/10/28 21:24
 */
sealed interface InteractionWatch {
    data class Watching(val subscription: AutoCloseable) : InteractionWatch
    data class Unavailable(val reason: String) : InteractionWatch
}
