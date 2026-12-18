package club.xiaojiawei.hs.runtime

import club.xiaojiawei.hs.api.EntitySnapshot
import club.xiaojiawei.hs.api.PlayerView

/**
 * 按对手当前可用的场面攻击估算斩杀，不预测手牌、英雄技能或触发效果。
 * @author 肖嘉威
 * @date 2026/12/18 16:10
 */
internal object LethalEvaluator {
    fun evaluate(me: PlayerView): SurrenderTrigger? {
        val hero = me.hero ?: return null
        if (hero.health <= 0 || hero.isImmune || hero.isStealth || hero.isUntouchable) return null
        val opponent = me.opponent ?: return null
        if (opponent.playerId != me.snapshot.currentPlayerId) return null
        val attacks = mutableListOf<Int>()
        fun collect(entity: EntitySnapshot) {
            if (entity.attack <= 0 || entity.health <= 0 || entity.isFrozen || entity.isExhausted ||
                entity.isCantAttack || entity.isDormant || entity.isUntouchable ||
                entity.booleanTag("CANT_ATTACK_HEROES") || entity.booleanTag("CANT_ATTACK_HEROES_THIS_TURN")
            ) return
            if (entity.isRush && !entity.isCharge && entity.turnsInPlay == 0) return
            val count = when {
                entity.isMegaWindfury -> 4
                entity.isWindfury -> 2
                else -> 1
            }
            repeat((count - entity.attacksThisTurn).coerceAtLeast(0)) { attacks.add(entity.attack) }
        }
        opponent.hero?.let(::collect)
        opponent.minions.forEach(::collect)
        attacks.sort()
        // 每次攻击只能命中一个目标，破盾和过量伤害都不能转移到英雄。
        for (minion in me.minions) {
            if (!minion.isTaunt || minion.isStealth || minion.isDormant || minion.isImmune ||
                minion.isUntouchable || minion.health <= 0
            ) continue
            if (minion.isDivineShield && attacks.removeFirstOrNull() == null) return null
            var health = minion.health
            while (health > 0) {
                if (attacks.isEmpty()) return null
                val index = attacks.indexOfFirst { it >= health }
                health -= attacks.removeAt(if (index < 0) attacks.lastIndex else index)
            }
        }
        if (hero.isDivineShield && attacks.removeFirstOrNull() == null) return null
        val damage = attacks.sum()
        val required = hero.health + hero.armor
        return if (damage >= required) SurrenderTrigger(SurrenderReasonEnum.LETHAL, damage, required) else null
    }
}
