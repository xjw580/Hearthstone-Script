package club.xiaojiawei.hs.runtime

import club.xiaojiawei.hs.sdk.Decision
import club.xiaojiawei.hs.sdk.DecisionContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 宿主签发的一次性决策，SDK 插件无法自行创建有效执行凭据。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class DecisionTicket internal constructor(
    internal val owner: StrategyRunner,
    internal val generation: Long,
    val context: DecisionContext,
    val decision: Decision,
    internal val sourceContext: DecisionContext = context,
    internal val surrender: SurrenderPolicy? = null,
) {
    internal val consumed = AtomicBoolean()
    fun context() = context
    fun decision() = decision
}
