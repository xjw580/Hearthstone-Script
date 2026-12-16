package club.xiaojiawei.hs.sdk.cards

import club.xiaojiawei.hs.api.CardId
import club.xiaojiawei.hs.api.PlayerId
import club.xiaojiawei.hs.api.StateVersion
import kotlin.random.Random

/**
 * 酒馆选将结束时确定的英雄及其开局属性
 * @author 肖嘉威
 * @date 2026/12/2 02:57
 */
data class TavernStartingHero(
    /**
     * 玩家选定的英雄卡号。
     */
    val cardId: CardId,
    /**
     * 本局初始英雄技能的卡号。
     */
    val powerId: CardId,
    /**
     * 英雄的实际初始生命值，包含选将时已计入的生命加成。
     */
    val health: Int,
    /**
     * 当前大厅分配给英雄的初始护甲。
     */
    val armor: Int,
)

/**
 * 在常规单人酒馆选将结束时创建全部八名玩家的首轮招募状态。pool 包含本局可用卡及尚未上架的全部库存。
 * origin 标识这批模拟状态的来源，shopkeeperId 与所有玩家编号须不同。规则集须提供所选英雄技能。
 * 从大厅状态为每人执行 StartRecruit。伊特努丝的首轮需要回答大型时空扭曲货架请求，
 * 以 chronum 提供时光标记数，cards 提供除离开选项外按顺序排列的商品卡号，以逗号分隔。
 * 当实际售价与卡库印刷值不同时，以 costs 提供同一顺序的售价列表。
 */
fun TavernMatchmaking.initialRecruits(
    origin: StateVersion, heroes: Map<PlayerId, TavernStartingHero>, shopkeeperId: PlayerId,
    pool: TavernPool, rules: RuleSet, seed: Long = 0,
): TavernLobbyRecruits {
    require(round == 1 && heroes.keys == opponents.keys && pool.reservations.isEmpty())
    require(shopkeeperId > 0 && shopkeeperId !in heroes)
    val random = Random(seed)
    val states = opponents.keys.sorted().map { player ->
        val selected = heroes.getValue(player)
        require(selected.health > 0 && selected.armor >= 0 && selected.cardId.isNotBlank())
        val power = requireNotNull(rules[selected.powerId]) { "缺少英雄技能规则：${selected.powerId}" }
        require(power.baseTags["CARDTYPE"] == "HERO_POWER")
        val entities = mutableMapOf<SimEntityRef, SimEntity>()
        var abilityId = 1L
        fun add(id: Int, type: String, card: CardId? = null, tags: Map<String, String> = emptyMap(),
                abilities: List<AbilityDefinition> = emptyList(), controller: PlayerId = player) {
            val ref = SimEntityRef.Generated(id.toLong())
            val base = mapOf("ENTITY_ID" to id.toString(), "CONTROLLER" to controller.toString(),
                "CARDTYPE" to type, "ZONE" to "PLAY", "ZONE_POSITION" to "0")
            entities[ref] = SimEntity(ref, card, base + tags, abilities.map {
                val instance = abilityId++
                AbilityInstance(instance, it, ref, acquiredOrder = instance)
            })
        }
        add(1, "GAME", tags = mapOf("TURN" to "1", "STEP" to "MAIN_READY", "NEXT_STEP" to "MAIN_START_TRIGGERS",
            "BACON_IN_COMBAT_PHASE" to "0", "ALLOW_MOVE_MINION" to "1"))
        add(2, "PLAYER", tags = mapOf("PLAYER_ID" to player.toString(), "HERO_ENTITY" to "3", "PLAYSTATE" to "PLAYING",
            "TURN" to "1", "NEXT_OPPONENT_PLAYER_ID" to opponents.getValue(player).toString(), "PLAYER_TECH_LEVEL" to "1",
            "SIM_TAVERN_SPELLS_FROM_OPENING" to "1",
            "BACON_MAX_PLAYER_TECH_LEVEL" to "6", "MAXHANDSIZE" to "10", "RESOURCES" to "3", "RESOURCES_USED" to "0",
            "TEMP_RESOURCES" to "0", "MAXRESOURCES" to "99", "3148" to "10", "2878" to "0", "NUM_OPTIONS_PLAYED_THIS_TURN" to "0",
            "BACON_GOLDEN_MINIONS_PLAYED" to "0"))
        add(3, "HERO", selected.cardId, mapOf("PLAYER_ID" to player.toString(), "HEALTH" to selected.health.toString(),
            "ARMOR" to selected.armor.toString(), "ATK" to "0", "DAMAGE" to "0", "PLAYER_TECH_LEVEL" to "1", "HERO_POWER_ENTITY" to "4"))
        add(4, "HERO_POWER", selected.powerId, power.baseTags + mapOf("CREATOR" to "3", "EXHAUSTED" to "0",
            "HEROPOWER_ACTIVATIONS_THIS_TURN" to "0"), power.abilities)
        add(5, "PLAYER", tags = mapOf("PLAYER_ID" to shopkeeperId.toString(), "BACON_DUMMY_PLAYER" to "1"), controller = shopkeeperId)
        add(6, "MOVE_MINION_HOVER_TARGET", "TB_BaconShop_DragSell")
        add(7, "GAME_MODE_BUTTON", "TB_BaconShop_8p_Reroll_Button", mapOf("COST" to pool.refreshCost.toString()))
        add(8, "GAME_MODE_BUTTON", "TB_BaconShopLockAll_Button", mapOf("COST" to "0"))
        add(9, "GAME_MODE_BUTTON", "TB_BaconShopTechUp02_Button", mapOf("COST" to "5", "TECH_LEVEL" to "2"))
        val activated = if (power.abilities.any { it.kind == AbilityKindEnum.ACTIVATED }) setOf(4) else emptySet()
        val recruit = RecruitState(player, shopkeeperId, 0, null, shopButtons = setOf(6, 7, 8, 9), pool = pool, heroPowers = activated)
        SimulationState(origin, entities, player, "MAIN_READY", 1, nextEntityId = 10, nextAbilityId = abilityId,
            randomState = random.nextLong(), recruit = recruit)
    }
    return TavernLobbyRecruits.from(states)
}
