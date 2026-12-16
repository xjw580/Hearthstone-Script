package club.xiaojiawei.hs.automation

import club.xiaojiawei.hs.api.BattlegroundsActions
import club.xiaojiawei.hs.api.BattlegroundsView
import club.xiaojiawei.hs.api.CardTypeEnum
import club.xiaojiawei.hs.api.EntitySnapshot
import club.xiaojiawei.hs.api.GameAction
import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.api.ZoneEnum
import club.xiaojiawei.hs.runtime.ActionInputRejected
import club.xiaojiawei.hs.runtime.EntityAnchors
import club.xiaojiawei.hs.sdk.ConditionHintEnum
import club.xiaojiawei.hs.sdk.InteractionKey
import club.xiaojiawei.hs.sdk.InteractionKindEnum
import club.xiaojiawei.hs.sdk.InteractionState
import club.xiaojiawei.hs.sdk.ReadinessEnum
import club.xiaojiawei.hs.sdk.TargetabilityEnum
import club.xiaojiawei.hs.sdk.VisualAvailabilityEnum
import java.io.IOException

/**
 * 确定动作来源、边框形态和交互状态。
 * @author 肖嘉威
 * @date 2026/11/28 23:00
 */
object ActionSources {
    open class IncompleteBorderRule(message: String, cause: Throwable? = null) : IOException(message, cause)

    class MissingBorderRules(private val actionId: String, private val warn: (String) -> Unit) {
        private val reported = mutableSetOf<String>()

        fun report(role: String, failure: IncompleteBorderRule) {
            val detail = "$role：${failure.message}"
            if (reported.add(detail)) warn("跳过采色检查：actionId=$actionId，$detail")
        }

        fun clear() = reported.clear()
    }

    fun obscuredArtwork(entity: EntitySnapshot?): Boolean =
        entity?.zone == ZoneEnum.PLAY && entity.cardType == CardTypeEnum.MINION && entity.isStealth

    fun requireIdentity(state: GameSnapshot, sourceId: Int, matches: () -> Boolean) {
        val source = state.entities[sourceId]
        if (!obscuredArtwork(source) && !matches()) throw ActionInputRejected(
            "来源身份确认失败：entityId=$sourceId，cardId=${source?.cardId}，position=${source?.zonePosition}；未发送输入"
        )
    }

    inline fun <T : Any> optionalBorderCheck(onMissing: (IncompleteBorderRule) -> Unit, check: () -> T): T? =
        try {
            check()
        } catch (failure: IncompleteBorderRule) {
            onMissing(failure)
            null
        }

    fun observationFailure(failure: Exception): InteractionState = when (failure) {
        is IncompleteBorderRule -> InteractionState(
            ReadinessEnum.UNKNOWN,
            reason = failure.message ?: "视觉配置不可用",
            availability = VisualAvailabilityEnum.UNCONFIGURED,
        )

        is UnsupportedOperationException -> InteractionState(
            ReadinessEnum.UNKNOWN,
            reason = failure.message ?: "视觉能力不支持",
            availability = VisualAvailabilityEnum.UNSUPPORTED,
        )

        else -> InteractionState(
            ReadinessEnum.UNKNOWN,
            reason = "视觉读取或检测失败：${failure.message}",
            availability = VisualAvailabilityEnum.UNAVAILABLE,
        )
    }

    enum class SourceBorderEnum {
        HAND_CARD, FRIENDLY_MINION, HERO, HERO_POWER, TAVERN_PRIMARY_POWER, TAVERN_ADDITIONAL_POWER, LOCATION, TAVERN_REFRESH, TAVERN_FREEZE, TAVERN_UPGRADE, TAVERN_BUTTON
    }

    fun key(action: GameAction): InteractionKey? = when (action) {
        is GameAction.PlayCard -> InteractionKey(action.entityId, InteractionKindEnum.PLAY_CARD)
        is GameAction.Trade -> InteractionKey(action.entityId, InteractionKindEnum.PLAY_CARD)
        is GameAction.Forge -> InteractionKey(action.entityId, InteractionKindEnum.PLAY_CARD)
        is GameAction.Attack -> InteractionKey(action.attackerId, InteractionKindEnum.ATTACK)
        is GameAction.UsePower -> InteractionKey(action.entityId, InteractionKindEnum.USE_POWER)
        is GameAction.Refresh -> InteractionKey(action.entityId, InteractionKindEnum.USE_POWER)
        is GameAction.Freeze -> InteractionKey(action.entityId, InteractionKindEnum.USE_POWER)
        is GameAction.UpgradeTavern -> InteractionKey(action.entityId, InteractionKindEnum.USE_POWER)
        is GameAction.ActivateTavernButton -> InteractionKey(action.entityId, InteractionKindEnum.USE_POWER)
        else -> null
    }

    fun border(
        snapshot: GameSnapshot,
        playerId: Int,
        entity: EntitySnapshot,
        kind: InteractionKindEnum
    ): SourceBorderEnum {
        if (entity.controllerId != playerId) throw IOException("来源不属于本方")
        val battlegrounds = snapshot.gameType == "GT_BATTLEGROUNDS"
        if (battlegrounds) {
            if (kind == InteractionKindEnum.ATTACK) throw UnsupportedOperationException("酒馆不支持主动攻击就绪检测")
            if (snapshot.battlegrounds(playerId).phase != BattlegroundsView.PhaseEnum.RECRUIT) throw IOException("当前不是酒馆招募阶段")
        }
        return when (kind) {
            InteractionKindEnum.PLAY_CARD -> if (entity.zone == ZoneEnum.HAND) SourceBorderEnum.HAND_CARD
            else throw IOException("来源已不在手牌")

            InteractionKindEnum.ATTACK -> when {
                entity.zone != ZoneEnum.PLAY -> throw IOException("攻击来源已离场")
                entity.cardType == CardTypeEnum.MINION -> SourceBorderEnum.FRIENDLY_MINION
                entity.cardType == CardTypeEnum.HERO -> SourceBorderEnum.HERO
                else -> throw UnsupportedOperationException("此实体不能使用攻击边框检测")
            }

            InteractionKindEnum.USE_POWER -> when {
                entity.zone != ZoneEnum.PLAY -> throw IOException("能力来源已离场")
                battlegrounds && entity.cardType == CardTypeEnum.GAME_MODE_BUTTON -> when (BattlegroundsActions.buttonKind(
                    entity.cardId
                )) {
                    BattlegroundsActions.ButtonKindEnum.REFRESH -> SourceBorderEnum.TAVERN_REFRESH
                    BattlegroundsActions.ButtonKindEnum.FREEZE -> SourceBorderEnum.TAVERN_FREEZE
                    BattlegroundsActions.ButtonKindEnum.UPGRADE -> SourceBorderEnum.TAVERN_UPGRADE
                    BattlegroundsActions.ButtonKindEnum.DARK_GIFT -> SourceBorderEnum.TAVERN_BUTTON
                    else -> throw UnsupportedOperationException("此酒馆按钮不支持来源就绪检测")
                }

                entity.cardType == CardTypeEnum.HERO_POWER -> if (!battlegrounds) SourceBorderEnum.HERO_POWER else when (
                    GameActionPlan.tavernPowerControl(snapshot, playerId, entity.id)
                ) {
                    EntityAnchors.primaryPower -> SourceBorderEnum.TAVERN_PRIMARY_POWER
                    EntityAnchors.additionalPower -> SourceBorderEnum.TAVERN_ADDITIONAL_POWER
                    else -> SourceBorderEnum.HERO_POWER
                }

                entity.cardType == CardTypeEnum.LOCATION -> SourceBorderEnum.LOCATION
                entity.cardType == CardTypeEnum.MINION -> SourceBorderEnum.FRIENDLY_MINION
                else -> throw UnsupportedOperationException("尚不支持此能力的视觉定位")
            }
        }
    }

    internal fun tauntFrame(entity: EntitySnapshot): Boolean =
        entity.cardType == CardTypeEnum.MINION && entity.isTaunt && !entity.isLaunchpad

    fun shape(entity: EntitySnapshot, playerId: Int): TargetBorderShapeEnum = when {
        entity.zone == ZoneEnum.HAND -> TargetBorderShapeEnum.HAND_CARD
        tauntFrame(entity) -> TargetBorderShapeEnum.TAUNT_MINION
        entity.cardType == CardTypeEnum.MINION -> TargetBorderShapeEnum.MINION
        entity.cardType == CardTypeEnum.LOCATION -> TargetBorderShapeEnum.LOCATION
        entity.cardType == CardTypeEnum.HERO ->
            if (entity.controllerId == playerId) TargetBorderShapeEnum.HERO else TargetBorderShapeEnum.RIVAL_HERO

        entity.cardType == CardTypeEnum.HERO_POWER || entity.cardType == CardTypeEnum.GAME_MODE_BUTTON -> TargetBorderShapeEnum.HERO
        entity.cardType == CardTypeEnum.BATTLEGROUND_SPELL -> TargetBorderShapeEnum.SHOP_SPELL
        else -> throw UnsupportedOperationException("不支持此对象形态")
    }

    fun visualState(entity: EntitySnapshot): BorderVisualStateEnum {
        if (entity.cardType != CardTypeEnum.MINION || entity.zone == ZoneEnum.HAND) return BorderVisualStateEnum.NORMAL
        val hidden = entity.tags["DONT_SHOW_IMMUNE"] ?: entity.tags["422"]
        val immune = entity.isImmune && (hidden?.toIntOrNull() ?: 0) == 0
        return when {
            immune && entity.isDivineShield -> BorderVisualStateEnum.SHIELD_IMMUNE
            immune -> BorderVisualStateEnum.IMMUNE
            entity.isDivineShield -> BorderVisualStateEnum.SHIELD
            else -> BorderVisualStateEnum.NORMAL
        }
    }

    fun readiness(ready: Boolean, condition: Boolean, canHaveCondition: Boolean): InteractionState =
        InteractionState(
            if (ready || condition) ReadinessEnum.READY else ReadinessEnum.NOT_READY,
            when {
                !canHaveCondition -> ConditionHintEnum.NOT_APPLICABLE
                condition -> ConditionHintEnum.ACTIVE
                else -> ConditionHintEnum.UNKNOWN
            },
        )

    fun targetability(allowed: Boolean, forbidden: Boolean): TargetabilityEnum = when {
        allowed && !forbidden -> TargetabilityEnum.ALLOWED
        forbidden && !allowed -> TargetabilityEnum.FORBIDDEN
        else -> TargetabilityEnum.UNKNOWN
    }
}

/**
 * 目标的可见边框形态
 * @author 肖嘉威
 * @date 2026/10/30 10:34
 */
enum class TargetBorderShapeEnum(val label: String) {
    HERO("英雄"), MINION("随从"), TAUNT_MINION("嘲讽随从"), LOCATION("地标"), HAND_CARD("手牌"), SHOP_SPELL("商店法术"),
    RIVAL_HERO("对方英雄");

    val visualStates
        get() = when (this) {
            MINION, TAUNT_MINION -> BorderVisualStateEnum.entries.toList()
            else -> listOf(BorderVisualStateEnum.NORMAL)
        }

    override fun toString() = label
}

/**
 * 随从边框的圣盾与免疫状态
 * @author 肖嘉威
 * @date 2026/11/13 09:54
 */
enum class BorderVisualStateEnum(val label: String) {
    NORMAL("无圣盾且无免疫"), SHIELD("圣盾"), IMMUNE("免疫"), SHIELD_IMMUNE("圣盾且免疫");

    override fun toString() = label
}
