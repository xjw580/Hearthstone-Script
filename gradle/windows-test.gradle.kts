import org.gradle.testing.jacoco.tasks.JacocoReport
import org.gradle.testing.jacoco.plugins.JacocoTaskExtension

apply(plugin = "jacoco")

val modules = subprojects.filter {
    it.path.startsWith(":shared:") ||
            it.path in setOf(
        ":windows:app", ":windows:hs-builtin-strategy", ":windows:hs-plugin-config-javafx",
        ":hs-card-extractor", ":hs-card-rule-generator", ":hs-plugin-template", ":hs-sdk-testkit"
    )
}
val integrationModules = setOf(":windows:app", ":hs-sdk-testkit", ":shared:hs-host-core", ":shared:hs-plugin-runtime")
val desktop = project(":windows:app")
val requiredUnits = setOf(
    ":hs-card-rule-generator", ":windows:app", ":shared:hs-auth-core", ":shared:hs-common",
    ":shared:hs-game-log", ":shared:hs-game-core", ":shared:hs-game-replay", ":shared:hs-game-automation",
    ":shared:hs-simulation", ":shared:hs-builtin-strategy-core", ":shared:hs-vision", ":shared:hs-plugin-sdk"
)
val unitModules = modules.filter { module ->
    module.path in requiredUnits || module.fileTree("src/test") {
        include("**/*Test.kt", "**/*Test.java")
        exclude("**/*IntegrationTest.*", "**/*VisionTest.*", "**/*UiTest.*")
    }.files.isNotEmpty()
}

fun Task.requireCompleted() {
    check(state.executed && !state.noSource && (!state.skipped || state.upToDate)) {
        "必测任务未执行 $path"
    }
}

fun suite(name: String, paths: Collection<String>, task: String) = tasks.register(name) {
    group = "verification"
    description = "运行并校验 Windows 各模块的 $task 测试"
    dependsOn(paths.map { "$it:$task" })
    doLast {
        for (path in paths) {
            val test = project(path).tasks.getByName(task) as Test
            test.requireCompleted()
            val reports = test.reports.junitXml.outputLocation.get().asFile.listFiles().orEmpty()
                .filter { it.name.startsWith("TEST-") && it.extension == "xml" }
            check(reports.isNotEmpty()) { "未发现测试结果 ${test.path}" }
        }
    }
}

val unit = suite("windowsUnitTest", unitModules.map { it.path }, "test")
val integration = suite("windowsIntegrationTest", integrationModules, "integrationTest")
val vision = suite("windowsVisionTest", listOf(desktop.path), "visionTest")
val ui = suite("windowsUiTest", listOf(desktop.path), "uiTest")
val fullVision = suite("windowsFullVisionTest", listOf(desktop.path), "fullVisionTest")

val coverage = tasks.register<JacocoReport>("windowsCoverageReport") {
    group = "verification"
    description = "生成 Windows 测试覆盖率报告"
    dependsOn(unit, integration, vision)
    doFirst {
        check(executionData.files.isNotEmpty() && executionData.files.all { it.length() > 0 }) {
            "缺少 JaCoCo 执行数据"
        }
    }
    reports {
        html.required.set(true)
        xml.required.set(true)
    }
}

for (module in modules) {
    module.pluginManager.withPlugin("org.jetbrains.kotlin.jvm") {
        module.pluginManager.apply("jacoco")
        val sets = module.extensions.getByType<SourceSetContainer>()
        val main = sets.getByName("main")
        val tests = sets.getByName("test")
        val ordinary = module.tasks.named<Test>("test") {
            exclude("**/*IntegrationTest*.class", "**/*VisionTest*.class", "**/*UiTest*.class")
        }
        val measured = mutableListOf<TaskProvider<Test>>()
        if (module in unitModules) measured += ordinary

        fun isolated(name: String, suffix: String) = module.tasks.register<Test>(name) {
            group = "verification"
            description = "独立运行以 ${suffix}Test 结尾的测试"
            testClassesDirs = tests.output.classesDirs
            classpath = tests.runtimeClasspath
            include("**/*${suffix}Test.class")
            val work = module.layout.buildDirectory.dir("tmp/$name/测试 目录")
            workingDir(work)
            doFirst {
                val directory = work.get().asFile
                directory.deleteRecursively()
                check(directory.mkdirs())
                systemProperty("java.io.tmpdir", directory.absolutePath)
            }
            outputs.upToDateWhen { false }
        }

        if (module.path in integrationModules) measured += isolated("integrationTest", "Integration")
        if (module == desktop) {
            module.tasks.named<Test>("integrationTest") {
                doFirst { systemProperty("desktop.test.classpath", classpath.asPath) }
            }
            val publicVision = isolated("visionTest", "Vision")
            publicVision.configure { exclude("**/PrivateVisionTest*.class") }
            measured += publicVision
            isolated("fullVisionTest", "Vision").configure {
                module.providers.environmentVariable("HS_VISION_SAMPLES").orNull?.let {
                    systemProperty("vision.samples", it)
                }
                doLast {
                    check(reports.junitXml.outputLocation.get().asFile.listFiles().orEmpty().any {
                        it.name.endsWith(".PrivateVisionTest.xml")
                    }) { "未发现私有视觉样本测试" }
                }
            }
            isolated("uiTest", "Ui").configure {
                systemProperty("ui.reports", module.layout.buildDirectory.dir("reports/ui").get().asFile)
            }
        }
        module.tasks.withType<Test>().configureEach {
            testLogging {
                events("failed", "skipped")
                exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
            }
            addTestListener(object : TestListener {
                override fun beforeSuite(suite: TestDescriptor) {}
                override fun beforeTest(test: TestDescriptor) {}
                override fun afterTest(test: TestDescriptor, result: TestResult) {}
                override fun afterSuite(suite: TestDescriptor, result: TestResult) {
                    if (suite.parent == null) check(result.skippedTestCount == 0L) {
                        "${path} 跳过了 ${result.skippedTestCount} 个测试"
                    }
                }
            })
        }
        coverage.configure {
            dependsOn(module.tasks.named("classes"))
            sourceDirectories.from(main.allSource.srcDirs.filter { it.startsWith(module.file("src/main")) })
            classDirectories.from(main.output.classesDirs.asFileTree.matching {
                exclude(
                    "**/generated/**", "**/controller/javafx/**", "**/component/**", "**/view/**",
                    "**/runtime/visual/PageControls*.class", "**/app/plugin/ResultTemplates.class",
                    "**/app/plugin/ObjectTemplates.class"
                )
            })
            for (provider in measured) {
                executionData.from(provider.map { it.extensions.getByType<JacocoTaskExtension>().destinationFile!! })
            }
        }
    }
}

val regular = tasks.register("windowsCheck") {
    group = "verification"
    description = "执行 Windows 常规测试并生成覆盖率报告"
    dependsOn(coverage)
    doLast {
        listOf(unit, integration, vision, coverage).forEach { it.get().requireCompleted() }
        check(coverage.get().reports.xml.outputLocation.get().asFile.length() > 0)
    }
}
tasks.register("windowsReleaseCheck") {
    group = "verification"
    description = "执行 Windows 发布测试和分发包验收"
    dependsOn(regular, fullVision, ui, ":windows:app:verifyWindowsLauncher")
    doLast {
        listOf(regular, fullVision, ui).forEach { it.get().requireCompleted() }
        for (name in listOf("verifyWindowsJvmPackage", "verifyWindowsLauncher")) {
            val task = desktop.tasks.getByName(name)
            check(task.state.executed && !task.state.skipped) { "未完成 ${task.path}" }
        }
    }
}
desktop.tasks.matching { it.name in setOf("embedWindowsJar", "buildWindowsNative") }.configureEach {
    mustRunAfter(regular, fullVision, ui)
}
