package club.xiaojiawei.hs.api

/**
 * 说明回合动作视图不可用，或尚有可用客户端选项未映射的原因。
 * 诊断信息不授予执行权限；COMPLETE 且无动作也不代表应当结束回合。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class ActionCoverage private constructor(val status: StatusEnum, issues: List<Issue>) {
    /**
     * 动作视图对客户端选项的覆盖状态。
     */
    enum class StatusEnum { COMPLETE, PARTIAL, UNAVAILABLE }
    /**
     * 动作视图不可用或客户端选项未映射的原因。
     */
    enum class ReasonEnum {
        NOT_TURN_REQUEST, OPTIONS_UNAVAILABLE, OPTIONS_PENDING, OPTIONS_STALE, OPTIONS_VERSION_MISMATCH,
        STATE_NOT_SYNCHRONIZED, NOT_CURRENT_PLAYER, NOT_ACTION_STEP, NOT_RECRUIT_PHASE, CHOICE_PENDING,
        UNKNOWN_POWER_KEYWORD, UNSUPPORTED_POWER_KEYWORD, UNSUPPORTED_OPTION_TYPE, UNSUPPORTED_SUB_OPTIONS,
        MISSING_SOURCE, SOURCE_NOT_CONTROLLED, MISSING_TARGET, UNSUPPORTED_ACTION_SHAPE, NO_ACCEPTED_TARGETS
    }

    /**
     * 空索引表示请求或状态问题；非空索引是协议列表索引。
     */
    data class Issue(val reason: ReasonEnum, val optionIndex: Int?, val targetIndex: Int?) {
        init {
            optionIndex?.let { ApiChecks.nonNegative(it, "optionIndex") }
            targetIndex?.let {
                ApiChecks.nonNegative(it, "targetIndex")
                require(optionIndex != null) { "target issue requires an option index" }
            }
        }
    }

    /**
     * 当前动作视图的覆盖问题。
     */
    val issues: List<Issue> = ApiChecks.immutableList(issues)

    /**
     * 候选是否完整。客户端观测按选项包判断，离线模拟按分支返回的候选集合判断。
     */
    val complete: Boolean
        get() = status == StatusEnum.COMPLETE
    /**
     * 是否存在尚未映射的客户端选项。
     */
    val hasUnmappedOptions: Boolean
        get() = status == StatusEnum.PARTIAL

    /**
     * 判断覆盖问题中是否包含指定原因。
     */
    fun hasReason(reason: ReasonEnum): Boolean = issues.any { it.reason == reason }

    companion object {
        internal fun complete() = ActionCoverage(StatusEnum.COMPLETE, emptyList())

        internal fun notRequested(): ActionCoverage =
            ActionCoverage(StatusEnum.UNAVAILABLE, listOf(Issue(ReasonEnum.NOT_TURN_REQUEST, null, null)))

        internal fun inspect(state: GameSnapshot, playerId: PlayerId): ActionCoverage {
            val issues = ArrayList<Issue>()
            val packet = state.options
            when (packet.availability) {
                OptionsSnapshot.AvailabilityEnum.UNAVAILABLE -> issues.add(global(ReasonEnum.OPTIONS_UNAVAILABLE))
                OptionsSnapshot.AvailabilityEnum.PENDING -> issues.add(global(ReasonEnum.OPTIONS_PENDING))
                OptionsSnapshot.AvailabilityEnum.STALE -> issues.add(global(ReasonEnum.OPTIONS_STALE))
                OptionsSnapshot.AvailabilityEnum.AVAILABLE -> if (!LegalActions.hasCurrentOptions(state)) issues.add(
                    global(
                        ReasonEnum.OPTIONS_VERSION_MISMATCH
                    )
                )
            }
            if (state.syncStatus != SyncStatusEnum.SYNCHRONIZED) issues.add(global(ReasonEnum.STATE_NOT_SYNCHRONIZED))
            if (state.currentPlayerId != playerId) issues.add(global(ReasonEnum.NOT_CURRENT_PLAYER))
            if (state.step != "MAIN_ACTION") issues.add(global(ReasonEnum.NOT_ACTION_STEP))
            if (state.gameType == "GT_BATTLEGROUNDS" && state.battlegrounds(playerId).phase != BattlegroundsView.PhaseEnum.RECRUIT)
                issues.add(global(ReasonEnum.NOT_RECRUIT_PHASE))
            if (LegalActions.hasBlockingChoice(state, playerId)) issues.add(global(ReasonEnum.CHOICE_PENDING))
            if (issues.isNotEmpty()) return ActionCoverage(StatusEnum.UNAVAILABLE, issues)
            packet.options.forEach { inspectOption(state, playerId, it, issues) }
            return ActionCoverage(if (issues.isEmpty()) StatusEnum.COMPLETE else StatusEnum.PARTIAL, issues)
        }

        private fun inspectOption(
            state: GameSnapshot,
            playerId: PlayerId,
            option: OptionsSnapshot.Option,
            issues: MutableList<Issue>
        ) {
            if (option.error != "NONE") return
            if (state.gameType == "GT_BATTLEGROUNDS") {
                // 商品自身的 POWER 不是购买权限；购买须由 DragBuy 按钮提供可用目标。
                val source = state.entities[option.entityId]
                val shop = state.battlegrounds(playerId).shop
                if (shop.any { it.id == source?.id }) return
                if (source?.cardType == CardTypeEnum.MINION && source.zone == ZoneEnum.PLAY &&
                    source.isControlledBy(playerId) && source.isInteractableObject &&
                    option.powerKeyword == null
                ) {
                    val pair = BattlegroundsActions.logActivationPair(state, option)
                    if (pair?.first === option) return
                    if (pair == null) {
                        add(issues, option, ReasonEnum.UNKNOWN_POWER_KEYWORD)
                        return
                    }
                }
                if (LegalActions.mapOption(state, playerId, option).isEmpty()) add(
                    issues,
                    option,
                    ReasonEnum.UNSUPPORTED_ACTION_SHAPE
                )
                return
            }
            if (option.subOptions.isNotEmpty()) {
                if (LegalActions.mapOption(state, playerId, option).isEmpty()) add(
                    issues,
                    option,
                    ReasonEnum.UNSUPPORTED_SUB_OPTIONS
                )
                return
            }
            if (option.type == "END_TURN") {
                if (LegalActions.mapOption(state, playerId, option).isEmpty()) add(
                    issues,
                    option,
                    ReasonEnum.UNSUPPORTED_ACTION_SHAPE
                )
                return
            }
            if (option.type != "POWER") {
                add(issues, option, ReasonEnum.UNSUPPORTED_OPTION_TYPE); return
            }
            if (LegalActions.mapOption(state, playerId, option).any { it is GameAction.Trade || it is GameAction.Forge }) return
            if (option.powerKeyword == null && !LegalActions.ordinaryPower(state, option)) {
                add(issues, option, ReasonEnum.UNKNOWN_POWER_KEYWORD); return
            }
            if (option.powerKeyword != null && option.powerKeyword != 0) {
                add(issues, option, ReasonEnum.UNSUPPORTED_POWER_KEYWORD); return
            }
            val source = option.entityId?.let { state.entities[it] }
            if (source == null) {
                add(issues, option, ReasonEnum.MISSING_SOURCE); return
            }
            if (!source.isControlledBy(playerId)) {
                add(issues, option, ReasonEnum.SOURCE_NOT_CONTROLLED); return
            }
            if (option.targets.isEmpty()) {
                if (LegalActions.mapOption(state, playerId, option).isEmpty()) add(
                    issues,
                    option,
                    ReasonEnum.UNSUPPORTED_ACTION_SHAPE
                )
                return
            }
            var acceptedTarget = false
            for (target in option.targets) {
                if (target.error != "NONE") continue
                acceptedTarget = true
                if (target.entityId == null || !state.entities.containsKey(target.entityId)) {
                    issues.add(Issue(ReasonEnum.MISSING_TARGET, option.index, target.index))
                } else {
                    val single = OptionsSnapshot.Option(
                        option.index, option.type, option.entityId, option.rawEntity,
                        option.error, option.errorParam, listOf(target), emptyList(), option.powerKeyword
                    )
                    if (LegalActions.mapOption(state, playerId, single)
                            .isEmpty()
                    ) issues.add(Issue(ReasonEnum.UNSUPPORTED_ACTION_SHAPE, option.index, target.index))
                }
            }
            if (!acceptedTarget) add(issues, option, ReasonEnum.NO_ACCEPTED_TARGETS)
        }

        private fun global(reason: ReasonEnum): Issue = Issue(reason, null, null)
        private fun add(issues: MutableList<Issue>, option: OptionsSnapshot.Option, reason: ReasonEnum) {
            issues.add(Issue(reason, option.index, null))
        }
    }
}
