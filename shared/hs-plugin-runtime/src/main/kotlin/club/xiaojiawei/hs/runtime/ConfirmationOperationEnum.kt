package club.xiaojiawei.hs.runtime

import club.xiaojiawei.hs.api.CardTypeEnum
import club.xiaojiawei.hs.api.ChoiceView
import club.xiaojiawei.hs.api.EmoteEnum
import club.xiaojiawei.hs.api.GameAction
import club.xiaojiawei.hs.api.GameSnapshot
import club.xiaojiawei.hs.sdk.ConfirmationOptions
import club.xiaojiawei.hs.sdk.InputReadinessPolicyEnum
import club.xiaojiawei.hs.sdk.InteractionOptions
import java.util.Locale

/**
 * 操作确认分类
 * @author 肖嘉威
 * @date 2026/10/30 22:23
 */
enum class ConfirmationOperationTypeEnum(val label: String) {
    NAVIGATION("页面导航"),
    MATCHING("开始匹配"),
    PLAY_CARD("打出卡牌"),
    ATTACK_AND_POWER("攻击与技能"),
    EMOTE("发送表情"),
    TAVERN("酒馆操作"),
    GAME_FLOW("对局流程");
}

/**
 * 操作确认能力与默认配置
 * @author 肖嘉威
 * @date 2026/10/28 14:48
 */
enum class ConfirmationOperationEnum(
    val type: ConfirmationOperationTypeEnum,
    val label: String, val supportsLog: Boolean, val supportsVisual: Boolean,
    val supportsReadiness: Boolean = false, val supportsTarget: Boolean = false,
    settingsId: String? = null,
) {
    ENTER_TOURNAMENT(
        ConfirmationOperationTypeEnum.NAVIGATION,
        "进入传统对战",
        true,
        true,
        settingsId = "enter_constructed"
    ),
    ENTER_HUB(ConfirmationOperationTypeEnum.NAVIGATION, "进入主界面", true, true),
    ENTER_BACON(
        ConfirmationOperationTypeEnum.NAVIGATION,
        "进入酒馆战棋",
        true,
        true,
        settingsId = "enter_battlegrounds"
    ),
    ENTER_BACON_COLLECTION(
        ConfirmationOperationTypeEnum.NAVIGATION,
        "进入酒馆战棋收藏",
        true,
        false,
        settingsId = "enter_battlegrounds_collection"
    ),
    ENTER_COLLECTION(ConfirmationOperationTypeEnum.NAVIGATION, "进入我的收藏", true, true),
    ENTER_GAME_MODE(
        ConfirmationOperationTypeEnum.NAVIGATION,
        "进入其他模式",
        true,
        true,
        settingsId = "enter_other_modes"
    ),
    ENTER_ADVENTURE(ConfirmationOperationTypeEnum.NAVIGATION, "进入冒险模式", true, true),
    ENTER_PRACTICE(ConfirmationOperationTypeEnum.NAVIGATION, "进入练习模式", false, true),
    ENTER_PRACTICE_DECK(ConfirmationOperationTypeEnum.NAVIGATION, "进入练习套牌选择", false, true),
    ENTER_PRACTICE_OPPONENT(ConfirmationOperationTypeEnum.NAVIGATION, "进入练习对手选择", false, true),
    ENTER_DRAFT(ConfirmationOperationTypeEnum.NAVIGATION, "进入竞技场", true, true, settingsId = "enter_arena"),
    ENTER_TAVERN_BRAWL(ConfirmationOperationTypeEnum.NAVIGATION, "进入乱斗", true, true),
    ENTER_PACKOPENING(
        ConfirmationOperationTypeEnum.NAVIGATION,
        "进入开包",
        true,
        true,
        settingsId = "enter_pack_opening"
    ),
    ENTER_JOURNAL(ConfirmationOperationTypeEnum.NAVIGATION, "进入日志与任务", true, true),
    ENTER_FRIENDLY(ConfirmationOperationTypeEnum.NAVIGATION, "进入好友对战", true, true),
    ENTER_LETTUCE_MAP(
        ConfirmationOperationTypeEnum.NAVIGATION,
        "进入佣兵战纪地图",
        true,
        true,
        settingsId = "enter_mercenaries_map"
    ),
    ENTER_PVP_DUNGEON_RUN(ConfirmationOperationTypeEnum.NAVIGATION, "进入地下城对战", true, true),
    ENTER_LUCKY_DRAW(ConfirmationOperationTypeEnum.NAVIGATION, "进入暗月宝藏", true, true),
    PLAY_MINION(ConfirmationOperationTypeEnum.PLAY_CARD, "打出随从", true, false, true, true),
    PLAY_SPELL(ConfirmationOperationTypeEnum.PLAY_CARD, "打出法术", true, false, true, true),
    PLAY_WEAPON(ConfirmationOperationTypeEnum.PLAY_CARD, "装备武器", true, false, true, false),
    PLAY_HERO(ConfirmationOperationTypeEnum.PLAY_CARD, "打出英雄牌", true, false, true, true),
    PLAY_LOCATION(ConfirmationOperationTypeEnum.PLAY_CARD, "打出地标", true, false, true, false),
    ATTACK_MINION(ConfirmationOperationTypeEnum.ATTACK_AND_POWER, "随从攻击", true, false, true, true),
    ATTACK_HERO(ConfirmationOperationTypeEnum.ATTACK_AND_POWER, "英雄攻击", true, false, true, true),
    USE_POWER(
        ConfirmationOperationTypeEnum.ATTACK_AND_POWER,
        "使用英雄技能",
        true,
        true,
        true,
        true,
        settingsId = "use_hero_power"
    ),
    USE_LOCATION(ConfirmationOperationTypeEnum.ATTACK_AND_POWER, "激活地标", true, true, true, true),
    USE_MINION_ABILITY(ConfirmationOperationTypeEnum.ATTACK_AND_POWER, "发动随从能力", true, false, true, true),
    LAUNCH_STARSHIP(ConfirmationOperationTypeEnum.ATTACK_AND_POWER, "发射星舰", true, false),
    TRADE_CARD(ConfirmationOperationTypeEnum.PLAY_CARD, "交易手牌", true, false, true, false),
    FORGE_CARD(ConfirmationOperationTypeEnum.PLAY_CARD, "锻造手牌", true, false, true, false),
    START_MATCHING(
        ConfirmationOperationTypeEnum.MATCHING,
        "传统对战匹配",
        false,
        true,
        settingsId = "constructed_matching"
    ),
    START_MATCHING_BACON(
        ConfirmationOperationTypeEnum.MATCHING,
        "酒馆战棋匹配",
        false,
        true,
        settingsId = "battlegrounds_matching"
    ),
    SEND_EMOTE_THANKS(ConfirmationOperationTypeEnum.EMOTE, "发送感谢表情", false, true),
    SEND_EMOTE_PRAISE(ConfirmationOperationTypeEnum.EMOTE, "发送称赞表情", false, true),
    SEND_EMOTE_GREET(ConfirmationOperationTypeEnum.EMOTE, "发送问候表情", false, true),
    SEND_EMOTE_THREATEN(ConfirmationOperationTypeEnum.EMOTE, "发送威胁表情", false, true),
    SEND_EMOTE_ERROR(ConfirmationOperationTypeEnum.EMOTE, "发送失误表情", false, true),
    SEND_EMOTE_WONDER(ConfirmationOperationTypeEnum.EMOTE, "发送惊叹表情", false, true),
    TURN_START(ConfirmationOperationTypeEnum.GAME_FLOW, "我方回合开始", false, false, true),
    END_TURN(ConfirmationOperationTypeEnum.GAME_FLOW, "结束回合", true, true, true),
    DISCOVER_READY(
        ConfirmationOperationTypeEnum.GAME_FLOW,
        "发现就绪",
        false,
        false,
        true,
    ),
    CHOOSE_ONE_READY(ConfirmationOperationTypeEnum.GAME_FLOW, "抉择就绪", false, false, true),
    CHOOSE(ConfirmationOperationTypeEnum.GAME_FLOW, "完成选择", true, true),
    MULLIGAN_READY(ConfirmationOperationTypeEnum.GAME_FLOW, "换牌就绪", false, false, true),
    MULLIGAN(ConfirmationOperationTypeEnum.GAME_FLOW, "完成换牌", true, true),
    CONCEDE(ConfirmationOperationTypeEnum.GAME_FLOW, "认输", true, false),
    BUY(ConfirmationOperationTypeEnum.TAVERN, "酒馆购买", true, false),
    SELL(ConfirmationOperationTypeEnum.TAVERN, "酒馆出售", true, false),
    REFRESH(ConfirmationOperationTypeEnum.TAVERN, "酒馆刷新", true, false, true),
    FREEZE(ConfirmationOperationTypeEnum.TAVERN, "酒馆冻结", true, false, true),
    UPGRADE_TAVERN(ConfirmationOperationTypeEnum.TAVERN, "酒馆升级", true, false, true),
    ACTIVATE_TAVERN_BUTTON(ConfirmationOperationTypeEnum.TAVERN, "酒馆机制按钮", true, false, true),
    MOVE_MINION(ConfirmationOperationTypeEnum.TAVERN, "酒馆随从移动", true, false),
    TRINKET_READY(
        ConfirmationOperationTypeEnum.TAVERN,
        "饰品选择就绪",
        false,
        false,
        true,
    ),
    CHOOSE_TRINKET(ConfirmationOperationTypeEnum.TAVERN, "完成饰品购买", true, true),
    SELECT_HERO(ConfirmationOperationTypeEnum.TAVERN, "酒馆战棋英雄选择", true, false, true),
    GAME_ACTION(ConfirmationOperationTypeEnum.GAME_FLOW, "其他对局操作", true, false);

    val canEditLogConfirmation: Boolean
        get() = supportsLog && type != ConfirmationOperationTypeEnum.NAVIGATION

    fun rejection(options: ConfirmationOptions): String? = when {
        options.log == true && !supportsLog -> "此操作不支持日志确认：$name"
        options.visual == true && !supportsVisual -> "此操作不支持视觉确认：$name"
        else -> null
    }

    fun supported(options: ConfirmationOptions): ConfirmationOptions = options.copy(
        log = if (supportsLog) options.log else false,
        visual = if (supportsVisual) options.visual else false,
    )

    fun supported(options: InteractionOptions): InteractionOptions = options.copy(
        sourceReadiness = if (supportsReadiness) options.sourceReadiness else InputReadinessPolicyEnum.IGNORE,
        checkTarget = if (supportsTarget) options.checkTarget else false,
        checkIdentity = if (supportsIdentity) options.checkIdentity else false,
    )

    val settingsId: String = settingsId ?: name.lowercase(Locale.ROOT)

    override fun toString(): String = label

    val isEmote: Boolean get() = type == ConfirmationOperationTypeEnum.EMOTE

    /**
     * 出牌和攻击可独立确认来源身份。
     */
    val supportsIdentity: Boolean
        get() = name.startsWith("PLAY_") || this == ATTACK_MINION || this == ATTACK_HERO

    companion object {
        fun forEmote(emote: EmoteEnum): ConfirmationOperationEnum = valueOf("SEND_EMOTE_${emote.name}")

        fun of(action: GameAction, snapshot: GameSnapshot, playerId: Int): ConfirmationOperationEnum = when (action) {
            is GameAction.Trade -> TRADE_CARD
            is GameAction.Forge -> FORGE_CARD
            is GameAction.SendEmote -> forEmote(action.emote)
            is GameAction.PlayCard -> when (snapshot.entities[action.entityId]?.cardType) {
                CardTypeEnum.MINION -> PLAY_MINION
                CardTypeEnum.SPELL, CardTypeEnum.BATTLEGROUND_SPELL -> PLAY_SPELL
                CardTypeEnum.WEAPON -> PLAY_WEAPON
                CardTypeEnum.HERO -> PLAY_HERO
                CardTypeEnum.LOCATION -> PLAY_LOCATION
                else -> GAME_ACTION
            }

            is GameAction.Attack -> if (snapshot.entities[action.attackerId]?.cardType == CardTypeEnum.HERO) ATTACK_HERO else ATTACK_MINION
            is GameAction.UsePower -> when {
                snapshot.entities[action.entityId]?.isLaunchpad == true -> LAUNCH_STARSHIP
                action.abilityEntityId != null || snapshot.entities[action.entityId]?.cardType == CardTypeEnum.MINION -> USE_MINION_ABILITY
                snapshot.entities[action.entityId]?.cardType == CardTypeEnum.LOCATION -> USE_LOCATION
                else -> USE_POWER
            }

            is GameAction.EndTurn -> END_TURN
            is GameAction.Choose -> {
                val choice = ChoiceView.choice(snapshot, playerId, action.choiceId)
                when {
                    choice.isTimewarpedTavern -> BUY
                    choice.isTrinketSelection -> CHOOSE_TRINKET
                    else -> CHOOSE
                }
            }

            is GameAction.Mulligan -> MULLIGAN
            is GameAction.Concede -> CONCEDE
            is GameAction.Buy -> BUY
            is GameAction.Sell -> SELL
            is GameAction.Refresh -> REFRESH
            is GameAction.Freeze -> FREEZE
            is GameAction.UpgradeTavern -> UPGRADE_TAVERN
            is GameAction.ActivateTavernButton -> ACTIVATE_TAVERN_BUTTON
            is GameAction.MoveMinion -> MOVE_MINION
            is GameAction.SelectHero -> SELECT_HERO
        }
    }
}

/**
 * 每项操作独立保存的默认确认策略
 * @author 肖嘉威
 * @date 2026/10/28 21:23
 */
data class OperationDefaults(
    val log: Boolean,
    val visual: Boolean,
    val sourceReadiness: InputReadinessPolicyEnum = InputReadinessPolicyEnum.IGNORE,
    val checkTarget: Boolean = false,
    val readinessTimeoutMillis: Long = 1500,
    val targetTimeoutMillis: Long = 1000,
    val logTimeoutMillis: Long,
    val checkIdentity: Boolean = false,
)
