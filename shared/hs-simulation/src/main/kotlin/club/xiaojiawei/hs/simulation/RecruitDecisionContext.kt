package club.xiaojiawei.hs.simulation

import club.xiaojiawei.hs.api.*
import club.xiaojiawei.hs.log.GameHistory
import club.xiaojiawei.hs.sdk.*
import club.xiaojiawei.hs.sdk.cards.SimEntity
import club.xiaojiawei.hs.sdk.cards.SimulationSession
import club.xiaojiawei.hs.sdk.cards.SimulationState
import java.time.Instant

/**
 * 将招募分支的当前局面及候选动作交给离线策略
 * @author 肖嘉威
 * @date 2026/11/22 03:04
 */
internal fun SimulationState.recruitDecisionContext(
    version: StateVersion,
    actions: List<GameAction>,
    decisionId: DecisionId,
    cancellation: Cancellation = Cancellation.NONE,
    choice: ChoiceSnapshot? = null,
    planningBase: SimulationSession? = null,
): DecisionContext {
    val recruit = requireNotNull(recruit)
    val snapshots = entities.values.associate { entity ->
        val id = recruit.actionId(entity.ref)
        id to EntitySnapshot(id, entity.cardId, null, entity.strategyTags())
    }
    val offer = choice?.let { request ->
        val legal = actions.filterIsInstance<GameAction.Choose>().filter { it.choiceId == request.id }
            .map { it.entityIds.single() }.toSet()
        ChoiceSnapshot(
            request.id, request.playerId, request.sourceEntityId, request.offeredEntityIds.filter(legal::contains),
            request.chosenEntityIds, request.minChoices, request.maxChoices, request.status, request.metadata
        )
    }
    val snapshot = GameSnapshot(
        version, snapshots, currentPlayerId, step, SyncStatusEnum.SYNCHRONIZED,
        listOfNotNull(offer).associateBy { it.key }, OptionsSnapshot.unavailable(), "GT_BATTLEGROUNDS", recruit.playerId
    )
    val observation = GameObservation(
        version.revision, snapshot, GameHistory.empty(version.sessionId, version.epoch),
        VisualObservation.unavailable("离线招募"), recruit.playerId,
        simulatedActions = if (offer == null) actions else emptyList()
    )
    return DecisionContext(
        if (offer == null) RequestKindEnum.TURN else RequestKindEnum.CHOICE, snapshot,
        recruit.playerId, decisionId, offer?.id, Instant.MAX, cancellation, emptyMap(), observation = observation,
        planningBase = planningBase
    )
}

private fun SimEntity.strategyTags(): Map<String, String> {
    val knownRaces = races ?: return tags
    if (knownRaces.isEmpty()) return tags
    return buildMap {
        putAll(tags)
        knownRaces.singleOrNull()?.let { putIfAbsent("CARDRACE", it.name) }
        for (race in knownRaces) {
            val subset = if (race == CardRaceEnum.MECHANICAL) "MECH" else race.name
            putIfAbsent("BACON_SUBSET_$subset", "1")
        }
    }
}
