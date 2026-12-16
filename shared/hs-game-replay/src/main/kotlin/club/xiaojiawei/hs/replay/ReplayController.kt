package club.xiaojiawei.hs.replay

/**
 * 与界面时钟无关的回放定位、步进和倍速播放控制。
 * @author 肖嘉威
 * @date 2026/11/7 11:56
 */
class ReplayController(val game: ReplayGame) {
    var position: Int = 0
        private set
    var playing: Boolean = false
        private set
    var speed: Double = 1.0
        set(value) {
            require(value.isFinite() && value > 0) { "speed must be finite and positive" }
            field = value
        }
    private var accumulated = 0.0
    val current: ReplayFrame? get() = game.frames.getOrNull(position)
    val durationMillis: Long
        get() = (game.frames.lastOrNull()?.elapsedMillis ?: 0) - (game.frames.firstOrNull()?.elapsedMillis ?: 0)
    val elapsedMillis: Long
        get() {
            val frame = current ?: return 0
            val next = game.frames.getOrNull(position + 1)
            val waiting = accumulated.toLong().coerceIn(0, ((next?.elapsedMillis ?: frame.elapsedMillis) - frame.elapsedMillis).coerceAtLeast(0))
            return frame.elapsedMillis - game.frames.first().elapsedMillis + waiting
        }

    fun seek(index: Int) {
        pause()
        accumulated = 0.0
        position = index.coerceIn(0, (game.frames.size - 1).coerceAtLeast(0))
    }

    fun step(direction: Int) {
        val index = if (direction > 0) game.actionSteps.firstOrNull { it > position }
        else game.actionSteps.lastOrNull { it < position }
        seek(index ?: if (direction > 0) game.frames.lastIndex else 0)
    }

    fun turn(direction: Int) {
        val index = if (direction > 0) game.turnStarts.firstOrNull { it > position }
        else game.turnStarts.lastOrNull { it < position }
        seek(index ?: if (direction > 0) game.frames.lastIndex else 0)
    }

    fun play() {
        if (game.frames.size < 2) return
        if (position == game.frames.lastIndex) {
            position = 0
            accumulated = 0.0
        }
        playing = true
    }

    fun pause() {
        playing = false
    }

    fun advance(elapsedMillis: Double, maxFrames: Int = Int.MAX_VALUE): Boolean {
        require(maxFrames > 0) { "maxFrames must be positive" }
        if (!playing || !elapsedMillis.isFinite() || elapsedMillis <= 0) return false
        accumulated += elapsedMillis * speed
        val before = position
        while (position < game.frames.lastIndex && position - before < maxFrames) {
            val delay = (game.frames[position + 1].elapsedMillis - game.frames[position].elapsedMillis)
                .coerceAtLeast(100).toDouble()
            if (accumulated < delay) break
            accumulated -= delay
            position++
        }
        if (position == game.frames.lastIndex) pause()
        return before != position
    }
}
