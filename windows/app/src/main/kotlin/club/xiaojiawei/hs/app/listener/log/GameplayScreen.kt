package club.xiaojiawei.hs.app.listener.log

/**
 * 将对局界面的进入、离开与同一来源的 Power 观测关联。
 * @author 肖嘉威
 * @date 2026/11/22 15:55
 */
internal class GameplayScreen(private val revoke: () -> Unit) {
    data class Position(
        val generation: Long,
        val inGame: Boolean,
        val producer: String?,
        val caughtUp: Boolean = true
    ) {
        val revision: Long? get() = generation.takeIf { inGame }
    }

    @Volatile
    var position = Position(0, false, null)
        private set
    val revision: Long? get() = position.revision

    fun entered(producer: String?) = move(producer, producer != null)

    fun left(producer: String?) = move(producer, false)

    fun clear() = left(null)

    @Synchronized
    private fun move(producer: String?, inGame: Boolean) {
        val current = position
        if (current.producer == producer && current.inGame == inGame) return
        position = Position(current.generation + 1, inGame, producer, current.producer != producer || current.caughtUp)
        if (current.inGame) revoke()
    }

    @Synchronized
    fun setCaughtUp(caughtUp: Boolean) {
        val current = position
        if (current.producer != null && current.caughtUp != caughtUp) position = current.copy(caughtUp = caughtUp)
    }
}
