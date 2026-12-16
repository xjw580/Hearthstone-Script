package club.xiaojiawei.hs.core

import club.xiaojiawei.hs.api.CardTypeEnum
import club.xiaojiawei.hs.api.EntitySnapshot
import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.api.StateVersion
import club.xiaojiawei.hs.api.SyncStatusEnum

/**
 * 验证客户端证明的身份与观测玩家一致，不从名字或当前回合推断我方。
 * @author 肖嘉威
 * @date 2026/10/24
 */
object LocalPlayerResolver {
    /** 调用者已经验证证据来源、字节边界和输入追赶状态。 */
    fun resolve(snapshot: GameSnapshot, evidence: ClientMatchIdentity?): Resolution {
        if (evidence == null) return unknown(snapshot, null, "client match identity is unavailable")
        if (evidence.role == ClientMatchIdentity.RoleEnum.SPECTATOR) return unknown(
            snapshot,
            evidence,
            "the client is spectating this match"
        )
        if (snapshot.syncStatus !in setOf(SyncStatusEnum.SYNCHRONIZED, SyncStatusEnum.ENDED)) return unknown(
            snapshot,
            evidence,
            "the observed game is not synchronized for input"
        )
        val players = snapshot.entities.values.filter { it.cardType == CardTypeEnum.PLAYER }
        if (players.size != 2) return unknown(snapshot, evidence, "exactly two observed player entities are required")
        val ids = mutableSetOf<Int>()
        for (player in players) {
            val id = playerId(player)
            if (id == null || !ids.add(id)) return unknown(snapshot, evidence, "player ids are invalid or ambiguous")
        }
        val local = requireNotNull(evidence.localPlayer)
        val entity = snapshot.entities[local.entityId]
        if (entity == null || entity.cardType != CardTypeEnum.PLAYER || playerId(entity) != local.playerId) return unknown(
            snapshot,
            evidence,
            "client local player does not match the observed player entity"
        )
        return Resolution(
            snapshot.version,
            if (snapshot.syncStatus == SyncStatusEnum.SYNCHRONIZED) local.playerId else null,
            evidence,
            if (snapshot.syncStatus == SyncStatusEnum.ENDED) "the ended match retains verified observation ownership"
            else "client local player matches the observed match",
            observationPlayerId = local.playerId
        )
    }

    private fun playerId(entity: EntitySnapshot): Int? = entity.tags["PLAYER_ID"]?.toIntOrNull()?.takeIf { it > 0 }
    private fun unknown(snapshot: GameSnapshot, binding: ClientMatchIdentity?, reason: String) =
        Resolution(snapshot.version, null, binding, reason)

    /**
     * playerId 只在可以执行输入时存在；observationPlayerId 表示当前观测已验证的我方归属。
     * 暂停和对局结束仍可保留 binding，但保留 binding 本身不证明当前观测归属。
     */
    data class Resolution constructor(
        val version: StateVersion?, val playerId: Int?, val binding: ClientMatchIdentity?, val reason: String,
        val diskBinding: DiskPlayerBinding? = null, val observationPlayerId: Int? = playerId,
        val spectating: Boolean = binding?.role == ClientMatchIdentity.RoleEnum.SPECTATOR
    ) {
        init {
            require(
                (playerId == null || playerId == observationPlayerId) &&
                        (observationPlayerId == null || (version != null && ((binding != null && binding.role == ClientMatchIdentity.RoleEnum.PLAYER &&
                                observationPlayerId == binding.localPlayer?.playerId) || (binding == null && diskBinding?.matches(
                            version,
                            observationPlayerId
                        ) == true))))
            ) {
                "Observation ownership must match the versioned identity binding and actionable player"
            }
        }

        fun playerEntityId(): Int? = binding?.localPlayer?.entityId ?: diskBinding?.entityId
        fun resolved() = playerId != null
        fun version() = version
        fun playerId() = playerId
        fun observationPlayerId() = observationPlayerId
        fun binding() = binding
        fun reason() = reason
    }
}
