package club.xiaojiawei.hs.core

import club.xiaojiawei.hs.api.GameSnapshot

/**
 * 宿主在读取器和策略会话之外持有对局身份；保留身份不表示保留输入权限。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class LocalPlayerBindingTracker {
    private var binding: ClientMatchIdentity? = null
    private var conflictingMapping = false
    private var current = LocalPlayerResolver.Resolution(null, null, null, "waiting for client match identity")

    @Synchronized
    fun observe(snapshot: GameSnapshot, evidence: ClientMatchIdentity?, caughtUp: Boolean): LocalPlayerResolver.Resolution {
        if (evidence != null) {
            val previous = binding
            if (previous == null || changedIdentityScope(previous, evidence)) {
                binding = evidence
                conflictingMapping = false
            } else if (previous != evidence) {
                conflictingMapping = true
            }
        }
        if (conflictingMapping) return suspend(snapshot, "conflicting local player mapping in the same match")
        if (evidence == null) return suspend(snapshot, "client match identity evidence is temporarily unavailable")
        if (!caughtUp) return suspend(snapshot, "waiting for the game observation to catch up")
        current = LocalPlayerResolver.resolve(snapshot, binding)
        return current
    }

    /** 传输中断撤销输入授权，已经证明的身份继续保留。 */
    @Synchronized
    fun unavailable(): LocalPlayerResolver.Resolution {
        current = LocalPlayerResolver.Resolution(current.version, null, binding, "game input is unavailable; client match binding is retained")
        return current
    }

    @Synchronized fun current() = current

    private fun suspend(snapshot: GameSnapshot, reason: String): LocalPlayerResolver.Resolution {
        current = LocalPlayerResolver.Resolution(snapshot.version, null, binding, reason)
        return current
    }

    private fun changedIdentityScope(previous: ClientMatchIdentity, next: ClientMatchIdentity): Boolean {
        if (previous.gameUuid != next.gameUuid || previous.role != next.role) return true
        if (previous.role == ClientMatchIdentity.RoleEnum.SPECTATOR) return false
        val before = requireNotNull(previous.localPlayer)
        val after = requireNotNull(next.localPlayer)
        return before.accountHi != after.accountHi || before.accountLo != after.accountLo
    }
}
