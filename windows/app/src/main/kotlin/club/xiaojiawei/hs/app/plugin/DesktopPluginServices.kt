package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.app.catalog.CardCatalog
import club.xiaojiawei.hs.generator.CardRuleGenerator
import club.xiaojiawei.hs.runtime.HostPluginLog
import club.xiaojiawei.hs.sdk.CardDefinition
import club.xiaojiawei.hs.sdk.HostServices
import club.xiaojiawei.hs.sdk.PluginLog
import club.xiaojiawei.hs.sdk.SpellClassification
import club.xiaojiawei.hs.simulation.resolution.DefaultSimulationService
import java.util.concurrent.ConcurrentHashMap

/**
 * 插件宿主的卡牌查询、日志和模拟服务。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class DesktopPluginServices(
    catalog: () -> CardCatalog = CardCatalog.Companion::default,
    private val logger: (String) -> PluginLog = ::HostPluginLog,
    private val spells: SpellClassification = object : SpellClassification {
        override fun classify(cardId: String) = CardRuleGenerator().classifySpell(catalog().path, cardId)
        override fun isBattlegroundsMinionBuff(card: CardDefinition) = CardRuleGenerator.isBattlegroundsMinionBuff(card)
    },
) {
    private val cards = CardCatalog.definitions(catalog)

    private val plugins = ConcurrentHashMap<String, HostServices>()

    fun forPlugin(pluginId: String): HostServices {
        require(pluginId.matches(Regex("[a-zA-Z0-9][a-zA-Z0-9._-]{0,127}"))) { "插件标识无效" }
        return plugins.computeIfAbsent(pluginId) { owner ->
            HostServices(
                logger(owner),
                cards, DefaultSimulationService(), spells, CardRuleGenerator::isTargetedHeroPowerStatBuff
            )
        }
    }

}
