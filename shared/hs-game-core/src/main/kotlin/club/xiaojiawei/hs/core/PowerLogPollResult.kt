package club.xiaojiawei.hs.core

/**
 * 一次 Power 日志轮询产生的观测和来源诊断。
 * @author 肖嘉威
 * @date 2026/12/2 09:37
 */
interface PowerLogPollResult {
    val frame: GameLogSession.Frame
    val linesRead: Int
    val bytesRead: Int
    val caughtUp: Boolean
    val available: Boolean
    val sourceDiagnostics: List<PowerLogSourceDiagnostic>
    val liveActivity: PowerLogActivityEnum?
    val historyBoundaryMissing: Boolean
}
