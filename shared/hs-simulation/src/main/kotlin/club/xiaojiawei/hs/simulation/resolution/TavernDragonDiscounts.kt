package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.api.CardTypeEnum
import club.xiaojiawei.hs.api.EntitySnapshot
import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.api.ZoneEnum
import club.xiaojiawei.hs.sdk.cards.*

/**
 * 招募阶段战吼购买折扣的附魔、剩余次数与商品价格
 * @author 肖嘉威
 * @date 2026/12/2 18:07
 */
internal object TavernDragonDiscounts {
    private const val tracker = "BG37_009e"
    private const val amount = "TAG_SCRIPT_DATA_NUM_1"
    private const val uses = "BACON_BATTLECRY_DISCOUNT_USES"

    fun isTracker(entity: EntitySnapshot, snapshot: GameSnapshot, owner: Int): Boolean {
        if (entity.cardId != tracker || entity.cardType != CardTypeEnum.ENCHANTMENT || entity.zone != ZoneEnum.PLAY ||
            entity.controllerId != owner) return false
        val attached = snapshot.entities[entity.attachedEntityId] ?: return false
        return attached.id == snapshot.player(owner).entity?.id || attached.controllerId == owner && attached.cardType == CardTypeEnum.HERO
    }

    fun importedTags(entity: EntitySnapshot, rules: RuleSet): Map<String, String> {
        if (entity.cardId != tracker) return emptyMap()
        val observed = entity.tags[amount] ?: entity.tags["2"]
        val printed = rules["BG37_009"]?.baseTags?.get(amount)
        return (observed ?: printed)?.let { mapOf(amount to it) }.orEmpty()
    }

    fun grant(machine: ResolutionMachine, context: AbilityContext, discount: Int, count: Int) {
        val work = machine.work
        val recruit = work.recruit?.takeIf { it.playerId == context.controllerId } ?: throw UnsupportedMechanic("购买折扣需要己方招募回合")
        if (discount < 0) throw UnsupportedMechanic("购买折扣不能为负数")
        val ref = work.newReference()
        val definition = machine.rules[tracker] ?: throw UnsupportedMechanic("缺少战吼折扣附魔")
        val player = requireNotNull(work.freeze().player(recruit.playerId))
        val tags = definition.baseTags + mapOf("CARDTYPE" to "ENCHANTMENT", "ZONE" to "PLAY", "ZONE_POSITION" to "0",
            "CONTROLLER" to recruit.playerId.toString(), "ATTACHED" to recruit.actionId(player.ref).toString(),
            "CREATOR" to recruit.actionId(context.source).toString(), amount to discount.toString(), uses to count.toString())
        work.replace(SimEntity(ref, tracker, tags, work.instantiate(ref, definition.abilities)))
    }

    fun purchase(machine: ResolutionMachine, button: SimEntityRef) {
        val work = machine.work
        val recruit = requireNotNull(work.recruit)
        val sources = work.auraContributions.filter { it.target == button }.map { it.source }.distinct()
        for (ref in sources) {
            val card = work.entity(ref)
            if (card.cardId != tracker) continue
            val creator = card.number("CREATOR")?.let { work.entities[recruit.reference(it)] }
            val remaining = card.number(uses) ?: if (creator?.cardId == "BG37_009") 1 else
                machine.currentEffectInformation("tavern:battlecry-discount-uses:$ref", "需要此次购买前该战吼折扣还可使用的次数（1 或 2）")
                    .toIntOrNull()?.takeIf { it in 1..2 } ?: throw UnsupportedMechanic("战吼购买折扣的剩余次数无效")
            work.set(ref, uses, remaining - 1)
            if (remaining == 1) work.set(ref, "ZONE", "GRAVEYARD")
        }
    }
}
