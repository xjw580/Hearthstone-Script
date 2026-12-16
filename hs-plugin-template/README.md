# hs-plugin-template

策略插件开发模板，展示插件入口、策略会话、卡牌规则、配置、设置页面和服务注册。

插件接口说明见 [hs-plugin-sdk](../shared/hs-plugin-sdk/README.md)，配置接口说明见 [hs-plugin-config](../windows/hs-plugin-config-javafx/README.md)。

在仓库根目录使用 Gradle 构建模板。

```powershell
.\gradlew.bat --configure-on-demand :hs-plugin-template:build
```

复制模板开发第三方插件时，可以保留 `pom.xml` 和 `src/` 并使用 Maven 构建。使用本仓 SDK 开发时，先从仓库根目录将 SDK 依赖安装到本地 Maven 仓库，再使用 JDK 25 在插件项目目录执行 `mvn package`。

```powershell
.\gradlew.bat --configure-on-demand :shared:hs-game-api:publishToMavenLocal :shared:hs-game-log:publishToMavenLocal :shared:hs-game-core:publishToMavenLocal :shared:hs-plugin-sdk:publishToMavenLocal :windows:hs-plugin-config-javafx:publishToMavenLocal :shared:hs-plugin-runtime:publishToMavenLocal :hs-sdk-testkit:publishToMavenLocal
```
