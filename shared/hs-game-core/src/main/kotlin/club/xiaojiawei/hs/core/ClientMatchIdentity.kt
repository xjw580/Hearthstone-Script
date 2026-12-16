package club.xiaojiawei.hs.core

import java.nio.charset.StandardCharsets

/**
 * 客户端证明的服务端对局身份，独立于读取器及快照纪元。
 * 输入适配器验证来源和 CREATE_GAME 字节边界后才发布此身份。
 * @author 肖嘉威
 * @date 2026/10/24
 */
data class ClientMatchIdentity(val gameUuid: String, val role: RoleEnum, val localPlayer: Player?) {
    enum class RoleEnum { PLAYER, SPECTATOR }

    /** 账户字段保留原生无符号整数的全部位。 */
    data class Player(val playerId: Int, val entityId: Int, val accountHi: Long, val accountLo: Long) {
        init {
            require(playerId > 0 && entityId > 0) { "Player and entity ids must be positive" }
            require(accountHi != 0L || accountLo != 0L) { "Local account identity is missing" }
        }

        fun playerId() = playerId
        fun entityId() = entityId
        fun accountHi() = accountHi
        fun accountLo() = accountLo
    }

    init {
        require(gameUuid.isNotBlank() && gameUuid.toByteArray(StandardCharsets.UTF_8).size <= 127) {
            "Game UUID must contain 1 to 127 UTF-8 bytes"
        }
        if (role == RoleEnum.PLAYER) java.util.Objects.requireNonNull(localPlayer, "localPlayer")
        else require(localPlayer == null) { "Spectator identity cannot contain a local player" }
    }

    fun gameUuid() = gameUuid
    fun role() = role
    fun localPlayer() = localPlayer
}
