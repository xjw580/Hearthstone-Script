# hs-simulation

提供基于游戏快照的独立模拟分支、卡牌规则结算和当前回合搜索能力，供策略评估候选动作。

模拟依赖策略提供的规则和可观测信息。酒馆战棋可从快照模拟招募阶段的交易、刷新、升本、打牌、发现和三连。结算遇到未知信息时可通过返回的请求补充。

导入招募行动阶段的快照会保留当前手牌。推演招募开始效果时，通过 `create` 提供已经准备好战后阵容、商店、铸币及手牌的 `MAIN_START_TRIGGERS` 状态，再执行 `SimulationAction.StartRecruit`。塑造法术随从在打出和招募开始时发放各自的关联法术，满手时等待空位，招募结束时移除手中的塑造法术。

两名玩家分别执行 `EndRecruit` 后，用 `openTavernCombat(friendly, opponent, rules, options)` 从双方的 `MAIN_CLEANUP` 状态打开独立战斗。执行 `TavernCombat(playerId, opponentId)` 结算随从交战，再执行 `SettleTavernCombat(damageCap)` 结算英雄承伤。单人八人大厅用 `TavernMatchmaking.start(players, seed)` 抽取首轮配对；`opponents` 给出每名玩家的对手，空值表示克尔苏加德。`damageCap` 可直接用于本轮承伤结算。全部战果确定后，将按名次排列的存活玩家传给 `next(standings)` 排出下一轮，返回空值表示大厅已决出胜者。

在双方原来的招募会话分别执行 `NextRecruit(combat, lastOpponent)`，传入已结算英雄承伤的战斗状态。存活玩家保留招募阵容、战斗中获得的手牌和原手牌在战斗中获得的持续附魔。冻结商品解冻并保留，商店空位按卡池补货。下一轮基础铸币、英雄技能和通常的升本折扣就绪后，执行 `StartRecruit` 发放延期铸币并触发招募开始效果。特殊玩法可以通过 `startingGold` 指定下一轮基础铸币。英雄出局，或在大厅仅剩两人时淘汰对手，会使该玩家的分支进入 `FINAL_GAMEOVER`。

使用同一份库存模拟多名玩家时，通过 `TavernLobbyRecruits.from(states)` 接入各自持牌及货架的占用。每次从 `states[playerId]` 取当前招募状态进行结算，再以 `withRecruit(before, completed)` 发布到新的大厅分支。同轮出局玩家先归还副本，存活玩家再补货。
