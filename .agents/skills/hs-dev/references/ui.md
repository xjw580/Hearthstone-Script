# UI API 与参考位置

以下链接相对于本文件；只读取当前任务需要的部分，以实际源码为准。

## UI 线程入口

项目同时存在两个 `runUI`：

- 项目函数 `club.xiaojiawei.hs.app.utils.runUI`
  ：见 [FXUtil.kt](../../../../windows/app/src/main/kotlin/club/xiaojiawei/hs/app/utils/FXUtil.kt)。
- DSL 库函数 `club.xiaojiawei.kt.ext.runUI`：在 javafx-kt 依赖的 `FXExt.kt` 中。

`runUILater` 来自 `club.xiaojiawei.kt.ext.runUILater`。两个 `runUI` 都采用“UI 线程直接执行，否则排队”的语义；项目函数排队时还使用
`LRunnable`。修改已有代码时核对现有 import 和实现，不混入歧义导入或擅自切换入口。

通过 IDEA MCP 的符号解析打开实际依赖源码；不要把本机 Maven 缓存绝对路径写入代码。

## 页面与组件

| 场景                | 参考位置                                                                                                                                                                                                                                                      | 关注内容                                                 |
|---------------------|---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|----------------------------------------------------------|
| 复杂页面            | [developerSettings.fxml](../../../../windows/app/src/main/resources/fxml/settings/developerSettings.fxml)、[DeveloperSettingsController.kt](../../../../windows/app/src/main/kotlin/club/xiaojiawei/hs/app/controller/javafx/settings/DeveloperSettingsController.kt) | FXML 布局、控件注入和事件方法的对应关系                  |
| 组件                | [SettingHBox.fxml](../../../../windows/app/src/main/resources/fxml/component/SettingHBox.fxml)、[SettingHBox.kt](../../../../windows/app/src/main/kotlin/club/xiaojiawei/hs/app/component/SettingHBox.kt)                                                             | `fx:root`，加载器的 `setRoot`、`setController` 和 `load` |
| 简单页面的 DSL 写法 | `javafx-kt-dsl` 技能及项目 javafx-kt 依赖源码                                                                                                                                                                                                                 | 顶层工厂、builder 配置和已有节点的 `config`              |

## FXML 控制器与 View

- [AccountManagementView.kt](../../../../windows/app/src/main/kotlin/club/xiaojiawei/hs/app/controller/javafx/settings/view/AccountManagementView.kt)：位于控制器包的 `view` 子包，抽象类集中声明 `@FXML protected lateinit var` 属性。
- [AccountManagementController.kt](../../../../windows/app/src/main/kotlin/club/xiaojiawei/hs/app/controller/javafx/settings/AccountManagementController.kt)：继承 `AccountManagementView`，实现初始化和业务逻辑；`refreshProfileList` 等 FXML 方法使用 `private`。
- [accountManagement.fxml](../../../../windows/app/src/main/resources/fxml/settings/accountManagement.fxml)：`fx:controller` 指向 `AccountManagementController`，控件通过 `fx:id` 对应 View 中的属性，事件绑定 Controller 中的方法。

## 提示与等待

| API                   | 用法与定位                                                                                                                                                                                                                        |
|-----------------------|-----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| `TipNode`             | 项目类 `app`，通过 `text` / `textProperty()` 设置提示。见 [TipNode.kt](../../../../windows/app/src/main/kotlin/club/xiaojiawei/hs/app/component/TipNode.kt)；`SettingHBox.tip` 已封装其使用。 |
| `NotificationManager` | 依赖类 `club.xiaojiawei.controls.NotificationManager`；操作结果使用 `showSuccess`、`showError` 等已有方法。通过 IDEA MCP 查看实际重载；项目用法见 `DeveloperSettingsController.updateCardDB`。                                    |
| `ProgressModal`       | 依赖类 `club.xiaojiawei.controls.ProgressModal`；`show(title)` 返回 `ProgressContext`，可调用 `updateContent`、`updateProgress` 和 `finish`。进度使用 0～1；`show(title)` 表示不确定进度。                                        |
| `SettingHBox`         | `showLoading(text, progress = null)` 显示当前项等待；`updateLoadingText(text)` 更新文字；`updateLoadingProgress(progress)` 更新 0～1 进度，null 隐藏百分比；`hideLoading()` 结束等待。                                            |

`SettingHBox` 的等待方法直接操作 UI，后台调用方需要切换 UI 线程。参考 `DeveloperSettingsController.updateCardDB`
中的组件调用；任务退出路径按当前任务处理，不照抄整个历史方法。

## Tab 与页面配置

- [SettingsController.kt](../../../../windows/app/src/main/kotlin/club/xiaojiawei/hs/app/controller/javafx/settings/SettingsController.kt)：
  `windowMap` 关联 Tab 与页面配置；`loadTab(tab)` 在 `tab.content == null` 时加载内容，保存 controller，并衔接 `StageHook`；
  `onShown` 处理初始选中页。
- 该控制器还为设置搜索服务预加载部分页面。这是搜索功能的行为，不作为普通多 Tab 页面一次加载所有内容的范例。
- [WindowEnum.kt](../../../../windows/app/src/main/kotlin/club/xiaojiawei/hs/app/enums/WindowEnum.kt)：页面资源和窗口配置的定义。
- [WindowUtil.kt](../../../../windows/app/src/main/kotlin/club/xiaojiawei/hs/app/utils/WindowUtil.kt)：
  `showStage`、`getLoader`、`loadRoot` 等接入方法。目前 `getLoader` 和 `loadRoot` 按 `WindowEnum.fxmlName` 加载
  FXML，不能假定已经提供接收 DSL 工厂的重载。

## Compose 插件设置页

- 插件设置契约见 [ConfigurablePlugin.kt](../../../../android/hs-plugin-config-compose/src/main/kotlin/club/xiaojiawei/hs/sdk/config/compose/ConfigurablePlugin.kt) 和 [PluginConfigPage.kt](../../../../android/hs-plugin-config-compose/src/main/kotlin/club/xiaojiawei/hs/sdk/config/compose/PluginConfigPage.kt)。
