package club.xiaojiawei.hs.runtime

import club.xiaojiawei.hs.api.SyncStatusEnum
import java.time.Duration

/**
 * 根据认输菜单和终局状态控制投降输入。
 * @author 肖嘉威
 * @date 2026/11/26 16:35
 */
object ConcedeSubmission {
    val timeout: Duration = Duration.ofMinutes(1)
    private val interval = Duration.ofSeconds(2).toNanos()
    private val terminalStates = setOf("CONCEDED", "WON", "LOST", "TIED")

    fun ended(context: DispatchContext): Boolean {
        val snapshot = context.latestObservation().snapshot
        val origin = context.sourceObservation.snapshot.version
        if (snapshot.version.sessionId != origin.sessionId || snapshot.version.epoch != origin.epoch)
            throw ActionInputRejected("投降所属对局已切换")
        return snapshot.syncStatus == SyncStatusEnum.ENDED ||
                snapshot.player(context.decisionContext().playerId).entity?.tags?.get("PLAYSTATE") in terminalStates
    }

    fun submit(
        validate: () -> Unit,
        currentMenu: () -> Boolean?,
        openMenu: () -> Unit,
        prepareConcede: () -> (() -> Unit),
        beforeSubmit: () -> Unit,
        onSubmitted: () -> Unit,
        retry: Boolean = true,
        ended: () -> Boolean = { false },
    ) {
        val start = System.nanoTime()
        var deadline = start + if (retry) timeout.toNanos() else interval
        var nextSettings = start
        var nextAttempt = start
        var submitted = false
        fun active(): Boolean {
            if (ended()) {
                if (!submitted) throw ActionInputRejected("投降前对局已结束")
                return false
            }
            validate()
            if (System.nanoTime() >= deadline) throw ActionInputRejected("等待投降超时")
            return true
        }
        while (active()) {
            val now = System.nanoTime()
            if (now >= nextAttempt) {
                when (currentMenu()) {
                    true -> {
                        val click = prepareConcede()
                        if (!active()) return
                        if (!submitted) beforeSubmit()
                        click()
                        nextAttempt = System.nanoTime() + interval
                        if (!submitted) {
                            submitted = true
                            onSubmitted()
                            if (!retry) return
                        }
                    }

                    false -> if (now >= nextSettings) {
                        if (!active()) return
                        openMenu()
                        nextSettings = System.nanoTime() + interval
                        if (!retry) deadline = nextSettings
                    }

                    null -> Unit
                }
            }
            Thread.sleep(100)
        }
    }
}
