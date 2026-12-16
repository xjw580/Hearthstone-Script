package club.xiaojiawei.hs.simulation.resolution

import club.xiaojiawei.hs.api.StateVersion
import club.xiaojiawei.hs.sdk.cards.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource

/**
 * 验证模拟候选、行动资源和分支状态隔离
 * @author 肖嘉威
 * @date 2026/12/16 00:10
 */
class SimulationActionTest {
    private val rules = ruleSet("sample") { card("SAMPLE") {} }
    private val player = SimEntity(
        SimEntityRef.Observed(1), null, mapOf(
            "CARDTYPE" to "PLAYER", "PLAYER_ID" to "1", "RESOURCES" to "3",
            "RESOURCES_USED" to "1", "TEMP_RESOURCES" to "1"
        )
    )

    private fun minion(id: Int, owner: Int = 1, vararg tags: Pair<String, String>) =
        SimEntity(
            SimEntityRef.Observed(id), "SAMPLE", mapOf(
                "CARDTYPE" to "MINION", "CONTROLLER" to owner.toString(), "ZONE" to "PLAY",
                "ATK" to "2", "HEALTH" to "4", "DAMAGE" to "0", "EXHAUSTED" to "0",
                "NUM_ATTACKS_THIS_TURN" to "0", "ZONE_POSITION" to "1"
            ) + tags
        )

    private fun open(vararg entities: SimEntity, step: String = "MAIN_ACTION"): SimulationSession {
        val state = SimulationState(StateVersion("sample", 1, 1), entities.associateBy { it.ref }, 1, step, 1)
        return DefaultSimulationService().create(state, rules)
    }

    private fun SimulationSession.actions(owner: Int = 1): List<SimulationAction> =
        assertInstanceOf(CandidateResult.Available::class.java, candidates(owner)).actions

    @ParameterizedTest
    @CsvSource("0,0,1", "3,0,1", "4,0,0", "3,2,3", "3,6,7", "3,7,0")
    fun checksManaAndAllBoardPositions(cost: Int, count: Int, expected: Int) {
        val hand = minion(2, 1, "ZONE" to "HAND", "COST" to "$cost")
        val board = Array(count) { minion(it + 3, 1, "ZONE_POSITION" to "${it + 1}") }
        val game = open(player, hand, *board)
        val plays = game.actions().filterIsInstance<SimulationAction.PlayCard>()
        assertEquals((0 until expected).toList(), plays.map { it.position })
        assertTrue(plays.all { it.entity == hand.ref })
        assertEquals(SimulationAction.EndTurn(1), game.actions().last())
    }

    @ParameterizedTest
    @ValueSource(strings = ["FROZEN", "DORMANT", "CANT_ATTACK", "EXHAUSTED", "NUM_ATTACKS_THIS_TURN"])
    fun cannotAttackWhenUnavailable(tag: String) {
        val game = open(minion(2, 1, tag to "1"), minion(3, 2))
        assertEquals(listOf(SimulationAction.EndTurn(1)), game.actions())
    }

    @ParameterizedTest
    @ValueSource(strings = ["STEALTH", "IMMUNE", "DORMANT", "CANT_BE_ATTACKED"])
    fun untargetableTauntDoesNotProtectOtherEnemies(tag: String) {
        val attacker = minion(2)
        val target = minion(3, 2)
        val hidden = minion(4, 2, "TAUNT" to "1", tag to "1")
        assertEquals(
            listOf(SimulationAction.Attack(attacker.ref, target.ref)),
            open(attacker, target, hidden).actions().filterIsInstance<SimulationAction.Attack>()
        )
    }

    @Test
    fun visibleTauntIsTheOnlyAttackTarget() {
        val attacker = minion(2)
        val taunt = minion(3, 2, "TAUNT" to "1")
        val game = open(attacker, taunt, minion(4, 2))
        assertEquals(
            listOf(SimulationAction.Attack(attacker.ref, taunt.ref), SimulationAction.EndTurn(1)),
            game.actions()
        )
        assertTrue(game.actions(2).isEmpty())
        assertTrue(open(attacker, taunt, step = "MAIN_END").actions().isEmpty())
    }

    @Test
    fun forkResolvesCombatWithoutMutatingOriginal() {
        val attacker = minion(2)
        val target = minion(3, 2)
        val original = open(attacker, target)
        val branch = original.fork()
        val attack = branch.actions().filterIsInstance<SimulationAction.Attack>().single()
        val result = branch.resolve(attack)
        assertInstanceOf(ResolutionResult.Completed::class.java, result, result.toString())
        for (entity in listOf(attacker, target)) {
            assertEquals("2", branch.state.entities.getValue(entity.ref).tags["DAMAGE"])
            assertEquals("0", original.state.entities.getValue(entity.ref).tags["DAMAGE"])
        }
        assertEquals(listOf(SimulationAction.EndTurn(1)), branch.actions())
        assertTrue(attack in original.actions())
    }

    @Test
    fun unknownCostRequiresInformationInsteadOfFreePlay() {
        val game = open(player, minion(2, 1, "ZONE" to "HAND"))
        val pending = assertInstanceOf(CandidateResult.PendingInformation::class.java, game.candidates(1))
        assertTrue(pending.request.key.contains("COST"))
    }
}
