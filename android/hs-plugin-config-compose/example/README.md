# Compose DEX 插件示例

从仓库根目录执行以下命令。Gradle 通过组合构建引用仓库内的 Compose 设置接口。

```powershell
.\gradlew.bat -p android/hs-plugin-config-compose/example assembleDexPluginSample
```

在安卓应用的「策略与插件」页导入 `android/hs-plugin-config-compose/example/build/outputs/plugin/compose-sample-plugin.jar`。打开「Compose 示例」的设置，修改并保存等待说明。在运行页选择「练习模式」和「等待示例」。策略将用保存的文字反馈等待原因。

任务将示例自身的 Kotlin 类转换为 DEX，与策略 SPI 和 SDK 契约清单打成 JAR。SDK、Compose 设置接口和 Compose 运行库由 Android 宿主提供。
