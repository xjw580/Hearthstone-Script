package club.xiaojiawei.hs.sdk

import club.xiaojiawei.hs.api.*
import java.time.Clock

/**
 * 策略插件基类；继承后重写所需阶段回调，返回动作或等待结果。
 * @author 肖嘉威
 * @date 2026/11/17 19:52
 */
abstract class RoutedStrategySession(private val clock: Clock = Clock.systemUTC()) : StrategySession {
    /**
     * 由宿主调用的策略入口，插件无需重写或主动调用。
     * 编写策略时，根据需要重写 [onTurn]、[onMulligan]、[onChoice]、[onTrinketSelection]、[onTimeline] 或 [onHeroSelection]，
     * 不必自行判断当前阶段，也不必等待日志同步或选择面板就绪。
     *
     * 每次回调只返回一个决策，鼠标操作和执行结果确认由宿主负责。
     * 普通回调返回 [Decision.Wait] 表示本次暂不行动，不会阻塞线程；耗时搜索仍需主动检查
     * [DecisionContext.cancellation] 和决策期限。
     *
     * @param context 本次决策使用的对局观测、配置及取消信息。
     * @return 策略提出的动作或等待结果；返回动作不代表执行成功，可通过 [onActionFeedback] 接收结果。
     */
    final override fun decide(context: DecisionContext): Decision {
        context.cancellation.throwIfCancelled()
        if (context.isExpired(clock.instant())) return Decision.Wait("决策已过期")
        if (context.snapshot.syncStatus != SyncStatusEnum.SYNCHRONIZED) return Decision.Wait("等待日志同步")
        val result = beforeDecision(context) ?: when (context.requestKind) {
            RequestKindEnum.TURN -> onTurn(context)
            RequestKindEnum.HERO_SELECTION -> {
                val offer = context.battlegrounds.heroChoice
                if (offer == null || offer.id != context.choiceId || offer.chosenEntityIds.isNotEmpty() ||
                    offer.metadata.visibility in setOf(ChoiceVisibilityEnum.WAITING, ChoiceVisibilityEnum.HIDDEN) ||
                    context.heroSelections.isEmpty()
                ) Decision.Wait("等待英雄候选")
                else onHeroSelection(context)
            }

            RequestKindEnum.MULLIGAN -> when (val ready = context.mulligan.prepare()) {
                is ChoiceView.Preparation.Waiting -> Decision.Wait(ready.reason)
                is ChoiceView.Preparation.Ready -> onMulligan(context, ready)
            }

            RequestKindEnum.CHOICE -> {
                val view = context.choice
                when (val ready = view.prepare()) {
                    is ChoiceView.Preparation.Waiting -> Decision.Wait(ready.reason)
                    is ChoiceView.Preparation.Ready -> {
                        val choice = ChoiceContext(context, ready)
                        if (ready.candidates.any { it.timelineChoice != null }) {
                            if (!view.isTimelineChoice || ready.minChoices != 1 || ready.maxChoices != 1)
                                Decision.Wait("等待完整的时间线选项")
                            else choice.chooseTimeline(onTimeline(context, choice))
                        } else if (choice.isTrinketSelection) onTrinketSelection(context, choice)
                        else onChoice(context, choice)
                    }
                }
            }
        }
        context.cancellation.throwIfCancelled()
        return if (context.isExpired(clock.instant())) Decision.Wait("决策已过期") else result
    }

    /**
     * 可选的公共准备回调，用于读取配置或更新各阶段共用的实例状态。
     * 通常无需重写；返回 null 后，框架继续调用本次对应的阶段回调。
     * 返回 [Decision.Wait] 可跳过本次决策，例如配置中关闭了策略：
     *
     * ```kotlin
     * return if (context.configSnapshot["enabled"] == "false") Decision.Wait("策略已关闭") else null
     * ```
     *
     * 此处的选择候选可能尚未就绪，选牌逻辑应写在对应的选择回调中。
     *
     * @param context 本次请求上下文。
     * @return null 表示继续；非空决策作为本次结果，不再调用阶段回调。默认返回 null。
     */
    protected open fun beforeDecision(context: DecisionContext): Decision? = null

    /**
     * 在这里编写出牌、攻击、使用技能和结束回合的逻辑。
     * 从 context.actions 查询当前允许的动作，再用 context.action 包装并返回。
     * 例如，没有其他动作需要执行时结束回合：
     *
     * ```kotlin
     * return context.actions.endTurn?.let { context.action(it) } ?: Decision.Wait("等待可用动作")
     * ```
     *
     * 星舰发射也写在这里，发射时机由你的策略决定。需要发射时可这样取得候选并提交：
     *
     * ```kotlin
     * val ship = context.actions.starshipLaunchCandidates.firstOrNull()
     * if (ship != null) return context.launchStarship(ship.power.id)
     * ```
     *
     * @param context 可读取我方 context.me、对手 context.opponent 及动作 context.actions；对手可能未知，动作可能为空。
     * @return 本次要执行的一个动作，或 [Decision.Wait]；未重写时等待。
     */
    protected open fun onTurn(context: DecisionContext): Decision = Decision.Wait("未配置回合策略")

    /**
     * 在这里决定换掉哪些起手牌，choice.candidates 已包含本次可换的手牌。
     * 传给 choice.replace 的是要换掉的牌，空集合表示全部保留。
     * 例如换掉费用大于 3 的非幸运币手牌：
     *
     * ```kotlin
     * val replace = choice.candidates.filter { it.cost > 3 && !it.isCoin }.take(choice.maxChoices)
     * return if (replace.size >= choice.minChoices) context.action(choice.replace(replace))
     * else Decision.Wait("可替换的牌不足")
     * ```
     *
     * @param context 本次换牌上下文。
     * @param choice 已就绪的候选及允许替换的数量范围，无需再次调用 prepare。
     * @return 换牌动作或 [Decision.Wait]；未重写时等待。
     */
    protected open fun onMulligan(context: DecisionContext, choice: ChoiceView.Preparation.Ready): Decision =
        Decision.Wait("未配置换牌策略")

    /**
     * 在这里编写发现、黑暗之赐、进化或目标选择的选牌逻辑；时间线选择另写在 [onTimeline]。
     * 使用 choice.choose 返回选牌结果，它已经是 [Decision.Action]，不需要再套 context.action。
     * 例如，单选时选攻击力最高的候选：
     *
     * ```kotlin
     * if (choice.minChoices != 1 || choice.maxChoices != 1) return Decision.Wait("此策略只处理单选")
     * return choice.choose(choice.candidates.maxBy { it.attack })
     * ```
     *
     * 需要根据触发牌采用不同策略时，读取 choice.source?.cardId。
     * choice.origin?.cardId 可追溯最初打出的发起牌，例如黑暗之赐的直接来源是衍生牌，发起牌可能是迅猛龙先锋。
     * 两者都可能为 null，应准备通用选牌规则；不要用候选牌的 CREATOR 猜测本次触发来源。
     *
     * 评估黑暗之赐时，遍历 choice.candidateSlots：每项的 entity 是候选牌，darkGift 是对应强化，
     * darkGift?.cardId 可用于区分强化效果。多选时调用 choice.choose(cards)，数量须在 minChoices..maxChoices 内。
     *
     * @param context 可读取手牌、场面等信息来评估选择收益。
     * @param choice 已就绪的候选、强化及来源信息；就绪不保证每张牌的身份和属性都已知，信息不足时可等待。
     * @return 选择动作或 [Decision.Wait]；未重写时等待。
     */
    protected open fun onChoice(context: DecisionContext, choice: ChoiceContext): Decision =
        Decision.Wait("未配置选择策略")

    /**
     * 从酒馆提供的饰品中选择一项，通过 choice.choose 提交候选。未实现时等待。
     */
    protected open fun onTrinketSelection(context: DecisionContext, choice: ChoiceContext): Decision =
        Decision.Wait("未配置饰品选择策略")

    /**
     * 在这里决定维持当前结果还是回溯，不需要选择按钮下标或构造 GameAction。
     * 直接返回 [TimelineChoiceEnum.KEEP] 表示维持，返回 [TimelineChoiceEnum.REWIND] 表示回溯：
     *
     * ```kotlin
     * override fun onTimeline(context: DecisionContext, choice: ChoiceContext): TimelineChoiceEnum =
     *     TimelineChoiceEnum.KEEP
     * ```
     *
     * 需要回溯判断时，将示例中的固定返回值替换为你的收益评估结果；不重写本方法则始终维持。
     * 本回调只返回时间线选项，不能返回 [Decision.Wait]。
     * 回溯重建后，宿主会关闭旧策略实例并创建新实例；将缓存放在实例字段中，无需自己识别回溯并清空缓存。
     * 新实例需要恢复的信息应从本次上下文读取，不要依赖旧实例字段或静态共享缓存。
     *
     * @param context 当前结果的对局观测，可用于评估是否值得回溯。
     * @param choice 两个时间线候选及来源信息，可读取 source、origin 识别触发牌。
     * @return KEEP 或 REWIND；未重写时返回 KEEP。
     */
    protected open fun onTimeline(context: DecisionContext, choice: ChoiceContext): TimelineChoiceEnum =
        TimelineChoiceEnum.KEEP

    /**
     * 在这里为酒馆战棋选择英雄；普通对战的起手换牌应写在 [onMulligan]。
     * context.heroSelections 已排除锁定英雄且非空，可用 context.entity(action.entityId) 读取候选英雄。
     * 例如选择第一个可用英雄：
     *
     * ```kotlin
     * return context.action(context.heroSelections.first())
     * ```
     *
     * @param context 本次英雄选择上下文。
     * @return 选定英雄的动作，或 [Decision.Wait]；未重写时等待。
     */
    protected open fun onHeroSelection(context: DecisionContext): Decision = Decision.Wait("未配置英雄选择策略")
}
