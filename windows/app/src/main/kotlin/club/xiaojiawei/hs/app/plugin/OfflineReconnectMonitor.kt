package club.xiaojiawei.hs.app.plugin

import java.time.Clock
import club.xiaojiawei.hs.automation.OfflineReconnectMonitor as SharedOfflineReconnectMonitor

/**
 * 向离线重连流程提供桌面采集的帧。
 * @author 肖嘉威
 * @date 2026/11/12 00:00
 */
internal typealias OfflineReconnectMonitor = SharedOfflineReconnectMonitor<SharedFrame>

@Suppress("FunctionName")
internal fun OfflineReconnectMonitor(
    intervalMillis: () -> Long,
    timeoutMillis: () -> Long,
    latestFrame: () -> SharedFrame?,
    matchesOffline: (SharedFrame) -> Boolean,
    matchesDisconnected: (SharedFrame) -> Boolean,
    clickReconnect: () -> Unit,
    restart: () -> Unit,
    isActive: () -> Boolean,
    onDetectionFailure: (Exception) -> Unit,
    clock: Clock = Clock.systemUTC(),
    nanoTime: () -> Long = System::nanoTime,
    isCurrent: (SharedFrame) -> Boolean = { true },
): OfflineReconnectMonitor = SharedOfflineReconnectMonitor(
    SharedFrame::id, SharedFrame::capturedAt,
    intervalMillis, timeoutMillis, latestFrame, matchesOffline, matchesDisconnected,
    { clickReconnect(); true }, { restart(); true }, isActive, onDetectionFailure, clock, nanoTime, isCurrent,
)
