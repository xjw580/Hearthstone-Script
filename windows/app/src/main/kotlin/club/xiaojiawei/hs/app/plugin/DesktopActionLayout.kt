package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.api.EmoteEnum
import club.xiaojiawei.hs.api.GameAction
import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.automation.GameActionPlan
import club.xiaojiawei.hs.automation.ActionLayoutProjection
import club.xiaojiawei.hs.common.geometry.GameLayoutLocator
import club.xiaojiawei.hs.common.geometry.GameLayoutLocator.HandPoseEnum
import club.xiaojiawei.hs.common.geometry.PixelRect
import club.xiaojiawei.hs.common.geometry.ProjectedInput
import club.xiaojiawei.hs.common.geometry.VisualLayoutEnum
import club.xiaojiawei.hs.runtime.ActionInputRejected
import club.xiaojiawei.hs.runtime.EmoteInput

/**
 * 按当前客户区与对局快照投影桌面操作位置。
 * @author 肖嘉威
 * @date 2026/10/24
 */
object DesktopActionLayout {
    internal fun detectionAreas(geometry: ClientGeometry): List<PixelRect> =
        DesktopGameLayout.locator(geometry.width, geometry.height, VisualLayoutEnum.LARGE_SCREEN)?.detectionAreas.orEmpty()

    internal fun boardCenterY(geometry: ClientGeometry): Int =
        DesktopGameLayout.locator(geometry.width, geometry.height, VisualLayoutEnum.LARGE_SCREEN)?.battlefieldDrop()?.y
            ?: throw ConfirmationRejected("无法定位战场中央")

    internal fun visualPointer(geometry: ClientGeometry): Pixel {
        val point = detectionAreas(geometry).firstOrNull()?.midpoint()
            ?: throw ConfirmationRejected("无法定位战场空白区域")
        return Pixel(point.x, point.y)
    }

    internal fun inputPlan(
        action: GameAction, snapshot: GameSnapshot, player: Int, geometry: ClientGeometry,
    ): List<ProjectedInput> {
        val projection = projection(geometry, player)
        return GameActionPlan.points(action, snapshot, player).map { step ->
            if (step is GameActionPlan.Target) inputTarget(action, snapshot, player, step.id, snapshot, geometry)
            else projection.requireInput(step, action, snapshot)
        }
    }

    internal fun inputTarget(
        action: GameAction, snapshot: GameSnapshot, player: Int, id: Int, before: GameSnapshot, geometry: ClientGeometry,
    ): ProjectedInput = targetProjection(action, snapshot, player, id, before, geometry)
        .requireInput(GameActionPlan.Target(id), action, snapshot, before)

    internal fun targetHitBounds(
        action: GameAction, snapshot: GameSnapshot, player: Int, id: Int, before: GameSnapshot, geometry: ClientGeometry,
    ): PixelRect = targetProjection(action, snapshot, player, id, before, geometry).target(action, snapshot, id, before)?.hitBounds
        ?: throw ActionInputRejected("无法定位目标命中区域：$id")

    private fun targetProjection(
        action: GameAction, snapshot: GameSnapshot, player: Int, id: Int, before: GameSnapshot, geometry: ClientGeometry,
    ): ActionLayoutProjection {
        val raised = GameActionPlan.targeting(action, before, player, id, touch = false, current = snapshot)?.raised.orEmpty()
        return ActionLayoutProjection(locator(geometry), player, HandPoseEnum.DESKTOP, raisedTargets = raised)
    }

    private fun locator(geometry: ClientGeometry): GameLayoutLocator =
        DesktopGameLayout.locator(geometry.width, geometry.height, VisualLayoutEnum.LARGE_SCREEN)
            ?: throw ActionInputRejected("无法读取战场布局")

    private fun projection(geometry: ClientGeometry, player: Int) =
        ActionLayoutProjection(locator(geometry), player, HandPoseEnum.DESKTOP)

    internal fun emote(emote: EmoteEnum, geometry: ClientGeometry, gameType: String?): List<ProjectedInput> {
        if (gameType.isNullOrBlank()) throw ActionInputRejected("无法确认表情轮盘类型")
        val locator = locator(geometry)
        return EmoteInput.controls(emote).map { control ->
            locator.emote(control.id, gameType == "GT_BATTLEGROUNDS")?.input?.let(locator.viewport::input)
                ?: throw ActionInputRejected("无法定位表情控件：${control.id}")
        }
    }
}

internal val ProjectedInput.pixel: Pixel get() = Pixel(point.x, point.y)
