import java.util.UUID
import org.gradle.api.artifacts.component.ModuleComponentIdentifier

plugins {
    application
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
}

val desktopMain = "club.xiaojiawei.hs.app.MainKt"
val archiveName = "hs-script_${project.version}"
val windowsJavaFx = "27.0.1"
val publicRoot = layout.projectDirectory.dir("../..")
apply(from = publicRoot.file("gradle/visual-references.gradle.kts"))

application {
    mainClass.set(desktopMain)
}

dependencies {
    implementation(project(":shared:hs-auth-core"))
    implementation(project(":shared:hs-common"))
    implementation(project(":shared:hs-game-automation"))
    implementation(project(":windows:hs-builtin-strategy"))
    implementation(project(":hs-card-extractor"))
    implementation(project(":hs-card-rule-generator"))
    implementation(project(":shared:hs-game-replay"))
    implementation(project(":shared:hs-host-core"))
    implementation(project(":windows:hs-plugin-config-javafx"))
    implementation(project(":shared:hs-plugin-runtime"))
    implementation(project(":shared:hs-simulation"))

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.3")
    implementation(kotlin("reflect"))
    implementation("org.slf4j:slf4j-api:2.0.9")
    implementation("ch.qos.logback:logback-classic:1.5.13")
    implementation("io.github.oshai:kotlin-logging-jvm:7.0.14")
    implementation("org.jocl:jocl:2.0.5")
    implementation("org.openpnp:opencv:4.9.0-0")
    implementation(project(":shared:hs-vision"))
    implementation("com.github.nguyenq:tess4j:tess4j-5.16.0") {
        exclude(group = "org.apache.pdfbox", module = "pdfbox")
        exclude(group = "org.apache.pdfbox", module = "pdfbox-tools")
        exclude(group = "org.apache.pdfbox", module = "jbig2-imageio")
        exclude(group = "org.jboss", module = "jboss-vfs")
    }
    implementation("org.ini4j:ini4j:0.5.4")
    implementation("org.xerial:sqlite-jdbc:3.47.0.0")
    implementation("org.springframework:spring-beans:6.1.14")
    implementation("org.springframework:spring-core:6.1.14")
    implementation("org.springframework:spring-web:6.1.5")
    implementation("com.fasterxml.jackson.core:jackson-databind:2.18.0")
    implementation("com.fasterxml.jackson.datatype:jackson-datatype-jsr310:2.18.0")
    implementation("com.fasterxml.jackson.module:jackson-module-kotlin:2.18.0")
    implementation("com.melloware:jintellitype:1.4.1")
    implementation("net.java.dev.jna:jna:5.14.0")
    implementation("net.java.dev.jna:jna-platform:5.14.0")

    for (module in listOf("base", "controls", "fxml", "graphics", "swing")) {
        implementation("org.openjfx:javafx-$module:$windowsJavaFx:win")
    }
    implementation(libs.javafx.ui)
    implementation(libs.javafx.kt) {
        exclude(group = "com.github.xjw580", module = "javafx-ui")
        exclude(group = "club.xiaojiawei", module = "javafx-ui")
    }
    implementation(libs.javafx.md) {
        exclude(group = "com.github.xjw580", module = "javafx-svg")
        exclude(group = "club.xiaojiawei", module = "javafx-svg")
    }
    testImplementation(kotlin("test-junit5"))
}

configurations.runtimeClasspath {
    exclude(group = "com.google.errorprone", module = "error_prone_annotations")
}

val desktopJava = javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(25)) }
val visualOutput = layout.buildDirectory.dir("generated/sources/visual")

kotlin.sourceSets.main {
    kotlin.srcDir(files(visualOutput).builtBy(tasks.named("generateVisualReferences")))
}

tasks.processResources {
    inputs.property("appVersion", project.version)
    from(publicRoot.dir("static")) {
        include("favicon.png", "payment-code.jpg", "channel.jpg")
        into("resources/img")
    }
    from(publicRoot.file("static/android-channel.jpg")) {
        into("fxml")
    }
    from(publicRoot.file("doc/releases/${project.version}.md")) {
        rename { "release-notes.md" }
    }
    from("src/main/resources-filtered") {
        filesMatching("build.info") {
            expand(
                "project" to mapOf("version" to project.version, "artifactId" to project.name),
                "run" to mapOf("mode" to "jar"),
            )
        }
    }
}

tasks.test {
    workingDir(rootProject.projectDir)
    for (property in listOf(
        "vision.benchmark",
        "vision.ocr.dataPath",
        "hearthstone.dir",
        "confirmation.samples",
        "confirmation.minion.samples",
    )) {
        providers.systemProperty(property).orNull?.let { systemProperty(property, it) }
    }
}

val runtimeJars = configurations.runtimeClasspath
val unclassifiedJavaFxJars = runtimeJars.get().incoming.artifacts.resolvedArtifacts.map { artifacts ->
    artifacts.filter { artifact ->
        val component = artifact.id.componentIdentifier
        component is ModuleComponentIdentifier && component.group == "org.openjfx" &&
            artifact.file.name == "${component.module}-${component.version}.jar"
    }.map { it.file }.toSet()
}
val windowsRuntimeJars = runtimeJars.get().filter { it !in unclassifiedJavaFxJars.get() }
val windowsNativeExcludes = mapOf(
    "org.openpnp:opencv" to listOf("nu/pattern/opencv/linux/**", "nu/pattern/opencv/osx/**"),
    "org.xerial:sqlite-jdbc" to listOf(
        "org/sqlite/native/Linux*/**", "org/sqlite/native/Mac/**", "org/sqlite/native/FreeBSD/**",
        "org/sqlite/native/Windows/armv7/**", "org/sqlite/native/Windows/aarch64/**",
    ),
    "net.java.dev.jna:jna" to listOf("com/sun/jna/**/libjnidispatch.*", "com/sun/jna/win32-aarch64/**"),
    "org.jocl:jocl" to listOf("lib/libJOCL*"),
    "org.lz4:lz4-java" to listOf("net/jpountz/util/linux/**", "net/jpountz/util/darwin/**"),
)
val windowsNativeArtifacts = runtimeJars.get().incoming.artifacts.resolvedArtifacts.map { artifacts ->
    artifacts.filter {
        val component = it.id.componentIdentifier
        component is ModuleComponentIdentifier && "${component.group}:${component.module}" in windowsNativeExcludes
    }.associate { artifact ->
        val component = artifact.id.componentIdentifier as ModuleComponentIdentifier
        "${component.group}:${component.module}" to artifact.file
    }
}
val packageWindowsNativeLibraries = windowsNativeExcludes.map { (module, exclusions) ->
    val source = windowsNativeArtifacts.map { it.getValue(module) }
    tasks.register<Zip>("packageWindows-${module.substringAfter(':')}") {
        group = "distribution"
        description = "打包 Windows 依赖 ${module.substringAfter(':')}，剔除不需要的原生文件"
        archiveFileName.set(source.map { it.name })
        destinationDirectory.set(layout.buildDirectory.dir("windows-native-libs"))
        from(source.map { zipTree(it) }) { exclude(exclusions) }
    }
}
tasks.jar {
    archiveFileName.set("$archiveName.jar")
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
    exclude(
        "visual-templates/**", "bat/**", "exe/**", "tools/**", "build/**",
        "resources/img/**", "resources/tessdata/**", "dll/**", "logback.xml",
        "app.manifest", "app.rc", "app.res", "manifest.json", "licenses/**",
    )
    manifest.attributes("Main-Class" to desktopMain)
    inputs.files(windowsRuntimeJars)
    doFirst {
        val classPath = windowsRuntimeJars.map { "lib/${it.name}" }.sorted().joinToString(" ")
        manifest.attributes("Class-Path" to classPath)
    }
}

val resources = layout.projectDirectory.dir("src/main/resources")

val isWindows = providers.systemProperty("os.name").map { it.startsWith("Windows", ignoreCase = true) }.get()
val appVersion = project.version.toString()
val releaseJar = providers.gradleProperty("releaseJar")
val selectedWindowsJar = releaseJar
    .map { rootProject.layout.projectDirectory.file(it) }
    .orElse(tasks.jar.flatMap { it.archiveFile })
val nativeRepo = providers.gradleProperty("hsNativeRepo").map { rootProject.file(it) }
val packageDate = providers.gradleProperty("hsPackageDate")
val windowsReleaseStaging = layout.buildDirectory.dir("windows-release/${UUID.randomUUID()}")
val embeddedWindowsFiles = windowsReleaseStaging.map { it.dir("package") }
val windowsPrebuiltScript = resources.file("build/windows-prebuilts.ps1")

val buildWindowsNative = tasks.register<Exec>("buildWindowsNative") {
    group = "manual"
    description = "根据发布 JAR 构建 Windows 原生文件"
    if (!releaseJar.isPresent) dependsOn(tasks.jar)
    onlyIf("the build targets Windows and a native repository is specified") { isWindows && nativeRepo.isPresent }
    inputs.file(selectedWindowsJar)
    inputs.property("appVersion", appVersion)
    inputs.property("packageDate", packageDate).optional(true)
    outputs.upToDateWhen { false }
    doFirst {
        val repo = nativeRepo.get()
        val script = repo.resolve("scripts/package.ps1")
        require(script.isFile) { "Windows native build script is missing: ${script.absolutePath}" }
        workingDir(repo)
        commandLine(
            "pwsh", "-NoProfile", "-NonInteractive", "-File", script.absolutePath,
            "-JarPath", selectedWindowsJar.get().asFile.absolutePath,
            "-AppVersion", appVersion,
            "-ResourceDir", resources.asFile.absolutePath,
        )
        packageDate.orNull?.let { args("-PackageDate", it) }
    }
}

val embedWindowsJar = tasks.register<Exec>("embedWindowsJar") {
    group = "distribution"
    description = "将发布 JAR 嵌入 Windows 启动器"
    onlyIf("the JVM distribution targets Windows") { isWindows }
    if (nativeRepo.isPresent) dependsOn(buildWindowsNative)
    if (!releaseJar.isPresent) dependsOn(tasks.jar)
    inputs.files(resources.dir("exe"), resources.dir("dll"), resources.dir("tools"))
    inputs.file(selectedWindowsJar)
    inputs.file(windowsPrebuiltScript)
    inputs.property("appVersion", appVersion)
    outputs.dir(embeddedWindowsFiles)
    doFirst {
        commandLine(
            "pwsh", "-NoProfile", "-NonInteractive", "-File", windowsPrebuiltScript.asFile,
            "-JarPath", selectedWindowsJar.get().asFile.absolutePath,
            "-SourceDir", resources.asFile, "-OutputDir", embeddedWindowsFiles.get().asFile,
        )
    }
}

val packageWindowsJvm = tasks.register<Zip>("packageWindowsJvm") {
    group = "manual"
    description = "打包 Windows JVM 分发程序"
    onlyIf("the JVM distribution targets Windows") { isWindows }
    archiveFileName.set("$archiveName.zip")
    destinationDirectory.set(layout.buildDirectory.dir("distributions"))
    duplicatesStrategy = DuplicatesStrategy.FAIL
    from(embedWindowsJar)
    from(windowsRuntimeJars.filter { it !in windowsNativeArtifacts.get().values }) { into("lib") }
    from(packageWindowsNativeLibraries) { into("lib") }
    from(tasks.processResources) { include("resources/img/**") }
    val templateDirectory = "data/visual-templates/large-screen"
    from(publicRoot.dir(templateDirectory)) {
        into(templateDirectory)
        include("**/*.json", "**/*.mt", "**/*.bin", "**/*.ini")
        exclude("images/**", "**/*.draft.json")
        includeEmptyDirs = false
    }
    from(publicRoot.file("data/visual-templates/game-layout.json")) { into("data/visual-templates") }
    from(publicRoot) {
        include("doc/常见问题.md", "doc/项目打包构建.md", "LICENSE")
    }
    from(resources) { include("logback.xml") }
    from(resources.dir("bat")) { include("create-aot.bat", "unlock.bat") }
}

val windowsSmokePackage = windowsReleaseStaging.map { it.dir("验收 路径") }
val extractWindowsJvmPackage = tasks.register<Sync>("extractWindowsJvmPackage") {
    group = "distribution"
    description = "解压 Windows 分发包供验收"
    onlyIf("the JVM distribution targets Windows") { isWindows }
    from(packageWindowsJvm.flatMap { it.archiveFile }.map { zipTree(it) })
    into(windowsSmokePackage)
}

val verifyWindowsJvmPackage = tasks.register<Exec>("verifyWindowsJvmPackage") {
    group = "manual"
    description = "检查 Windows JVM 分发包及外部插件加载"
    dependsOn(extractWindowsJvmPackage)
    doFirst {
        check(isWindows) { "Windows 包验收需要 Windows" }
        commandLine(
            "pwsh", "-NoProfile", "-NonInteractive", "-File", resources.file("build/test-jvm-package.ps1").asFile,
            "-PackageDirectory", windowsSmokePackage.get().asFile,
            "-PrebuiltDirectory", resources.asFile,
            "-JarPath", selectedWindowsJar.get().asFile.absolutePath,
            "-JdkHome", desktopJava.get().metadata.installationPath.asFile.absolutePath,
            "-NativeProbe", publicRoot.file("gradle/WindowsNativeSmoke.java").asFile,
        )
    }
}

val verifyWindowsLauncher = tasks.register<Exec>("verifyWindowsLauncher") {
    group = "verification"
    description = "验证解压后的主窗口、正常退出与再次启动"
    dependsOn(verifyWindowsJvmPackage)
    doFirst {
        commandLine(
            "pwsh",
            "-NoProfile",
            "-NonInteractive",
            "-File",
            publicRoot.file("gradle/test-windows-launcher.ps1").asFile,
            "-PackageDirectory",
            windowsSmokePackage.get().asFile,
            "-ReportDirectory",
            layout.buildDirectory.dir("reports/launcher").get().asFile,
        )
    }
}

val windowsReleaseTasks = listOf(
    buildWindowsNative, embedWindowsJar,
    packageWindowsJvm, extractWindowsJvmPackage, verifyWindowsJvmPackage, verifyWindowsLauncher,
)
val cleanWindowsReleaseStaging = tasks.register<Delete>("cleanWindowsReleaseStaging") {
    group = "build"
    description = "清理 Windows 发布任务的临时目录"
    delete(windowsReleaseStaging)
    mustRunAfter(windowsReleaseTasks)
}
windowsReleaseTasks.forEach { it.configure { finalizedBy(cleanWindowsReleaseStaging) } }
