package club.xiaojiawei.hs.template.strategy

import club.xiaojiawei.hs.sdk.cards.*
import club.xiaojiawei.hs.api.CardTypeEnum

/**
 * 演示同一张卡同时具有指向战吼和非指向亡语；示例编号不会匹配真实卡牌。
 * @author 肖嘉威
 * @date 2026/10/25
 */
object ExampleCardRules {
    val RULES = ruleSet("example-abilities-v1") {
        card("EXAMPLE_BATTLECRY_DEATHRATTLE") {
            base(CardTypeEnum.MINION, cost = 2, attack = 2, health = 3)
            baseTag("BATTLECRY", "1")
            baseTag("DEATHRATTLE", "1")
            battlecry("targeted-damage") {
                val victim = target(candidates = EntitySelector.Characters(), optionalWhenNoCandidates = true)
                effect { damage(victim, 2) }
            }
            deathrattle("friendly-healing") {
                effect { heal(EntitySelector.Hero(SideEnum.FRIENDLY), 3) }
            }
        }
    }
}
