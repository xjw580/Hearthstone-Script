package club.xiaojiawei.hs.runtime

/**
 * 将同一次轮询的页面、对局与参赛日志关联到同一炉石客户端。
 * @author 肖嘉威
 * @date 2026/12/2 09:37
 */
class GameLogSources(
    private val screenProducer: String?,
    private val powerProducer: String?,
    private val participation: ClientMatchLogReader.Observation?,
    val screenCaughtUp: Boolean,
) {
    val powerFromScreen: Boolean get() = screenProducer != null && screenProducer == powerProducer
    internal val conflictingMatch: Boolean get() = participation?.producer != null && participation.producer != screenProducer
    internal val match: ClientMatchTracker.Match
        get() = if (participation?.producer == null || conflictingMatch) ClientMatchTracker.Match() else participation.match

    val readyForMatch: Boolean
        get() = screenCaughtUp && screenProducer != null &&
                (participation?.producer == null || !conflictingMatch && participation.caughtUp)
}
