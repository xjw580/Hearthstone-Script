package club.xiaojiawei.hs.app.utils

import club.xiaojiawei.hs.api.BattlegroundsView
import club.xiaojiawei.hs.api.GameAction
import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.api.LegalActions

/**
 * 棋盘快照和动画的绘制数据缓存
 * @author 肖嘉威
 * @date 2026/11/17 22:33
 */
internal class GameBoardRenderState {
    class Frame(
        val snapshot: GameSnapshot,
        val viewPlayer: Int?,
        val playerIds: List<Int>,
        val players: Pair<Int, Int?>?,
        val battlegrounds: BattlegroundsView?,
        val available: Set<Int>,
        val positions: List<GameDataAnalysisUtil.BoardCard>,
        val byId: Map<Int, GameDataAnalysisUtil.BoardCard>,
    )

    class Animation(
        val scene: GameBoardAnimator.Scene,
        val motions: Map<Int, List<GameBoardAnimator.Effect>>,
        val transientEffects: List<GameBoardAnimator.Effect>,
    )

    private var current: Frame? = null
    private var previous: Frame? = null
    private var animated: Animation? = null

    fun prepare(snapshot: GameSnapshot, viewPlayer: Int?): Frame {
        current?.takeIf { it.snapshot === snapshot && it.viewPlayer == viewPlayer }?.let { return it }
        previous?.takeIf { it.snapshot === snapshot && it.viewPlayer == viewPlayer }?.let {
            previous = current
            current = it
            return it
        }
        val playerIds = GameDataAnalysisUtil.playerIds(snapshot)
        val bottom = viewPlayer?.takeIf { it in playerIds } ?: playerIds.firstOrNull()
        val battlegrounds = bottom?.takeIf { snapshot.gameType == "GT_BATTLEGROUNDS" }
            ?.let(snapshot::battlegrounds)
        val players = when {
            bottom == null -> null
            battlegrounds != null -> bottom to battlegrounds.bartender?.playerId
            playerIds.size == 2 -> bottom to playerIds.single { it != bottom }
            else -> null
        }
        val available = players?.first?.let { player ->
            LegalActions.available(snapshot, player).mapNotNull {
                when (it) {
                    is GameAction.Attack -> it.attackerId
                    is GameAction.PlayCard -> it.entityId
                    is GameAction.UsePower -> it.entityId
                    else -> null
                }
            }.toSet()
        }.orEmpty()
        val positions = GameDataAnalysisUtil.layout(snapshot, viewPlayer)
        val frame = Frame(
            snapshot, viewPlayer, playerIds, players, battlegrounds, available,
            positions, positions.associateBy { it.entity.id })
        previous = current
        current = frame
        return frame
    }

    fun animation(scene: GameBoardAnimator.Scene?): Animation? {
        if (scene == null) {
            animated = null
            return null
        }
        animated?.takeIf { it.scene === scene }?.let { return it }
        val motions = scene.effects.filter {
            when (it.kind) {
                GameBoardAnimator.KindEnum.DRAW, GameBoardAnimator.KindEnum.PLAY,
                GameBoardAnimator.KindEnum.ATTACK, GameBoardAnimator.KindEnum.APPEAR,
                GameBoardAnimator.KindEnum.VANISH -> true

                else -> false
            }
        }.groupBy { it.entityId }
        val transientEffects = scene.effects.filter {
            when (it.kind) {
                GameBoardAnimator.KindEnum.DAMAGE, GameBoardAnimator.KindEnum.HEAL,
                GameBoardAnimator.KindEnum.POWER -> true

                else -> false
            }
        }
        return Animation(scene, motions, transientEffects).also { animated = it }
    }

    fun clear() {
        current = null
        previous = null
        animated = null
    }
}
