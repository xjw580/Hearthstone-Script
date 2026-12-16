# 策略插件 SDK

`hs-plugin-sdk` 定义策略插件、决策、宿主服务和可选卡牌规则的接口。插件读取对局观测并返回动作意图，由宿主验证和执行。

## 添加依赖

使用与宿主一致的 SDK 版本。宿主提供 SDK，插件依赖使用 `provided`：

```xml
<dependency>
    <groupId>club.xiaojiawei.hs</groupId>
    <artifactId>hs-plugin-sdk</artifactId>
    <version>1.0.0</version>
    <scope>provided</scope>
</dependency>
```

## 实现策略

实现 `StrategyPlugin` 并通过 `plugin` 声明插件和策略。继承 `RoutedStrategySession` 后，SDK 根据请求自动调用对应回调，策略无需自行判断当前阶段或调用 `prepare()`：

```kotlin
package example

import club.xiaojiawei.hs.api.*
import club.xiaojiawei.hs.sdk.*

class ExamplePlugin : StrategyPlugin {
    override fun definition() = plugin("example.plugin", "示例插件", "1.0.0") {
        minimumApiRevision = 0
        strategy("example", "示例策略") {
            session {
                object : RoutedStrategySession() {
                    override fun onTurn(context: DecisionContext): Decision =
                        context.actions.endTurn?.let { context.action(it) }
                            ?: Decision.Wait("等待可执行的回合操作")

                    override fun onMulligan(context: DecisionContext, choice: ChoiceView.Preparation.Ready): Decision {
                        val replace = choice.candidates.filter { it.cost >= 4 && !it.isCoin }.take(choice.maxChoices)
                        return if (replace.size >= choice.minChoices) context.action(choice.replace(replace))
                        else Decision.Wait("换牌候选数量不足")
                    }

                    override fun onChoice(context: DecisionContext, choice: ChoiceContext): Decision {
                        if (choice.minChoices != 1 || choice.maxChoices != 1) return Decision.Wait("示例只处理单选")
                        return choice.choose(choice.candidates.first())
                    }

                    override fun onTimeline(context: DecisionContext, choice: ChoiceContext): TimelineChoiceEnum =
                        TimelineChoiceEnum.KEEP
                }
            }
            modes = setOf(RunModeEnum.STANDARD)
        }
    }
}
```

入口类需要公开无参构造函数。插件 ID 和策略 ID 应稳定且唯一：插件 ID 在宿主内唯一，策略 ID 在插件内唯一；ID 由字母、数字、`.`、`_`、`-` 组成，首字符为字母或数字，最长 128 字符。`modes` 为空时不会启用自动大厅导航；也可通过 `deck(name, code)` 声明推荐卡组。

`onTurn`、`onMulligan`、`onChoice`、`onTimeline`、`onHeroSelection` 分别处理回合、换牌、普通选择、时间线和酒馆英雄选择。普通选择包括发现、黑暗之赐、进化及目标选择；回调仍应按自身支持的候选类型和选择数量决策。时间线默认返回 `KEEP`，返回 `REWIND` 则选择回溯，SDK 按选项含义生成动作。未知身份的候选仍需由策略决定是否等待。

`ChoiceContext` 提供：

- `candidates`、`minChoices`、`maxChoices`：已就绪候选和选择数量范围。
- `candidateSlots`：每个候选的 `entity` 及 `darkGift` 强化实体；可用强化的 `cardId` 查询卡牌资料。
- `source`：协议指定的直接触发来源，未提供时为 `null`。
- `origin`：同一 epoch 的完整历史中，通过任务父链和出牌记录证明的发起牌。例如黑暗之赐的 `source` 可以是黑暗之赐衍生牌，`origin` 是打出的迅猛龙先锋。历史不完整、因果链缺失或实体身份变化时为 `null`，不会用 `CREATOR` 猜测。
- `choose(card)` / `choose(cards)`：生成绑定当前观测的 `Decision.Action`。

星舰发射属于 `onTurn` 的普通动作。`context.actions.starshipLaunchCandidates` 仅包含当前客户端允许的发射候选；策略决定时机后调用 `context.launchStarship(candidate.power.id)`，仍由宿主检查执行时的状态。

每次创建会话应返回独立实例，不共享可变会话状态。回溯重建使 epoch 变化时，宿主以 `STATE_REBUILT` 结束并关闭旧实例，在重建完成后创建新实例；旧决策和反馈不会交给新实例。把每局缓存放在实例字段中，避免静态共享缓存。可按需实现 `onSessionStart`、`onActionFeedback`、`onSessionEnd` 和 `close`；耗时循环仍应检查 `cancellation` 和 `deadline`。`SENT` 不代表动作已确认，具体结果通过动作反馈提供。

`RoutedStrategySession` 在回调前后检查取消和期限，并等待日志同步及候选就绪。`beforeDecision` 可用于检查配置或更新实例状态，返回非空 `Decision` 时跳过本次分发。旧 `StrategySession.decide` 接口继续可用。

`DecisionContext` 提供本次决策的 `snapshot`、`observation`、`legalActions` 和配置。根据 `requestKind` 使用 `actions`、`mulligan`、`choice` 或 `heroSelections`；无法安全决策时返回 `Decision.Wait`。需要最新观测时可调用 `observe()` 或 `awaitReady()`，通过返回观测的 `actions` 查询动作，并用 `observation.action(action)` 绑定同一观测。实时观测与等待的用法见[项目说明](../../README.md#策略-sdk观测与等待)。

常用调用：

```kotlin
// 构造动作意图，执行合法性仍由宿主检查。
GameAction.PlayCard(card)
GameAction.PlayCard(card, target)
GameAction.Attack(attacker, target)

// 候选保留原始合法动作，可直接读取卡牌和目标。
val candidate = context.actions.playCandidates.maxByOrNull { it.card.cost ?: -1 }

// 选择未就绪时返回 Wait，回调只接收完整候选及非空数量范围。
context.replace { candidates.costAtLeast(4).limit(maxChoices) }
context.choose(card)
```

`ChoiceView.prepare()` 返回 `Preparation.Waiting` 或 `Preparation.Ready`；需要处理策略自身的选择数量限制时，可显式分支。空选使用 `choose()` 或 `replace()`；传 ID 集合时可用命名参数 `entityIds`，避免空集合的类型推断歧义。规则声明支持 `base(CardTypeEnum.MINION, ...)`、`activeIn(ZoneEnum.PLAY)`，以及 `lessThan`、`greaterThan`、`and`、`or` 和 `!` 条件组合。

## 注册与打包

在 `src/main/resources/META-INF/services/club.xiaojiawei.hs.sdk.StrategyPlugin` 中填写入口类的完整名称：

```text
example.ExamplePlugin
```

每个插件包必须恰有一个 `StrategyPlugin` 提供者。插件 JAR 的 `META-INF/MANIFEST.MF` 主节必须声明 SDK 契约版本，例如使用 Maven：

```xml
<plugin>
    <groupId>org.apache.maven.plugins</groupId>
    <artifactId>maven-jar-plugin</artifactId>
    <configuration>
        <archive>
            <manifestEntries>
                <Hearthstone-Api-Major>1</Hearthstone-Api-Major>
                <Hearthstone-Api-Min-Revision>0</Hearthstone-Api-Min-Revision>
            </manifestEntries>
        </archive>
    </configuration>
</plugin>
```

清单中的版本必须与插件声明的 `apiMajor`、`minimumApiRevision` 一致。默认要求 API 1.0；宿主的主版本必须相同，修订版本不能低于插件要求。该版本与插件发布版本及 Maven 依赖版本独立。

`setAttack` 和 `setHealth` 设置场上随从的攻击力或生命值。

`setStats(targets, attack, health)` 对同一批场上随从同时设置攻击力和生命值。

`equipWeapon(cardId, side = SideEnum.FRIENDLY)` 从规则包中的武器定义生成实体并装备给指定一方，替换旧武器时结算其亡语。`triggerDeathrattles(targets)` 主动触发场上目标随从的亡语。`EventKindEnum.HERO_POWER_RESOLVED` 在英雄技能的效果结算后派发。

`combo(id) { ... }` 声明连击能力。只有控制者本回合已打出过其他牌时，才为该能力选择目标并执行效果。`swapAttackHealth(targets)` 交换每个目标随从的当前攻击力和剩余生命值。

`RoutedStrategySession`、`ChoiceContext`、`starshipLaunchCandidates` 和 `launchStarship` 均包含在 API 1.0 中。

`gainMana` 增加永久水晶，`empty = true` 表示空水晶；`refreshMana` 不传数量时复原全部已使用水晶，保留过载锁定。

`addToHand(cardId, count, side)` 按卡牌定义生成指定数量的手牌；手牌满时不生成，不修改牌库，也不触发抽牌或烧毁事件。

卡牌定义中的 `overload(amount)` 在使用卡牌或英雄技能时登记，发生在使用前置触发之后、正文能力之前；召唤不产生过载。下一己方回合将待生效过载写入 `OVERLOAD_LOCKED` 和 `RESOURCES_USED`，后续回合按新待生效值重置。

`drawType(DrawCardTypeEnum.SPELL, count, side)` 的类型可为 `MINION`、`SPELL`、`WEAPON`。它从指定玩家的真实牌库实体中逐张等权抽取，保留实例属性，成功抽到时触发 `DRAWN`，满手牌时触发 `CARD_BURNED`；没有匹配牌时不触发疲劳。模拟需要完整的牌库实体及次序；已有实体缺类型、身份或位置字段可通过信息请求续填，缺失牌库实体或次序不确定时明确报告无法模拟。

构建后，将 JAR 命名为 `plugin.jar`，放入宿主插件包根目录下的独立子目录。插件自带的其他依赖 JAR 放入该目录的 `lib`：

```text
插件包根目录/
└── example/
    ├── plugin.jar
    ├── plugin-example.plugin.properties
    └── lib/
        └── dependency.jar
```

插件配置保存在插件包目录下，文件名为 `plugin-<插件 ID 的小写形式>.properties`，成功保存配置时创建。类路径内置插件没有独立包目录，其配置保存在程序工作目录的 `config/strategy-plugins/` 下。
外部插件已有的配置文件需要从该配置目录手动移入对应插件包目录。

## 配置、规则与示例

- `PluginContext` 提供配置、日志、卡牌资料和模拟服务；配置保存后宿主会调用 `onConfigChanged`。自定义设置页面参见[插件配置](../../windows/hs-plugin-config-javafx/README.md)。
- 可重写 `rules()` 返回 `RuleSet`，供模拟使用；不需要规则时使用默认空规则。`DecisionContext.simulation()` 返回的结果需要处理服务不支持或信息不足的情况。
- [策略插件模板](../../hs-plugin-template/) 包含策略、卡牌规则、服务注册和 Maven 打包配置；[JavaFX 设置页示例](../../hs-plugin-template/src/main/kotlin/club/xiaojiawei/hs/template/strategy/ExampleSettingsPage.kt) 展示设置页面。
