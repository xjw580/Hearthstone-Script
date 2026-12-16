package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.api.CardTypeEnum
import club.xiaojiawei.hs.api.EntitySnapshot
import club.xiaojiawei.hs.api.ZoneEnum
import club.xiaojiawei.hs.sdk.cards.CardRuleDefinition
import club.xiaojiawei.hs.sdk.cards.RuleSet
import club.xiaojiawei.hs.sdk.cards.SimEntity
import club.xiaojiawei.hs.sdk.cards.SimEntityRef

/**
 * 酒馆鲜血宝石的整局攻血加成
 * @author 肖嘉威
 * @date 2026/11/22 04:40
 */
internal object TavernBloodGems {
    const val gemId = "BG20_GEM"
    private const val trackerId = "BG26_159pe"
    private val gems = setOf("BG20_GEM", "BG20_GEM_DivineShield", "BG20_GEM_Reborn", "BG20_GEM_Taunt")
    private data class Stat(val bonus: String, val bonusId: String, val slot: String, val slotId: String)
    private val attack = Stat("BACON_BLOODGEMBUFFATKVALUE", "1844", "TAG_SCRIPT_DATA_NUM_1", "2")
    private val health = Stat("BACON_BLOODGEMBUFFHEALTHVALUE", "2827", "TAG_SCRIPT_DATA_NUM_2", "3")
    private val stats = listOf(attack, health)

    fun isGem(cardId: String?) = cardId in gems

    fun gemDbfId(rules: RuleSet): Int? = rules.find(gemId)?.baseTags?.get("DBF_ID")?.toInt()

    fun tavernSpellDbfId(card: SimEntity, rules: RuleSet): Int? {
        if (card.cardId == gemId && (card.tags["SPELL_SCHOOL"] == "9" || card.tags["SPELL_SCHOOL"] == "TAVERN"))
            return gemDbfId(rules) ?: throw UnsupportedMechanic("视为酒馆法术的鲜血宝石需要卡库编号")
        return rules.find(card.cardId)?.tavernSpellDbfId
    }

    fun importedSchool(card: EntitySnapshot, creator: EntitySnapshot?): Map<String, String> {
        if (card.cardId != gemId) return emptyMap()
        val school = card.tags["SPELL_SCHOOL"] ?: card.tags["1635"]
        if (school == "9" || school == "TAVERN" || card.cardType == CardTypeEnum.BATTLEGROUND_SPELL ||
            creator?.cardId?.removeSuffix("_G") == "BG34_PreMadeChamp_076")
            return mapOf("SPELL_SCHOOL" to "9")
        return emptyMap()
    }

    fun tracker(entities: Collection<EntitySnapshot>, player: EntitySnapshot): EntitySnapshot? = entities.singleOrNull {
        it.cardId == trackerId && it.cardType == CardTypeEnum.ENCHANTMENT && it.zone == ZoneEnum.PLAY &&
                it.controllerId == player.intTag("PLAYER_ID") && it.attachedEntityId == player.id
    }

    fun importedBonuses(player: EntitySnapshot, tracker: EntitySnapshot?): Map<String, String> = buildMap {
        for (stat in stats) {
            val direct = player.tags[stat.bonus] ?: player.tags[stat.bonusId]
            val attached = tracker?.tags?.get(stat.slot) ?: tracker?.tags?.get(stat.slotId)
            val amount = listOfNotNull(direct?.toIntOrNull(), attached?.toIntOrNull()).maxOrNull()
            if (amount != null) put(stat.bonus, amount.toString())
            else if (tracker == null && direct == null) put(stat.bonus, "0")
        }
    }

    fun importedStats(observed: EntitySnapshot, card: CardRuleDefinition, bonuses: Map<String, String>): Map<String, String> = buildMap {
        for (stat in stats) {
            val current = observed.tags[stat.slot] ?: observed.tags[stat.slotId]
            if (current != null) put(stat.slot, current)
            else {
                val base = card.baseTags[stat.slot]?.toIntOrNull() ?: continue
                val extra = bonuses[stat.bonus]?.toIntOrNull() ?: continue
                put(stat.slot, Math.addExact(base, extra).toString())
            }
        }
    }

    fun generatedStats(machine: ResolutionMachine, player: SimEntity, card: CardRuleDefinition): Map<String, String> =
        stats.associate { stat ->
            val base = card.baseTags[stat.slot]?.toIntOrNull() ?: throw UnsupportedMechanic("鲜血宝石缺少基础属性：${stat.slot}")
            stat.slot to Math.addExact(base, bonus(machine, player, stat)).toString()
        }

    private fun tracker(machine: ResolutionMachine, player: SimEntity): SimEntity? {
        val owner = machine.number(player.ref, "PLAYER_ID")
        val playerEntityId = machine.work.recruit?.actionId(player.ref)?.toLong() ?: when (val ref = player.ref) {
            is SimEntityRef.Observed -> ref.entityId.toLong()
            is SimEntityRef.Generated -> ref.id
        }
        return machine.work.zone(owner, "PLAY").singleOrNull { it.cardId == trackerId &&
                it.tags["CARDTYPE"] == "ENCHANTMENT" && it.tags["ATTACHED"]?.toLongOrNull() == playerEntityId }
    }

    private fun bonus(machine: ResolutionMachine, player: SimEntity, stat: Stat): Int {
        if (stat.bonus in player.tags) return machine.number(player.ref, stat.bonus)
        if (stat.bonusId in player.tags) return machine.number(player.ref, stat.bonusId)
        val tracker = tracker(machine, player) ?: return 0
        return tracker.number(stat.slotId) ?: machine.number(tracker.ref, stat.slot)
    }

    fun modifiers(machine: ResolutionMachine, player: SimEntity): Map<String, Int> =
        mapOf("ATK" to Math.incrementExact(bonus(machine, player, attack)),
            "HEALTH" to Math.incrementExact(bonus(machine, player, health)))

    fun increase(machine: ResolutionMachine, playerId: Int, attackBonus: Int, healthBonus: Int) {
        val work = machine.work
        if (!work.isTavernPlayer(playerId) || attackBonus < 0 || healthBonus < 0)
            throw UnsupportedMechanic("鲜血宝石需要酒馆玩家与非负加成")
        val player = work.freeze().player(playerId) ?: throw RequiredInformation("player:$playerId", "缺少酒馆玩家")
        val tracker = tracker(machine, player)
        val hand = work.zone(playerId, "HAND").filter { isGem(it.cardId) }
        for ((stat, amount) in listOf(attack to attackBonus, health to healthBonus)) {
            if (amount == 0) continue
            val total = Math.addExact(bonus(machine, player, stat), amount)
            work.set(player.ref, stat.bonus, total)
            if (stat.bonusId in player.tags) work.set(player.ref, stat.bonusId, total)
            if (tracker != null) {
                work.set(tracker.ref, stat.slot, total)
                if (stat.slotId in tracker.tags) work.set(tracker.ref, stat.slotId, total)
            }
            for (gem in hand) {
                val updated = Math.addExact(machine.number(gem.ref, stat.slot), amount)
                work.set(gem.ref, stat.slot, updated)
                if (stat.slotId in gem.tags) work.set(gem.ref, stat.slotId, updated)
            }
        }
    }

    fun carryCombatBonuses(machine: ResolutionMachine, player: SimEntity, fighter: SimEntity) {
        fun gain(stat: Stat): Int {
            val settled = fighter.number(stat.bonus) ?: fighter.number(stat.bonusId) ?: return 0
            return Math.subtractExact(settled, bonus(machine, player, stat))
        }
        val atk = gain(attack)
        val hp = gain(health)
        if (atk != 0 || hp != 0) increase(machine, machine.number(player.ref, "PLAYER_ID"), atk, hp)
    }
}
