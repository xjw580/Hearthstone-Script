package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.sdk.cards.SimEntity

/**
 * 攻击次数和入场限制共同决定角色攻击准备状态。
 * @author 肖嘉威
 * @date 2026/11/6 09:45
 */
internal object AttackReadiness {
    private val keywords = listOf("RUSH", "CHARGE", "WINDFURY", "MEGA_WINDFURY")

    fun informationKey(entity: SimEntity) = "attack-entry:${entity.ref}"

    fun refresh(entity: SimEntity, previous: SimEntity?, entities: Collection<SimEntity>,
                previousEntities: Collection<SimEntity> = entities): SimEntity {
        if (entity.zone != "PLAY" || entity.tags["CARDTYPE"] !in setOf("MINION", "HERO")) return entity
        if (previous != null && previous.zone == entity.zone && previous.controllerId == entity.controllerId &&
            previous.tags["CARDTYPE"] == entity.tags["CARDTYPE"] &&
            previous.turnState.attackEntryRestricted == entity.turnState.attackEntryRestricted &&
            previous.tags["NUM_ATTACKS_THIS_TURN"] == entity.tags["NUM_ATTACKS_THIS_TURN"] &&
            keywords.none { present(entity, it) != present(previous, it) } &&
            attackLimit(entity, entities) == attackLimit(previous, previousEntities)) return entity
        val restricted = if (entity.tags["CARDTYPE"] == "HERO") false else entity.turnState.attackEntryRestricted
        if (restricted == null) {
            if (previous?.zone == "PLAY" && keywords.any { present(entity, it) != present(previous, it) })
                throw RequiredInformation(informationKey(entity), "关键字变化需要确认当前是否仍受入场或控制权变化的攻击限制")
            return entity
        }
        val exhausted = if (restricted && !present(entity, "CHARGE") && !present(entity, "RUSH")) true else {
            val used = entity.number("NUM_ATTACKS_THIS_TURN")
                ?: throw RequiredInformation(ResolutionQuery.attributeKey(entity.ref, "NUM_ATTACKS_THIS_TURN"), "攻击准备状态缺少已用攻击次数")
            used >= attackLimit(entity, entities)
        }
        return entity.copy(tags = entity.tags + ("EXHAUSTED" to if (exhausted) "1" else "0"))
    }

    fun canAttack(entity: SimEntity, entities: Collection<SimEntity>): Boolean {
        if (present(entity, "DORMANT") || present(entity, "FROZEN") || present(entity, "CANT_ATTACK")) return false
        // 普通导入英雄的疲劳观测已足以拒绝攻击；不为无关候选补造历史。
        if (entity.tags["CARDTYPE"] == "HERO" && present(entity, "EXHAUSTED") &&
            entity.number("NUM_ATTACKS_THIS_TURN") == null && attackLimit(entity, entities) == 1) return false
        val current = refresh(entity, null, entities)
        val exhausted = current.number("EXHAUSTED")
            ?: throw RequiredInformation(ResolutionQuery.attributeKey(current.ref, "EXHAUSTED"), "攻击准备状态缺少疲劳观测")
        if (exhausted <= 0) return true
        if (current.turnState.attackEntryRestricted == null && keywords.any { present(current, it) }) {
            val used = current.number("NUM_ATTACKS_THIS_TURN")
                ?: throw RequiredInformation(ResolutionQuery.attributeKey(current.ref, "NUM_ATTACKS_THIS_TURN"), "攻击准备状态缺少已用攻击次数")
            if (used < attackLimit(current, entities)) throw RequiredInformation(informationKey(current), "疲劳观测无法区分入场限制与已经使用的攻击次数")
        }
        return false
    }

    fun canAttackHero(entity: SimEntity, entities: Collection<SimEntity>): Boolean {
        if (combatKeyword(entity, "CANT_ATTACK_HEROES", entities)) return false
        if (entity.tags["CARDTYPE"] == "HERO" || present(entity, "CHARGE") || !present(entity, "RUSH")) return true
        val restricted = entity.turnState.attackEntryRestricted ?: when (entity.tags["JUST_PLAYED"]) {
            "1" -> true
            "0" -> throw RequiredInformation(informationKey(entity), "突袭攻击英雄需要确认入场或控制权变化限制")
            else -> throw RequiredInformation(informationKey(entity), "突袭攻击英雄缺少入场或控制权变化信息")
        }
        return !restricted
    }

    private fun present(entity: SimEntity, tag: String) = entity.number(tag)?.let { it > 0 } == true
}
