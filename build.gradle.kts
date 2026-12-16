import org.jetbrains.kotlin.gradle.dsl.JvmDefaultMode
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension

plugins {
    id("com.android.application").apply(false)
    id("com.android.library").apply(false)
    id("org.jetbrains.kotlin.jvm").apply(false)
    id("org.jetbrains.kotlin.plugin.compose").apply(false)
    id("org.jetbrains.kotlin.plugin.serialization").apply(false)
}

val androidLibraries = setOf(
    "hs-auth-core",
    "hs-builtin-strategy-core",
    "hs-card-rule-core",
    "hs-common",
    "hs-game-automation",
    "hs-game-api",
    "hs-game-core",
    "hs-game-log",
    "hs-game-replay",
    "hs-host-core",
    "hs-plugin-runtime",
    "hs-plugin-sdk",
    "hs-simulation",
    "hs-vision",
)

val sdkArtifacts = setOf(
    "hs-game-api",
    "hs-game-core",
    "hs-game-log",
    "hs-plugin-config-javafx",
    "hs-plugin-runtime",
    "hs-plugin-sdk",
    "hs-sdk-testkit",
)

val publicRoot = project(":windows:app").projectDir.resolve("../..")
val releaseNotesDir by extra(publicRoot.resolve("doc/releases"))
apply(from = publicRoot.resolve("gradle/release-version.gradle.kts"))
val windowsVersion = version
val sdkVersion = "1.0.0"

allprojects {
    group = "club.xiaojiawei.hs"
    version = when (name) {
        in sdkArtifacts, "hs-builtin-strategy", "hs-builtin-strategy-core", "hs-plugin-template" -> sdkVersion
        else -> windowsVersion
    }
}

apply(from = publicRoot.resolve("gradle/windows-test.gradle.kts"))

subprojects {
    plugins.withId("org.jetbrains.kotlin.jvm") {
        tasks.withType<Jar>().configureEach {
            includeEmptyDirs = false
        }
        val targetVersion = if (name in androidLibraries) 17 else 21
        val useCompatibility = path == ":windows:app"
        extensions.configure<KotlinJvmProjectExtension> {
            jvmToolchain(25)
            compilerOptions {
                jvmTarget.set(JvmTarget.fromTarget(targetVersion.toString()))
                if (!useCompatibility) jvmDefault.set(JvmDefaultMode.NO_COMPATIBILITY)
                if (targetVersion == 17) freeCompilerArgs.add("-Xjdk-release=17")
            }
        }
        extensions.configure<JavaPluginExtension> {
            sourceCompatibility = JavaVersion.toVersion(targetVersion)
            targetCompatibility = JavaVersion.toVersion(targetVersion)
        }
        tasks.withType<JavaCompile>().configureEach {
            options.release.set(targetVersion)
            options.encoding = "UTF-8"
        }
        tasks.withType<Test>().configureEach {
            useJUnitPlatform()
        }
        dependencies.add("testImplementation", "org.junit.jupiter:junit-jupiter:5.10.3")
        dependencies.add("testRuntimeOnly", "org.junit.platform:junit-platform-launcher:1.10.3")

        if (name in sdkArtifacts) {
            pluginManager.apply("maven-publish")
            extensions.configure<PublishingExtension> {
                publications.create<MavenPublication>("mavenJava") {
                    from(components["java"])
                    if (path == ":windows:hs-plugin-config-javafx") artifactId = "hs-plugin-config"
                }
            }
        }
    }
}
