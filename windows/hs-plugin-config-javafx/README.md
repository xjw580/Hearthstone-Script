# 插件配置

`hs-plugin-config` 提供插件 JavaFX 设置页面接口。配置编辑与快照契约位于 `hs-plugin-sdk`，文件存储实现位于 `hs-plugin-runtime`；宿主负责加载、保存配置并将配置提供给策略。

## 添加依赖

插件需要引入与宿主 SDK 版本一致的 `hs-plugin-sdk` 和 `hs-plugin-config`。宿主提供这些依赖，插件使用 `provided` 作用域：

```xml
<dependency>
    <groupId>club.xiaojiawei.hs</groupId>
    <artifactId>hs-plugin-sdk</artifactId>
    <version>1.0.0</version>
    <scope>provided</scope>
</dependency>
<dependency>
    <groupId>club.xiaojiawei.hs</groupId>
    <artifactId>hs-plugin-config</artifactId>
    <version>1.0.0</version>
    <scope>provided</scope>
</dependency>
```

## 提供设置页面

插件入口类除了实现 `StrategyPlugin`，还需实现 `ConfigurablePlugin`：

```kotlin
override fun createSettingsPage(config: PluginConfig): PluginConfigPage {
    return ExampleSettingsPage(config)
}
```

宿主在 JavaFX 界面线程创建页面。`PluginConfigPage.content()` 返回页面根节点；页面有需要释放的资源时，实现 `close()`。

`PluginConfig` 是页面的配置编辑副本，键和值均为字符串：

- `snapshot()` 或 `get(key)`：读取编辑值。
- `put(key, value)` 和 `remove(key)`：修改编辑值。
- `save()`：异步保存调用时的编辑值，返回 `CompletionStage<Unit>`。

页面负责输入校验及保存结果的展示。保存完成回调更新 JavaFX 控件时，使用 `Platform.runLater` 切回界面线程。例如：

```kotlin
saveButton.setOnAction {
    val value = messageField.text
    if (value.isNotBlank()) {
        config.put("message", value)
        saveButton.isDisable = true
        config.save().whenComplete { _, failure ->
            Platform.runLater {
                saveButton.isDisable = false
                statusLabel.text = if (failure == null) "配置已保存" else "保存失败：${failure.message}"
            }
        }
    }
}
```

保存期间再次调用同一编辑副本的 `save()` 会失败。修改编辑值本身不会持久化；只有保存成功后策略才能读取保存的值。

## 在策略中读取

宿主通过 `PluginContext` 提供配置。初始化和创建策略会话时可以读取 `context.configSnapshot`；决策时可以从 `DecisionContext.configSnapshot` 读取配置。

```kotlin
val message = context.configSnapshot["message"] ?: "默认说明"
```

配置不存在时由插件提供默认值，并负责将字符串转换成需要的类型。保存成功后宿主调用插件的 `onConfigChanged(config)`，插件可以在此处理配置变更。

完整插件和页面示例见 [hs-plugin-template](../../hs-plugin-template/src/main/kotlin/club/xiaojiawei/hs/template/strategy/)。
