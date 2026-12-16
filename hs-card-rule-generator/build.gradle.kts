import org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile

plugins {
    `java-library`
    id("org.jetbrains.kotlin.jvm")
}

val ruleCore = project(":shared:hs-card-rule-core")

dependencies {
    api(project(":shared:hs-card-rule-core"))
    implementation(project(":shared:hs-game-api"))
    implementation("org.xerial:sqlite-jdbc:3.47.0.0")
    implementation("com.fasterxml.jackson.core:jackson-databind:2.18.0")
    compileOnly("org.jetbrains.kotlin:kotlin-compiler-embeddable:2.4.21")
    testImplementation(project(":shared:hs-simulation"))
    testRuntimeOnly("org.jetbrains.kotlin:kotlin-compiler-embeddable:2.4.21")
}

tasks.named<KotlinJvmCompile>("compileTestKotlin") {
    compilerOptions.freeCompilerArgs.add(providers.provider {
        val coreOutput = ruleCore.layout.buildDirectory.get().asFile
        val generatorClasses = layout.buildDirectory.get().asFile.resolve("classes/kotlin/main")
        val coreClasses = coreOutput.resolve("classes/kotlin/main")
        val coreJar = coreOutput.resolve("libs/${ruleCore.name}-${ruleCore.version}.jar")
        "-Xfriend-paths=$generatorClasses,$coreClasses,$coreJar"
    })
}

val runtimeLibraries = configurations.runtimeClasspath

val executableJar = tasks.register<Jar>("executableJar") {
    group = "distribution"
    description = "生成卡牌规则工具的可执行 JAR"
    archiveClassifier.set("cli")
    from(sourceSets.main.get().output)
    inputs.files(runtimeLibraries)
    manifest.attributes["Main-Class"] = "club.xiaojiawei.hs.generator.CardRuleGeneratorKt"
    doFirst {
        manifest.attributes["Class-Path"] = runtimeLibraries.get().files.joinToString(" ") { "lib/${it.name}" }
    }
}

val copyRuntimeDependencies = tasks.register<Sync>("copyRuntimeDependencies") {
    group = "preparation"
    description = "将卡牌规则工具的运行依赖复制到 lib 目录"
    from(runtimeLibraries)
    into(layout.buildDirectory.dir("libs/lib"))
}

tasks.assemble {
    dependsOn(executableJar, copyRuntimeDependencies)
}
