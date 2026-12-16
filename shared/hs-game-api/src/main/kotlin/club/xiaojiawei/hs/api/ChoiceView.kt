package club.xiaojiawei.hs.api

/**
 * 固定快照中请求的一次选择；缺失候选仍保留原协议槽位。
 * 结构完整不证明展示就绪、选择合法或宿主支持输入。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class ChoiceView private constructor(
    snapshot: GameSnapshot?,
    val playerId: PlayerId,
    private val expectedKind: ChoiceKindEnum,
    choiceId: ChoiceId?,
    requested: Boolean,
) {
    /**
     * 选择请求的结构完整性状态。
     */
    enum class StateEnum { NOT_REQUESTED, MISSING, AMBIGUOUS, INCOMPLETE, COMPLETE }

    /**
     * 选择请求缺少的信息或不满足的结构条件。
     */
    enum class IssueEnum {
        NOT_REQUESTED, OFFER_MISSING, AMBIGUOUS_OFFERS, WRONG_KIND, NOT_OFFERED,
        PARTIALLY_ANSWERED, EMPTY_CANDIDATES, INCOMPLETE_RANGE, MISSING_CANDIDATE, MISSING_SOURCE, MISSING_DARK_GIFT,
        MISSING_CANDIDATE_TYPE
    }

    /**
     * 一个协议候选槽位；实体或黑暗之赐尚未观测时可为空。
     */
    data class Candidate(val entityId: EntityId, val entity: EntitySnapshot?, val darkGift: EntitySnapshot? = null) {
        init {
            ApiChecks.positive(entityId, "entityId")
            require(entity == null || entity.id == entityId) { "candidate entity id does not match its slot" }
            require(darkGift == null || darkGift.id == entity?.darkGiftEntityId) { "dark gift does not match its candidate" }
        }
    }

    /**
     * 此视图所属的固定游戏快照。
     */
    val snapshot: GameSnapshot = java.util.Objects.requireNonNull(snapshot, "snapshot")!!
    private val observedOffer: ChoiceSnapshot?

    /**
     * 选择请求的结构完整性状态。
     */
    val state: StateEnum

    /**
     * 影响选择结构完整性的原因。
     */
    val issues: List<IssueEnum>

    /**
     * 按协议顺序排列的候选槽位，包含尚未解析的实体。
     */
    val candidateSlots: List<Candidate>

    /**
     * 已解析的候选实体，按协议顺序排列。
     */
    val candidates: EntityList

    /**
     * 酒馆普通单选的全部候选均已识别为饰品时为 true。决策前通过 prepare 等待候选就绪。
     */
    val isTrinketSelection: Boolean

    /**
     * 当前单选请求在酒保货架上展示时空扭曲商品，按协议顺序选择购买或离开。
     */
    val isTimewarpedTavern: Boolean
        get() = snapshot.gameType == "GT_BATTLEGROUNDS" && offer?.kind == ChoiceKindEnum.GENERAL &&
                offer?.minChoices == 1 && offer?.maxChoices == 1 &&
                (source?.tags?.let { (it["IS_SHOP_CHOICE"] ?: it["4480"]) == "1" } == true ||
                        candidates.any { it.cardId == BattlegroundsActions.LEAVE_TIMEWARP })

    init {
        ApiChecks.positive(playerId, "playerId")
        val problems = ArrayList<IssueEnum>()
        val offered =
            this.snapshot.choices.values.filter { it.playerId == playerId && it.status == ChoiceStatusEnum.OFFERED }
        observedOffer = if (!requested) null else if (choiceId != null) this.snapshot.choice(playerId, choiceId)
        else if (offered.size == 1) offered.first() else null
        val offer = observedOffer
        if (!requested) problems.add(IssueEnum.NOT_REQUESTED) else {
            if (offered.size > 1) problems.add(IssueEnum.AMBIGUOUS_OFFERS)
            if (offer == null) problems.add(IssueEnum.OFFER_MISSING) else {
                if (offer.kind != expectedKind) problems.add(IssueEnum.WRONG_KIND)
                if (offer.status != ChoiceStatusEnum.OFFERED) problems.add(IssueEnum.NOT_OFFERED)
                if (offer.chosenEntityIds.isNotEmpty()) problems.add(IssueEnum.PARTIALLY_ANSWERED)
                if (offer.offeredEntityIds.isEmpty()) problems.add(IssueEnum.EMPTY_CANDIDATES)
                if (offer.maxChoices > offer.offeredEntityIds.size) problems.add(IssueEnum.INCOMPLETE_RANGE)
                if (offer.sourceEntityId != null && !this.snapshot.entities.containsKey(offer.sourceEntityId)) problems.add(
                    IssueEnum.MISSING_SOURCE
                )
            }
        }
        candidateSlots =
            ApiChecks.immutableList(offer?.offeredEntityIds?.map {
                val entity = this.snapshot.entities[it]
                Candidate(it, entity, entity?.darkGiftEntityId?.let(this.snapshot.entities::get))
            }
                ?: emptyList())
        if (candidateSlots.any { it.entity == null }) problems.add(IssueEnum.MISSING_CANDIDATE)
        if (candidateSlots.any { it.entity?.darkGiftEntityId != null && it.darkGift == null })
            problems.add(IssueEnum.MISSING_DARK_GIFT)
        candidates = EntityList.copyOf(candidateSlots.mapNotNull { it.entity })
        val trinketOffer = this.snapshot.gameType == "GT_BATTLEGROUNDS" && offer?.kind == ChoiceKindEnum.GENERAL &&
                offer.minChoices == 1 && offer.maxChoices == 1 && candidateSlots.isNotEmpty()
        isTrinketSelection =
            trinketOffer && candidateSlots.all { it.entity?.cardType == CardTypeEnum.BATTLEGROUND_TRINKET }
        if (trinketOffer && !isTrinketSelection && candidates.any { it.cardType in unknownCardTypes } &&
            candidates.all { it.cardType == CardTypeEnum.BATTLEGROUND_TRINKET || it.cardType in unknownCardTypes }
        ) problems.add(IssueEnum.MISSING_CANDIDATE_TYPE)
        issues = ApiChecks.immutableList(problems)
        state = when {
            !requested -> StateEnum.NOT_REQUESTED
            IssueEnum.AMBIGUOUS_OFFERS in problems -> StateEnum.AMBIGUOUS
            offer == null -> StateEnum.MISSING
            problems.isEmpty() -> StateEnum.COMPLETE
            else -> StateEnum.INCOMPLETE
        }
    }

    /**
     * 候选及选择结构是否完整；不保证面板已显示，应通过 prepare 检查是否可决策。
     */
    val complete: Boolean
        get() = state == StateEnum.COMPLETE

    /**
     * 原始选择协议数据；尚未观测到明确选择时为 null。
     */
    val offer: ChoiceSnapshot?
        get() = observedOffer

    /**
     * 触发选择的来源实体；协议未提供来源或实体缺失时为 null。
     */
    val source: EntitySnapshot?
        get() = snapshot.entities[observedOffer?.sourceEntityId]

    /**
     * 候选是否恰为维持时间线和回溯时间线。
     */
    val isTimelineChoice: Boolean
        get() = candidates.size == 2 && candidates.mapNotNull { it.timelineChoice }
            .toSet() == TimelineChoiceEnum.entries.toSet()

    /**
     * 按协议顺序排列的候选 ID，包含尚未解析出实体的槽位。
     */
    val offeredEntityIds: List<EntityId>
        get() = observedOffer?.offeredEntityIds ?: emptyList()

    /**
     * 协议已列出但当前快照尚未包含的候选实体 ID。
     */
    val missingEntityIds: List<EntityId>
        get() = ApiChecks.immutableList(candidateSlots.filter { it.entity == null }.map { it.entityId })

    /**
     * 选择是否可进入策略决策的检查结果。
     */
    sealed interface Preparation {
        /**
         * 当前不能决策；reason 说明缺失信息或等待原因。
         */
        class Waiting(val reason: String) : Preparation

        /**
         * 固定快照中已就绪的选择，提供非空协议数据和完整候选；不保证后续执行时状态仍有效。
         */
        class Ready internal constructor(private val view: ChoiceView, val offer: ChoiceSnapshot) : Preparation {
            /**
             * 本次请求是否为酒馆饰品单选。
             */
            val isTrinketSelection: Boolean get() = view.isTrinketSelection

            /**
             * 按协议顺序排列的完整候选实体。
             */
            val candidates: EntityList get() = view.candidates

            /**
             * 按协议顺序排列的候选及其黑暗之赐。
             */
            val candidateSlots: List<Candidate> get() = view.candidateSlots

            /**
             * 本次请求必须选择的最少数量。
             */
            val minChoices: Int get() = offer.minChoices

            /**
             * 本次请求允许选择的最多数量。
             */
            val maxChoices: Int get() = offer.maxChoices

            /**
             * 选择一个候选；必须用于普通选择请求且满足数量范围。
             */
            fun choose(card: EntitySnapshot): GameAction.Choose = view.choose(card)

            /**
             * 选择多个候选；不得重复或超出候选集合与数量范围。
             */
            fun choose(cards: Iterable<EntitySnapshot>): GameAction.Choose = view.choose(cards)

            /**
             * 提交要替换的起手牌；空集合表示全部保留，仍须满足协议数量范围。
             */
            fun replace(cards: Iterable<EntitySnapshot>): GameAction.Mulligan = view.replace(cards)
        }
    }

    /**
     * 检查固定快照中的选择状态；执行时仍由宿主核验当前观测。
     */
    fun prepare(): Preparation {
        if (!complete) return Preparation.Waiting("选择信息不完整：$issues")
        val offer = checkNotNull(observedOffer)
        if (snapshot.syncStatus != SyncStatusEnum.SYNCHRONIZED) return Preparation.Waiting("等待日志同步")
        if (expectedKind == ChoiceKindEnum.MULLIGAN) {
            if (!snapshot.step.contains("MULLIGAN") || snapshot.player(playerId).mulliganState == "DONE")
                return Preparation.Waiting("当前不在换牌阶段")
            if (offer.metadata.visibility in setOf(ChoiceVisibilityEnum.WAITING, ChoiceVisibilityEnum.HIDDEN))
                return Preparation.Waiting("等待换牌展示")
            if (!snapshot.player(playerId).hand.ids.containsAll(offeredEntityIds))
                return Preparation.Waiting("换牌候选不在本方手牌中")
        } else {
            if (snapshot.step.contains("MULLIGAN") || offer.metadata.visibility != ChoiceVisibilityEnum.SHOWN)
                return Preparation.Waiting("等待选择展示")
        }
        return Preparation.Ready(this, offer)
    }

    /**
     * 提交空选择；仅当普通选择允许零个结果时合法。
     */
    fun choose(): GameAction.Choose = choose(entityIds = emptyList())

    /**
     * 保留全部起手牌；仅当换牌请求允许零张替换时合法。
     */
    fun replace(): GameAction.Mulligan = replace(entityIds = emptyList())

    /**
     * 按实体 ID 选择一张候选牌；只创建动作，不执行输入或等待面板。
     */
    fun choose(card: EntitySnapshot): GameAction.Choose = choose(listOf(card.id))

    /**
     * 按实体 ID 提交候选集合；选择必须完整，实体不得重复，数量须符合协议范围。
     */
    fun choose(cards: Iterable<EntitySnapshot>): GameAction.Choose = choose(cards.map { it.id })

    /**
     * 指定要换掉的起手牌；只创建动作，完整性和数量约束与 ID 重载相同。
     */
    fun replace(cards: Iterable<EntitySnapshot>): GameAction.Mulligan = replace(cards.map { it.id })

    /**
     * 按协议候选 ID 构造普通选择动作；参数不能包含 null、重复 ID 或候选外 ID。
     * 请求必须完整且选择数量合法；本方法不检查展示状态，需要时先调用 prepare。
     */
    fun choose(entityIds: Collection<EntityId?>?): GameAction.Choose =
        GameAction.Choose(requireOffer(ChoiceKindEnum.GENERAL).id, selection(entityIds))

    /**
     * 所选实体标识表示要替换的牌；规则允许时，空列表表示全部保留。
     */
    fun replace(entityIds: Collection<EntityId?>?): GameAction.Mulligan {
        requireOffer(ChoiceKindEnum.MULLIGAN)
        return GameAction.Mulligan(selection(entityIds))
    }

    private fun requireOffer(kind: ChoiceKindEnum): ChoiceSnapshot {
        check(complete && expectedKind == kind) { "A complete $kind request is required: $issues" }
        return observedOffer!!
    }

    private fun selection(entityIds: Collection<EntityId?>?): List<EntityId> {
        val selected = ApiChecks.entityIds(
            ApiChecks.immutableList(java.util.Objects.requireNonNull(entityIds, "entityIds")),
            "entityIds"
        )
        val offer = observedOffer!!
        require(selected.size in offer.minChoices..offer.maxChoices) { "selection is outside the observed choice count range" }
        require(offer.offeredEntityIds.containsAll(selected)) { "selection includes an entity outside the offer" }
        return selected
    }

    companion object {
        private val unknownCardTypes = setOf(CardTypeEnum.UNKNOWN, CardTypeEnum.INVALID)

        /**
         * 为指定玩家及协议选择 ID 建立普通选择视图；缺失信息通过 state 和 issues 表达。
         */
        fun choice(snapshot: GameSnapshot?, playerId: PlayerId, choiceId: ChoiceId): ChoiceView {
            ApiChecks.nonNegative(choiceId, "choiceId")
            return ChoiceView(snapshot, playerId, ChoiceKindEnum.GENERAL, choiceId, true)
        }

        /**
         * 为指定玩家建立换牌视图；多个并存选择会被标记为歧义，不任取其中一个。
         */
        fun mulligan(snapshot: GameSnapshot?, playerId: PlayerId): ChoiceView =
            ChoiceView(snapshot, playerId, ChoiceKindEnum.MULLIGAN, null, true)

        /**
         * 建立未请求选择的视图；其状态固定为 NOT_REQUESTED。
         */
        fun notRequested(snapshot: GameSnapshot?, playerId: PlayerId): ChoiceView =
            ChoiceView(snapshot, playerId, ChoiceKindEnum.UNKNOWN, null, false)
    }
}
