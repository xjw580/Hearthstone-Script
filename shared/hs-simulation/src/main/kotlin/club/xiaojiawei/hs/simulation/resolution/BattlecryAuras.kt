package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.api.EntitySnapshot
import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.sdk.cards.*

/**
 * 战吼重复次数与玩家光环来源的还原
 * @author 肖嘉威
 * @date 2026/11/22 06:30
 */
internal object BattlecryAuras {
    const val tag = "EXTRA_BATTLECRIES_BASE"
    const val additionalTag = "EXTRA_BATTLECRIES_ADDITIONAL"
    private const val boon = "BGS_Treasures_030e"
    const val floorPrefix = "battlecries-before-aura:"
    private val battlecryTrackers = mapOf("LOE_077e" to 1, "TB_BaconUps_045e" to 2)

    fun isBoon(entity: EntitySnapshot, player: EntitySnapshot?): Boolean =
        player != null && entity.cardId == boon && entity.tags["ZONE"] == "PLAY" && entity.attachedEntityId == player.id

    fun restoreBoon(entity: EntitySnapshot, id: Long): EnchantmentInstance =
        EnchantmentInstance(id, SimEntityRef.Observed(entity.id),
            EnchantmentDefinition(boon, mapOf(additionalTag to 1), duration = EffectDurationEnum.END_OF_TURN),
            null, emptyMap())

    fun finishRecruit(machine: ResolutionMachine) {
        val player = machine.work.recruit?.playerId?.let { machine.work.freeze().player(it) } ?: return
        val executor = EffectExecutor(machine)
        for (enchantment in player.enchantments) {
            if (enchantment.definition.duration == EffectDurationEnum.END_OF_TURN && additionalTag in enchantment.definition.modifiers) {
                executor.removeEnchantment(player.ref, enchantment)
                val tracker = enchantment.source?.let { machine.work.entities[it] }
                if (tracker?.cardId == boon) machine.work.set(tracker.ref, "ZONE", "REMOVEDFROMGAME")
            }
        }
    }

    fun importsTracker(entity: EntitySnapshot, snapshot: GameSnapshot, rules: RuleSet): Boolean {
        val extra = battlecryTrackers[entity.cardId] ?: return false
        val player = snapshot.entities[entity.attachedEntityId] ?: return false
        val source = snapshot.entities[entity.creatorId] ?: return false
        val controller = player.intTag("PLAYER_ID") ?: return false
        if (player.tags["CARDTYPE"] != "PLAYER" || source.controllerId != controller || source.isSilenced ||
            source.tags["ZONE"] != "PLAY") return false
        return rules.find(source.cardId)?.abilities?.any {
            it.aura?.enchantment?.modifiers?.get(tag) == extra
        } == true
    }

    fun extra(state: SimulationState, source: SimEntity, skipUnsupported: Boolean): Int {
        val player = source.controllerId?.let(state::player)
        val local = if (source.tags["CARDTYPE"] == "MINION" && source.tags["SILENCED"] != "1")
            source.number("EXTRA_MINION_BATTLECRIES_BASE") ?: source.number("1112") ?: 0 else 0
        if (player == null) return local.coerceAtLeast(0)
        val aura = AuraResolver.contributions(state, skipUnsupported, tag)
            .filter { it.target == player.ref }.maxOfOrNull { it.modifiers.getValue(tag) } ?: 0
        val observed = player.number(tag) ?: player.number("411") ?: 0
        val base = maxOf(local, aura, observed, 0)
        val additional = player.number(additionalTag) ?: player.number("1126") ?: 0
        if (additional !in 0..Int.MAX_VALUE - base) throw UnsupportedMechanic("额外战吼次数超出可结算范围")
        return base + additional
    }

    fun refresh(work: ResolutionState, contributions: List<AuraContribution>): Boolean {
        val previous = work.auraContributions.filter { tag in it.modifiers }
        val next = contributions.filter { tag in it.modifiers }
        if (previous.isEmpty() && next.isEmpty()) return false
        val active = next.map { it.abilityId }.toSet()
        for (source in previous.filter { it.abilityId !in active }) {
            val creator = (source.source as? SimEntityRef.Observed)?.entityId ?: continue
            val attached = (source.target as? SimEntityRef.Observed)?.entityId ?: continue
            val trackers = work.entities.values.filter { it.zone == "PLAY" && it.cardId in battlecryTrackers &&
                    it.number("CREATOR") == creator && it.number("ATTACHED") == attached }
            for (tracker in trackers) work.set(tracker.ref, "ZONE", "REMOVEDFROMGAME")
        }

        var changed = false
        for (target in (previous + next).map { it.target }.toSet()) {
            val before = previous.filter { it.target == target }.maxOfOrNull { it.modifiers.getValue(tag) } ?: 0
            val after = next.filter { it.target == target }.maxOfOrNull { it.modifiers.getValue(tag) } ?: 0
            if (before == after) continue
            val player = work.entity(target)
            val observed = player.number(tag) ?: player.number("411")
            val floor = player.battlecriesBeforeAuras ?: when {
                observed == null -> 0
                observed > before || before == 0 -> observed
                after >= before -> null
                else -> throw RequiredInformation(floorPrefix + target, "提供该玩家排除在场战吼光环后的基础额外战吼次数")
            }
            val total = maxOf(floor ?: 0, after)
            val tags = player.tags + (tag to total.toString())
            work.replace(player.copy(tags = if ("411" in tags) tags + ("411" to total.toString()) else tags,
                battlecriesBeforeAuras = floor))
            if (total != (observed ?: before)) changed = true
        }
        return changed
    }

    fun restoreFloor(work: ResolutionState, key: String, value: String) {
        val player = work.entities.values.singleOrNull { it.tags["CARDTYPE"] == "PLAYER" && key == floorPrefix + it.ref }
            ?: throw UnsupportedMechanic("无法定位需要还原基础战吼次数的玩家")
        val maximum = player.number(tag) ?: player.number("411") ?: 0
        val floor = value.toIntOrNull()?.takeIf { it in 0..maximum }
            ?: throw UnsupportedMechanic("光环外的基础额外战吼次数必须在 0 到 $maximum 之间")
        work.replace(player.copy(battlecriesBeforeAuras = floor))
    }
}
