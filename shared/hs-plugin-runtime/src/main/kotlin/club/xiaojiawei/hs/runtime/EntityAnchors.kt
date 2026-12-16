package club.xiaojiawei.hs.runtime

/**
 * 对局实体在布局模型和视觉模板中的锚点。
 * @author 肖嘉威
 * @date 2026/12/13 00:03
 */
object EntityAnchors {
    val myHero = PageControlRef("match.friendly_hero")
    val rivalHero = PageControlRef("match.rival_hero")
    val myPower = PageControlRef("match.friendly_hero_power")
    val primaryPower = PageControlRef("battlegrounds.primary_power")
    val additionalPower = PageControlRef("battlegrounds.additional_power")
    val lesserTrinket = PageControlRef("battlegrounds.lesser_trinket")
    val greaterTrinket = PageControlRef("battlegrounds.greater_trinket")
    val refresh = PageControlRef("battlegrounds.refresh")
    val freeze = PageControlRef("battlegrounds.freeze")
    val upgrade = PageControlRef("battlegrounds.upgrade")
    val darkGift = PageControlRef("battlegrounds.dark_gift")
}
