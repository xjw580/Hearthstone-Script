package club.xiaojiawei.hs.runtime

import club.xiaojiawei.hs.core.AuxiliaryLogReader
import club.xiaojiawei.hs.core.ChannelSource

/**
 * 从客户端匹配日志识别本机参赛、取消和离场。
 * @author 肖嘉威
 * @date 2026/11/26 16:34
 */
class ClientMatchTracker {
    enum class StateEnum { UNKNOWN, READING, OUTSIDE, PLAYING, ENDED }

    data class Match(val state: StateEnum = StateEnum.UNKNOWN, val start: Long = -1)

    var match = Match()
        private set
    private var queued = false
    private var connecting = false

    fun accept(line: String, position: Long) {
        val message = line.substringAfter(' ').substringAfter(' ')
        when {
            message.startsWith("GameMgr.ChangeFindGameState() - state: ") -> {
                when (message.substringAfter("state: ").substringBefore(',')) {
                    "CLIENT_STARTED" -> {
                        queued = true
                        connecting = false
                        match = Match(StateEnum.OUTSIDE)
                    }

                    "SERVER_GAME_CONNECTING" -> {
                        connecting = queued
                        match = Match()
                    }

                    "SERVER_GAME_STARTED" -> {
                        match = if (connecting) Match(StateEnum.PLAYING, position) else Match()
                        queued = false
                        connecting = false
                    }

                    "CLIENT_CANCELED", "BNET_QUEUE_CANCELED" -> leave(StateEnum.OUTSIDE)
                }
            }

            message.startsWith("Network.DisconnectFromGameServer() - Reason: EndGameScreen") -> leave(StateEnum.ENDED)

            message.startsWith("Network.OnGameServerDisconnectEvent()") -> {
                if (match.state != StateEnum.ENDED) leave(StateEnum.UNKNOWN)
            }

            message.startsWith("Network.GotoGameServe()") && !connecting -> leave(StateEnum.UNKNOWN)
        }
    }

    private fun leave(state: StateEnum) {
        queued = false
        connecting = false
        match = Match(state, match.start)
    }

    fun reset() {
        queued = false
        connecting = false
        match = Match()
    }
}

/**
 * 从只读通道发布与当前生产者关联且已追平的参赛状态。
 * @author 肖嘉威
 * @date 2026/12/2 01:26
 */
class ClientMatchLogReader(source: ChannelSource) : AutoCloseable {
    data class Observation(
        val match: ClientMatchTracker.Match,
        val producer: String?,
        val caughtUp: Boolean,
    )

    private val tracker = ClientMatchTracker()
    private val reader = AuxiliaryLogReader("GameNetLogger.log", source, tracker::reset)

    fun poll(expectedProducer: String?): Observation {
        val read = reader.poll { line, position, _ -> tracker.accept(line, position) }
        val associated = expectedProducer != null && read.producer == expectedProducer
        val match = when {
            associated && read.caughtUp -> tracker.match
            associated -> ClientMatchTracker.Match(ClientMatchTracker.StateEnum.READING)
            else -> ClientMatchTracker.Match()
        }
        return Observation(match, read.producer, associated && read.caughtUp)
    }

    override fun close() = reader.close()
}
