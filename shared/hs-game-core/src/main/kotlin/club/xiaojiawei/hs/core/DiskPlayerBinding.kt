package club.xiaojiawei.hs.core

import club.xiaojiawei.hs.api.StateVersion

/**
 * 起手日志可见性推断的我方身份，与原生客户端账号证据分别记录。
 * @author 肖嘉威
 * @date 2026/10/24
 */
data class DiskPlayerBinding(val sessionId: String, val epoch: Long, val playerId: Int, val entityId: Int) {
    init { require(sessionId.isNotBlank() && epoch >= 0 && playerId > 0 && entityId > 0) }
    fun matches(version: StateVersion, player: Int) = sessionId == version.sessionId && epoch == version.epoch && playerId == player
}