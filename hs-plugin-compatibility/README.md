# 插件 SDK 兼容性检查

`hs-plugin-compatibility` 检查已编译插件及随包依赖对目标 SDK 的静态二进制接口引用。模块只提供检查 API，不接入插件加载器或界面，不加载或执行被检查的类。

## 使用

```kotlin
import club.xiaojiawei.hs.compatibility.SdkCompatibilityChecker
import java.nio.file.Path

val report = SdkCompatibilityChecker.check(
    pluginJars = listOf(
        Path.of("plugin.jar"),
        Path.of("lib/helper.jar"),
    ),
    sdkJars = listOf(
        Path.of("hs-plugin-sdk-1.0.0.jar"),
        Path.of("hs-game-api-1.0.0.jar"),
    ),
    sdkPackages = setOf(
        "club.xiaojiawei.hs.sdk",
        "club.xiaojiawei.hs.api",
        "club.xiaojiawei.hs.log",
    ),
    hostDependencies = listOf(Path.of("kotlin-stdlib-2.2.0.jar")),
)

println(report.status)
report.problems.forEach { problem ->
    println("${problem.archive}: ${problem.source} -> ${problem.target}: ${problem.message}")
}
```

- `pluginJars`：插件主 JAR 和全部随包依赖，均扫描方法体。
- `sdkJars`：目标 SDK 的 JAR，以及 SDK 使用的公开 API 模块。无需提供旧 SDK JAR。
- `sdkPackages`：SDK 拥有的包及子包，用于识别目标 SDK 中已经删除的类型。不要将插件自己的包纳入此集合。
- `hostDependencies`：宿主共享的其他依赖，仅用于解析签名和继承关系。插件涉及 JavaFX 等类型时也需提供相应 JAR。

目标 SDK 和宿主依赖优先于插件内同名类型。插件自带的 SDK 包不作为目标 SDK 的替代定义。同一输入分组的重复类型会使检查不完整。

## 结果

| 状态 | 含义 |
| --- | --- |
| `COMPATIBLE` | 在本模块检查范围内未发现接口兼容性问题 |
| `INCOMPATIBLE` | 发现无法满足的静态接口契约 |
| `INCOMPLETE` | 输入不可读、字节码无法解析或分析依赖缺失，不能给出完整结论 |

`problems` 保留 JAR 路径、引用所在类或成员、目标 JVM 符号、问题类型和原因。存在不完整项时状态为 `INCOMPLETE`，已经确定的不兼容项仍保留在列表中。

## 检查范围

- 指令、字段和方法描述符、类字面量、数组、异常处理器中的类型引用。
- 方法和字段的完整 JVM 签名、可见性、静态属性；构造器、父类和父接口中的成员解析。
- 具体插件类对 SDK 抽象方法的实现，包括继承实现、默认方法的选择及冲突。
- 类与接口互换、抽象类实例化、final 类型与方法、final 字段写入和 sealed 继承限制。
- 方法句柄、动态常量和 `invokedynamic` 的静态引用；标准 `LambdaMetafactory` 生成的 Lambda 接口契约。
- 编译器生成的桥接方法、默认参数辅助方法等，按其实际 JVM 签名检查。

未引用且未参与实现契约的 SDK 类型和成员变化不会使插件失败。每个插件类都会扫描，不以程序入口做调用可达性裁剪。

## 边界

这是静态符号与接口实现检查，不是完整的 JVM 字节码验证器。它不分析内部实现、字符串反射、运行时生成代码、JNI、泛型和注解的反射语义，也不执行自定义 bootstrap 方法。不做操作数栈数据流分析，因此不验证参数/返回值的可赋值性变化、protected 接收者约束等依赖实际数据流的规则。内联常量无法恢复为原字段引用。

检查按类路径模式执行，不检查 JPMS 模块导出或自定义类加载器规则。多版本 JAR 和平台类型取当前运行 JVM 的视图；应在与目标宿主相同的 JDK 上执行。不能解析的 class 文件会报告 `INCOMPLETE`。

## 测试

在仓库根目录执行：

```powershell
.\gradlew.bat --configure-on-demand :hs-plugin-compatibility:test
```

仓库构建使用 JDK 25 工具链。测试通过 JDK 编译器将插件编译到旧 SDK，再针对目标 SDK 检查。
