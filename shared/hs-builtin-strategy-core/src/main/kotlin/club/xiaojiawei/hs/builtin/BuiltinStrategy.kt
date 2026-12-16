package club.xiaojiawei.hs.builtin

import club.xiaojiawei.hs.builtin.strategy.battlegrounds.BasicBattlegroundsStrategySession
import club.xiaojiawei.hs.builtin.strategy.battlegrounds.tavernBuffClassifier
import club.xiaojiawei.hs.builtin.strategy.constructed.BasicStrategySession
import club.xiaojiawei.hs.builtin.strategy.constructed.BoarWarlockStrategySession
import club.xiaojiawei.hs.builtin.strategy.constructed.LibramPaladinStrategySession
import club.xiaojiawei.hs.builtin.strategy.constructed.NzothRogueStrategySession
import club.xiaojiawei.hs.builtin.strategy.constructed.PirateWarriorStrategySession
import club.xiaojiawei.hs.builtin.strategy.constructed.SearchStrategySession
import club.xiaojiawei.hs.builtin.util.BuiltinPreferences
import club.xiaojiawei.hs.builtin.util.RadicalSettings
import club.xiaojiawei.hs.sdk.ConfigView
import club.xiaojiawei.hs.sdk.PluginLog
import club.xiaojiawei.hs.sdk.RunModeEnum
import club.xiaojiawei.hs.sdk.StrategyPlugin
import club.xiaojiawei.hs.sdk.plugin
import java.time.Clock

/**
 * 声明桌面和安卓共用的内置策略并校验插件配置。
 * @author 肖嘉威
 * @date 2026/11/26 12:43
 */
open class BuiltinStrategy : StrategyPlugin {
    final override fun definition() = plugin("builtin", "内置策略", "1.0.0") {
        author = "肖嘉威"
        description = "内置，提供简单的策略支持。"

        strategy("basic-battlegrounds", "基础酒馆") {
            session { context ->
                val services = context.services()
                BasicBattlegroundsStrategySession(context.log(), tavernBuffClassifier(services)) {
                    services.cards.battlegroundsMinionPool()?.keys
                }
            }
            description = "简单决策。"
            modes = setOf(RunModeEnum.BACON)
        }
        strategy("basic-constructed", "基础构筑") {
            session { context ->
                RadicalSettings.parse(context.configSnapshot).getOrThrow()
                BasicStrategySession(context.services().cards, spells = context.services().spells)
            }
            description = "简单决策。"
            modes = MODES
        }
//        strategy("mcts", "蒙特卡洛搜索") {
//            session { context ->
//                BuiltinPreferences.validate(context.configSnapshot)
//                SearchStrategySession(
//                    Clock.systemUTC(),
//                    context.rules(),
//                    context.services().simulation
//                )
//            }
//            description = "通过蒙特卡洛搜索评估可选动作并进行对局决策。"
//            modes = MODES
//        }
//        strategy("boar-warlock", "猪猪术") {
//            session { BoarWarlockStrategySession() }
//            description = "通过弃掉恩佐斯与恐龙统领、绵羊、野猪的亡语循环装备锯齿符文剑。"
//            modes = setOf(RunModeEnum.WILD, RunModeEnum.CASUAL, RunModeEnum.PRACTICE, RunModeEnum.FRIENDLY)
//            deck("猪猪术", BoarWarlockStrategySession.DECK_CODE)
//        }
        strategy("pirate-warrior", "海盗战") {
            session { PirateWarriorStrategySession() }
            description = "简单决策。"
            modes = setOf(RunModeEnum.WILD, RunModeEnum.CASUAL, RunModeEnum.PRACTICE, RunModeEnum.FRIENDLY)
            deck("海盗战", PirateWarriorStrategySession.DECK_CODE)
        }
//        strategy("libram-paladin", "圣契骑") {
//            session { LibramPaladinStrategySession() }
//            description = "通过圣契减费、莱妮莎双施法和寒刃勇士增益进行对局。"
//            modes = setOf(RunModeEnum.WILD, RunModeEnum.CASUAL, RunModeEnum.PRACTICE, RunModeEnum.FRIENDLY)
//            deck("圣契骑", LibramPaladinStrategySession.DECK_CODE)
//        }
//        strategy("nzoth-rogue", "恩佐斯猪贼") {
//            session { NzothRogueStrategySession() }
//            description = "使用恩佐斯猪贼卡组进行对局，可复制下方卡组代码导入游戏。"
//            modes = setOf(RunModeEnum.WILD, RunModeEnum.CASUAL, RunModeEnum.PRACTICE, RunModeEnum.FRIENDLY)
//            deck("恩佐斯猪贼", NzothRogueStrategySession.DECK_CODE)
//        }
    }

    override fun initialize(config: ConfigView, log: PluginLog) = validate(config)

    final override fun onConfigChanged(config: ConfigView) = validate(config)

    private fun validate(config: ConfigView) {
        val values = config.snapshot()
        RadicalSettings.parse(values).getOrThrow()
        BuiltinPreferences.validate(values)
    }

    private companion object {
        val MODES = setOf(
            RunModeEnum.STANDARD, RunModeEnum.WILD, RunModeEnum.CASUAL, RunModeEnum.TWIST,
            RunModeEnum.CLASSIC, RunModeEnum.PRACTICE, RunModeEnum.FRIENDLY
        )
    }
}
