## hs-common

此模块提供 Kotlin/JVM 通用扩展函数、集合工具和通配符 Trie，生产依赖仅包含 Kotlin 标准库。

[Windows 应用](../../windows/app) 与 [hs-builtin-strategy](../../windows/hs-builtin-strategy) 按需直接依赖本模块；工具不通过插件 SDK 暴露。桌面输入、原生库、应用线程池、日志配置和游戏阶段代码由 app 持有。

## 协议

本项目遵循 **[GPL3.0 开源协议](LICENSE)**。
