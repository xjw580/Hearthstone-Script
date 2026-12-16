package club.xiaojiawei.hs.sdk

import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.sdk.cards.*

/**
 * 宿主未安装模拟引擎时，明确报告服务不可用。
 * @author 肖嘉威
 * @date 2026/10/25
 */
internal object MissingSimulationService : SimulationService {
    override fun importSnapshot(observation: GameSnapshot, rules: RuleSet): SimulationImportResult =
        SimulationImportResult.Unsupported(SimulationIssue("SIMULATION_SERVICE_UNAVAILABLE", "宿主未提供卡牌模拟服务"))

    override fun create(state: SimulationState, rules: RuleSet, options: SimulationOptions): SimulationSession =
        throw UnsupportedOperationException("宿主未提供卡牌模拟服务")
}
