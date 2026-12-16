package club.xiaojiawei.hs.api

/**
 * 酒馆战棋的只读玩家视角。使用宿主已发布的 PowerTaskList 状态，不混入提前到达的服务端结算。
 * 阶段只描述日志进度，不代表某个鼠标动作此刻可以执行。
 * 战斗中的实体是当前战斗观测，不能当作招募阵容的永久变更。
 * @author 肖嘉威
 * @date 2026/10/25
 */
class BattlegroundsView(val snapshot: GameSnapshot, val playerId: PlayerId) {
    /**
     * 根据日志观测得到的酒馆战棋阶段。
     */
    enum class PhaseEnum { UNKNOWN, HERO_SELECTION, RECRUIT, COMBAT, FINISHED }

    private val player = snapshot.player(playerId)

    /**
     * 当前快照是否属于酒馆战棋。
     */
    val isBattlegrounds: Boolean
        get() = snapshot.gameType == "GT_BATTLEGROUNDS"

    /**
     * 根据已观测日志推断的酒馆阶段；证据不足时为 UNKNOWN。
     */
    val phase: PhaseEnum
        get() {
            if (!isBattlegrounds) return PhaseEnum.UNKNOWN
            val game = snapshot.gameEntity
            if (player.playState in TERMINAL_PLAY_STATES ||
                snapshot.step == "FINAL_GAMEOVER" || game?.tags?.get("STATE") == "COMPLETE"
            ) return PhaseEnum.FINISHED
            when (game?.takeIf { "BACON_IN_COMBAT_PHASE" in it.tags }?.booleanTag("BACON_IN_COMBAT_PHASE")) {
                true -> return if (snapshot.recoveredRecruitPlayerId == playerId) PhaseEnum.RECRUIT else PhaseEnum.COMBAT
                false -> return PhaseEnum.RECRUIT
                null -> {
                    if (snapshot.step.contains("MULLIGAN") || heroChoice != null) return PhaseEnum.HERO_SELECTION
                    // 首次招募前日志尚未写过 combat=0；MAIN_ACTION 与我方当前回合共同给出首轮招募证据。
                    if (snapshot.step == "MAIN_ACTION" && snapshot.currentPlayerId == playerId) return PhaseEnum.RECRUIT
                }
            }
            return PhaseEnum.UNKNOWN
        }

    /**
     * 酒馆的 MULLIGAN 是选一名英雄，不能按普通对战换牌解释。
     */
    val heroChoice: ChoiceSnapshot?
        get() {
            val matches = snapshot.choices.values.filter { choice ->
                isBattlegrounds && choice.playerId == playerId && choice.status == ChoiceStatusEnum.OFFERED &&
                        choice.kind == ChoiceKindEnum.MULLIGAN && choice.minChoices == 1 && choice.maxChoices == 1 &&
                        choice.offeredEntityIds.isNotEmpty() && choice.offeredEntityIds.all {
                    snapshot.entities[it]?.cardType == CardTypeEnum.HERO
                }
            }
            check(matches.size <= 1) { "玩家 $playerId 存在多个选英雄请求" }
            return matches.firstOrNull()
        }

    /**
     * 当前玩家场上的英雄；未观测时为 null。
     */
    val hero: EntitySnapshot?
        get() = player.hero

    /**
     * 当前玩家的手牌。
     */
    val hand: EntityList
        get() = player.hand

    /**
     * 当前玩家场上的随从。
     */
    val minions: EntityList
        get() = player.minions

    /**
     * 玩家的酒馆等级，未观测时为 0。
     */
    val tavernTier: Int
        get() = playerNumber("PLAYER_TECH_LEVEL") ?: 0

    /**
     * 玩家实体记录的回合数。
     */
    val recruitTurn: Int
        get() = player.turn

    /**
     * 英雄实体记录的三连次数，未观测时为 0。
     */
    val triples: Int
        get() = hero?.intTag("PLAYER_TRIPLES") ?: 0

    /**
     * 玩家的原始对局状态，未观测时为空字符串。
     */
    val playState: String
        get() = player.playState

    /**
     * 可用金币，包含出售随从等方式获得的临时金币。
     */
    val gold: Int
        get() = player.availableResources

    /**
     * 玩家时光标记总额扣除已消费标记后的余额。总额尚未观测时返回 null。
     */
    val chronum: Int?
        get() = player.entity?.let { BattlegroundsActions.chronum(it.tags) }

    /**
     * 对局实体是否已标记正在访问时空扭曲酒馆；进入或离开的动画期间可能尚无选择请求。
     */
    val isTimewarpInProgress: Boolean
        get() = snapshot.gameEntity?.tags?.let { (it["BACON_ALT_TAVERN_IN_PROGRESS"] ?: it["4451"]) == "1" } == true

    /**
     * 酒保是承载商店和临时战斗阵容的协议玩家，不是大厅中的真实对手。
     */
    val bartender: PlayerView?
        get() {
            val matches = snapshot.entities.values.filter {
                it.cardType == CardTypeEnum.PLAYER && it.booleanTag("BACON_DUMMY_PLAYER")
            }
            check(matches.size <= 1) { "酒馆快照存在多个酒保玩家实体" }
            val id = matches.firstOrNull()?.intTag("PLAYER_ID")?.takeIf { it > 0 } ?: return null
            return snapshot.player(id)
        }

    /**
     * 当前可枚举的商店商品。非招募期、未观测到酒保或商店无商品时返回空列表。
     */
    val shop: EntityList
        get() {
            if (phase != PhaseEnum.RECRUIT) return EntityList.empty()
            val owner = bartender ?: return EntityList.empty()
            return owner.inZone(ZoneEnum.PLAY).filter {
                it.cardType == CardTypeEnum.MINION || it.cardType == CardTypeEnum.BATTLEGROUND_SPELL
            }
        }

    /**
     * 招募期是已公布的下一位对手；战斗期是当前战斗对手，不使用酒保的 PLAYER_ID。
     */
    val opponentPlayerId: PlayerId?
        get() = when (phase) {
            PhaseEnum.RECRUIT -> positive(playerNumber("NEXT_OPPONENT_PLAYER_ID"))
            PhaseEnum.COMBAT -> positive(bartender?.entity?.intTag("BACON_CURRENT_COMBAT_PLAYER_ID"))
            else -> null
        }

    /**
     * 招募期返回大厅英雄，战斗期返回在场英雄；两者可同时存在且实体编号不同。
     */
    val opponentHero: EntitySnapshot?
        get() {
            val id = opponentPlayerId ?: return null
            val zone = if (phase == PhaseEnum.COMBAT) ZoneEnum.PLAY else ZoneEnum.SETASIDE
            val matches = snapshot.entities.values.filter {
                it.cardType == CardTypeEnum.HERO && it.zone == zone &&
                        it.intTag("PLAYER_ID") == id
            }
            check(matches.size <= 1) { "酒馆玩家 $id 在 $zone 存在多个英雄实体" }
            return matches.firstOrNull()
        }

    private fun playerNumber(tag: String): Int? = player.entity?.intTag(tag)

    private fun positive(value: Int?): Int? =
        value?.takeIf { it > 0 }

    private companion object {
        val TERMINAL_PLAY_STATES = setOf("WON", "LOST", "TIED", "CONCEDED")
    }
}
