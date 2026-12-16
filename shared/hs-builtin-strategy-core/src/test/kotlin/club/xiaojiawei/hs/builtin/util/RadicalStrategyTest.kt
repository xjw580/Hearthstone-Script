package club.xiaojiawei.hs.builtin.util

import club.xiaojiawei.hs.api.*
import club.xiaojiawei.hs.builtin.strategy.constructed.BasicStrategySession
import club.xiaojiawei.hs.builtin.util.RadicalSettings.*
import club.xiaojiawei.hs.sdk.Cancellation
import club.xiaojiawei.hs.sdk.Decision
import club.xiaojiawei.hs.sdk.DecisionContext
import club.xiaojiawei.hs.sdk.RequestKindEnum
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.time.Instant
import kotlin.random.Random

/**
 * 验证起手换牌、目标偏好和手牌资源分配
 * @author 肖嘉威
 * @date 2026/12/16 00:06
 */
class RadicalStrategyTest {
    private fun card(id: Int, cost: Int, type: String = "MINION", player: Int = 1, code: String = "TEST_$id") =
        EntitySnapshot(id, code, "", mapOf("COST" to "$cost", "CARDTYPE" to type, "CONTROLLER" to "$player"))

    private val settings = RadicalSettings(
        true, listOf(
            CardGroup(
                "测试", cards = listOf(
                    CardWeight("TEST_%", changeWeight = -1.0),
                    CardWeight("test_2", changeWeight = 1.0),
                    CardWeight("GAME_005", changeWeight = -1.0)
                )
            )
        )
    )

    @ParameterizedTest
    @CsvSource(
        "TEST_1,1,false,true",
        "TEST_2,4,true,false",
        "GAME_005,4,false,false",
        "OTHER,2,false,false",
        "OTHER,3,true,true"
    )
    fun mulliganUsesConfiguredWeightBeforeCost(code: String, cost: Int, standard: Boolean, custom: Boolean) {
        val candidate = card(1, cost, code = code)
        assertEquals(standard, RadicalSettings().replace(candidate))
        assertEquals(custom, settings.replace(candidate))
    }

    @Test
    fun preservesWeightsAndGroupOrderOnReload() {
        assertEquals(settings, RadicalSettings.parse(settings.values()).getOrThrow())
    }

    @ParameterizedTest
    @CsvSource(
        "POINT_MY_HERO,1,HERO,UNKNOWN,true",
        "POINT_MY_HERO,2,HERO,UNKNOWN,false",
        "POINT_RIVAL_MINION,2,HERO,DAMAGE,false",
        "POINT_RIVAL_MINION,2,MINION,UNKNOWN,true",
        "POINT_MINION,1,MINION,BUFF,true",
        "POINT_MINION,2,MINION,BUFF,false",
        "POINT_HERO,2,HERO,DAMAGE,true",
        "POINT_HERO,1,HERO,DAMAGE,false"
    )
    fun filtersBySideAndType(rule: TargetEnum, owner: Int, type: String, effect: EffectEnum, matches: Boolean) {
        assertEquals(matches, RadicalTargets.matches(rule, card(5, 0, type, owner), 1, effect, false))
    }

    @Test
    fun onlyUntargetedActionCanOmitTarget() {
        val allowed = TargetEnum.entries.filter { RadicalTargets.matches(it, null, 1, EffectEnum.UNKNOWN, false) }
        assertEquals(listOf(TargetEnum.NO_POINT), allowed)
    }

    @Test
    fun plannerKeepsFirstEqualScoringCard() {
        val candidates = listOf(card(1, 2), card(2, 2))
        assertEquals(candidates.take(1), RadicalPlanner.hand(candidates, 2, 1, settings).cards)
    }

    @Test
    fun fullBoardAllowsSpellsAndMagneticAttachments() {
        val cards = listOf(card(1, 2), card(2, 1, "SPELL"), card(3, 1))
        assertEquals(listOf(2, 3), RadicalPlanner.hand(cards, 4, 0, settings, setOf(3)).cards.map { it.id })
    }

    @Test
    fun plannerMaximizesScoreWithoutExceedingMana() {
        val cards = listOf(card(1, 3), card(2, 2), card(3, 1))
        val plan = RadicalPlanner.hand(cards, 3, 2, settings)
        assertEquals(listOf(2, 3), plan.cards.map { it.id })
        assertEquals(5.0, plan.score)
        assertTrue(RadicalPlanner.hand(cards, 0, 7, settings).cards.isEmpty())
    }

    @Test
    fun waitsWithoutAuthorizationAndRejectsDecisionsAfterClosing() {
        val state = GameSnapshot(
            StateVersion("test", 1, 1),
            emptyMap(),
            1,
            "MAIN_ACTION",
            SyncStatusEnum.SYNCHRONIZED,
            emptyMap()
        )
        val request =
            DecisionContext(RequestKindEnum.TURN, state, 1, "turn", null, Instant.MAX, Cancellation.NONE, emptyMap())
        val session = BasicStrategySession(random = Random(7))
        session.use { assertInstanceOf(Decision.Wait::class.java, it.decide(request)) }
        assertThrows(IllegalStateException::class.java) { session.decide(request) }
    }
}
