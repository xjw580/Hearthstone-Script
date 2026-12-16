---
name: hs-dev
description: 在 Hearthstone-Script 项目新增、修改或审查 Windows JavaFX 页面、组件、UI 状态、UI 线程调用、Compose 插件设置页及 Java/Kotlin 枚举时使用。
---

# Hearthstone-Script 开发规范

## 使用方式

- 开始相关修改前，按下面的规则确定实现方式；通过 IDEA MCP 读取 [API 与参考位置](references/ui.md) 中与任务相关的源码。
- Windows JavaFX 使用第 1、2、4 至 8 节，Compose 插件设置页使用第 9 节。第 3 节的枚举规范适用于全仓。
- 使用 javafx-kt DSL 时同时应用 `javafx-kt-dsl` 技能，按项目实际依赖版本查 builder、继承方法和扩展，不猜测 API。
- 参考文件用于查明具体 API 和接入方式；与本规范冲突的历史写法不作为范例。修改范围遵守项目根目录的 `AGENTS.md`。

## 1. UI 线程

- 需要确保代码在 UI 线程执行时，使用 `runUI { ... }` 或 `runUILater { ... }`。
- `runUI` 在当前线程已经是 UI 线程时直接执行，否则通过 `Platform.runLater` 调度；通常使用它。
- `runUILater` 等价于 `Platform.runLater`，始终排队执行；需要延后执行时使用它。
- 不在调用处重复编写线程判断或直接调用 `Platform.runLater` 代替这两个入口。
- 后台调用 `runUI` 不代表会同步等待 UI 操作结束；耗时任务本身仍在后台执行。

## 2. 页面和组件

- 简单页面优先使用纯 Kotlin + javafx-kt DSL。
- 页面变复杂，或任务面对的本来就是复杂页面时，采用 FXML 布局 + Kotlin 控制逻辑。结合布局层级、分区和交互复杂度判断，不按固定代码行数划分。
- 自定义组件使用 FXML + `fx:root`，由 Kotlin 组件类承载行为，按已有组件方式设置加载器的 root 和 controller。
- 使用 DSL 配置节点时遵循 `javafx-kt-dsl` 技能的 builder、`config`、绑定和事件写法。

## 3. 枚举命名

- 所有 Java/Kotlin 枚举类名必须以 `Enum` 结尾，包括嵌套枚举。
- 该规则约束枚举类型名，不要求枚举常量追加 `Enum`。
- 需要重命名已有枚举时使用 IDEA MCP 的 `rename_refactoring` 同步引用。

## 4. 提示信息

- 短时效提示优先使用 `TipNode` 或 `NotificationManager`。
- 附着在控件旁、按需查看的提示使用 `TipNode`；操作结果等临时通知使用 `NotificationManager`。
- 长时效、需要持续可见的信息可以考虑文字 `Label`；不要把短时效提示默认做成常驻文字。

## 5. 任务等待

- 需要显示任务等待时使用 `ProgressModal`。
- 如果任务位于 `SettingHBox`，且只影响这一项，使用该组件自己的等待状态：
  `showLoading`、`updateLoadingText`、`updateLoadingProgress`、`hideLoading`。
- 使用 `ProgressModal.show(...)` 返回的 `ProgressContext` 管理等待，任务结束时调用 `finish()`。
- 根据任务的成功、失败和取消路径结束等待；后台回调更新 UI 时遵循第 1 条。

## 6. Tab 懒加载

- `TabPane` 中 Tab 较多时优先懒加载内容，首次选中时创建，后续切换复用。
- 初始选中的 Tab 也要加载。不要只给属性加 `by lazy`，却在初始化时遍历访问所有页面。
- 接入已有设置页时沿用 `SettingsController.loadTab` 的加载和生命周期处理。

## 7. 页面配置

- 使用 `WindowEnum` 统一管理页面配置，包括页面资源、标题、尺寸、位置、缓存、置顶和窗口样式。
- 新增或调整受管理的页面时，维护对应的 `WindowEnum` 配置并沿用 `WindowUtil` 的接入方式，不在调用处重复散落同一页面的配置。
- `WindowEnum` 管理配置；页面采用 DSL 还是 FXML 仍按第 2 条判断。接入时先核对现有加载 API。

## 8. FXML 控制器与 View

- FXML 控制器中，`@FXML` 注入属性默认使用 `protected`，`@FXML` 方法使用 `private`。
- 当注入属性较多、影响控制逻辑阅读时，在控制器所属包的 `view` 子包中建立对应的 `abstract class XxxView`，
  将 `@FXML` 属性集中移入其中，保留注解和 `protected` 可见性；由 `XxxController` 继承 `XxxView`。
- View 承载注入属性；初始化、事件处理和业务逻辑保留在 Controller。属性较少时直接放在 Controller 中，
  不为分层而拆分，也不设固定数量门槛。
- FXML 的 `fx:controller` 仍指向具体 Controller，属性迁移时保持 `fx:id` 与属性名对应。

## 9. Compose 插件设置页

- 实现 `ConfigurablePlugin.createSettingsPage(config)`，使用宿主传入的配置编辑副本创建 `PluginConfigPage`。宿主在主线程创建页面并在退出后调用 `close()`，插件在此释放页面资源。
- 用宿主传入的配置编辑副本保存配置，表单校验通过后异步等待 `PluginConfig.save()`。重组可多次调用 `Content()`，保存从明确的提交操作发起。

## 完成前验证

- 项目 Hook 配置位于 `.codex/hooks.json`，需在 Codex
  中信任后启用：每轮和上下文压缩后注入本技能；结束前检查会话新增的枚举命名问题，包括已提交的源码。会话开始已有的问题不触发拦截。检查仅覆盖枚举声明，不验证
  UI 设计决策；自动续跑一次仍未通过时停止并报告。
- 按上述规范核对本次差异，只检查涉及的场景。
- 对本次新增或修改的 Java/Kotlin 文件，用 IDEA MCP 搜索枚举声明，确认类型名均以 `Enum` 结尾；核对嵌套枚举，排除注释和字符串中的示例。
- 对修改过的源码运行 IDEA 检查和格式化；修改 FXML 时核对 `fx:id`、控制器字段和事件方法。
- 运行与本次变更相关的已有构建或测试。验证失败时修正本次引入的问题，不把未通过的检查报告为通过。
- 修改 Compose 插件配置库时运行 `./gradlew :android:hs-plugin-config-compose:assembleDebug`，修改示例时运行 `./gradlew -p android/hs-plugin-config-compose/example assembleDexPluginSample`。
