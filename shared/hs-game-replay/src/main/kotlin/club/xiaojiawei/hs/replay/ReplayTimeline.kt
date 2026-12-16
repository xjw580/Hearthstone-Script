package club.xiaojiawei.hs.replay

import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.api.CardTypeEnum
import club.xiaojiawei.hs.log.ProtocolEvent
import java.nio.file.Path

/**
 * 日志内单场对局的字节范围，包含权威创建之前的启动信息。
 */
data class ReplayGameSource(
    val path: Path,
    val number: Int,
    val startOffset: Long,
    val endOffset: Long,
    val firstLine: Long,
    val completeTail: Boolean,
    val startedAt: String,
) {
    override fun toString(): String = "对局 $number" + startedAt.takeIf(String::isNotBlank)?.let { " · $it" }.orEmpty()
}

/**
 * 酒馆按真实玩家的招募轮数显示回合，普通对战使用对局回合。
 */
val GameSnapshot.replayTurn: Int?
    get() = if (gameType == "GT_BATTLEGROUNDS") entities.values.firstOrNull {
        it.cardType == CardTypeEnum.PLAYER && it.booleanTag("BACON_DUMMY_PLAYER") != true
    }?.intTag("TURN")?.takeIf { it > 0 } else turn.takeIf { it > 0 }

/**
 * 对局回放的展示节点、回合索引和原始日志诊断。
 * @author 肖嘉威
 * @date 2026/11/7 11:56
 */
class ReplayFrame(
    val sourceLine: Long,
    val elapsedMillis: Long,
    val snapshot: GameSnapshot,
    events: List<ProtocolEvent>,
    diagnostics: List<String>,
) {
    val events: List<ProtocolEvent> = java.util.List.copyOf(events)
    val diagnostics: List<String> = java.util.List.copyOf(diagnostics)
    val action: ProtocolEvent.BlockStarted? = events.filterIsInstance<ProtocolEvent.BlockStarted>()
        .firstOrNull { it.type in setOf("PLAY", "ATTACK", "POWER") }
    val entityIds: Set<Int> = listOfNotNull(action?.entity?.entityId, action?.target?.entityId).toSet()
    val phaseDescription: String?
        get() {
            if (snapshot.gameType != "GT_BATTLEGROUNDS") return null
            val phase = events.filterIsInstance<ProtocolEvent.TagChanged>().lastOrNull { it.tag == "BACON_IN_COMBAT_PHASE" }
            return when (phase?.value) {
                "0" -> "进入招募阶段"
                "1" -> "进入战斗阶段"
                else -> null
            }
        }
    val description: String
        get() {
            phaseDescription?.let { return it }
            val block = action
            if (block != null) {
                val source = block.entity?.let { ref -> snapshot.entities[ref.entityId]?.name?.takeIf(String::isNotBlank)
                    ?: snapshot.entities[ref.entityId]?.cardId?.takeIf(String::isNotBlank) ?: "实体 ${ref.entityId ?: "?"}" } ?: "未知实体"
                val target = block.target?.entityId?.takeIf { it > 0 }?.let { id ->
                    snapshot.entities[id]?.name?.takeIf(String::isNotBlank) ?: "实体 $id"
                }
                val verb = when (block.type) { "ATTACK" -> "攻击"; "PLAY" -> "打出"; else -> "发动效果" }
                return if (block.type == "ATTACK") "$source 攻击 ${target ?: "未知目标"}"
                else "$verb $source" + (target?.let { " → $it" } ?: "")
            }
            return when {
                events.any { it is ProtocolEvent.GameCreated } -> "对局开始"
                events.any { it is ProtocolEvent.TimelineResetObserved } -> "时间线重置"
                events.any { it is ProtocolEvent.EntitiesChosen } -> "完成选择"
                events.any { it is ProtocolEvent.ChoiceVisibilityChanged && it.visibility == ProtocolEvent.ChoiceDisplayEnum.SHOWN } -> "展示候选牌"
                events.any { it is ProtocolEvent.ChoiceVisibilityChanged && it.visibility in setOf(ProtocolEvent.ChoiceDisplayEnum.HIDING, ProtocolEvent.ChoiceDisplayEnum.HIDDEN) } -> "收起候选牌"
                events.any { it is ProtocolEvent.ChoicesOffered } -> "等待选择"
                events.any { event -> event is ProtocolEvent.EntityUpsert && snapshot.choices.values.any {
                    it.status == club.xiaojiawei.hs.api.ChoiceStatusEnum.OFFERED &&
                        it.metadata.visibility == club.xiaojiawei.hs.api.ChoiceVisibilityEnum.SHOWN && event.entityId in it.offeredEntityIds
                } } -> "更新候选牌"
                snapshot.syncStatus.name == "ENDED" -> "对局结束"
                events.any { it is ProtocolEvent.TagChanged && it.tag == "TURN" } -> "第 ${snapshot.replayTurn ?: "?"} 回合"
                else -> "状态更新"
            }
        }
}

/**
 * 单局展示时间轴，重连与时间线重置保留在同一对局内。
 * @author 肖嘉威
 * @date 2026/11/7 11:56
 */
class ReplayGame(val number: Int, frames: List<ReplayFrame>) {
    val frames: List<ReplayFrame> = java.util.List.copyOf(frames)
    val actionSteps: List<Int> = this.frames.indices.filter { index ->
        index == 0 || index == this.frames.lastIndex || this.frames[index].description != "状态更新"
    }
    val turnStarts: List<Int> = this.frames.indices.filter { index ->
        index == 0 || this.frames[index].snapshot.replayTurn != this.frames[index - 1].snapshot.replayTurn ||
            this.frames[index].snapshot.version.epoch != this.frames[index - 1].snapshot.version.epoch
    }
    override fun toString(): String = "对局 $number · ${frames.lastOrNull()?.snapshot?.replayTurn ?: "?"} 回合"
}

/**
 * 一个日志文件内的对局集合。
 * @author 肖嘉威
 * @date 2026/11/7 11:56
 */
class ReplayTimeline(games: List<ReplayGame>, val lineCount: Long) {
    val games: List<ReplayGame> = java.util.List.copyOf(games)
}
