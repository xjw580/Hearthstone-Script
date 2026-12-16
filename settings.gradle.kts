pluginManagement {
    repositories {
        mavenCentral()
        google()
        gradlePluginPortal()
    }

    plugins {
        id("com.android.application").version("9.1.1")
        id("com.android.library").version("9.1.1")
        id("org.jetbrains.kotlin.jvm").version("2.4.21")
        id("org.jetbrains.kotlin.plugin.compose").version("2.4.21")
        id("org.jetbrains.kotlin.plugin.serialization").version("2.4.21")
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    versionCatalogs {
        create("libs") {
            val fxLibraryGroup = providers.gradleProperty("useJitPack")
                .map {
                    if (it.toBoolean()) "com.github.xjw580"
                    else "club.xiaojiawei"
                }
                .orElse("com.github.xjw580")
                .get()
            library("javafx-ui", fxLibraryGroup, "javafx-ui").version("3.4.4")
            library("javafx-kt", fxLibraryGroup, "javafx-kt").version("0.3.2")
            library("javafx-md", fxLibraryGroup, "javafx-md").version("1.0.0")
        }
    }
    repositories {
        mavenLocal {
            content {
                includeGroup("com.github.xjw580")
                includeGroup("com.github.nguyenq")
                includeGroup("club.xiaojiawei")
            }
        }
        mavenCentral()
        google()
        maven("https://jitpack.io") {
            content {
                includeGroup("com.github.xjw580")
                includeGroup("com.github.nguyenq")
            }
        }
    }
}

rootProject.name = "Hearthstone-Script"

include(
    ":hs-card-extractor",
    ":hs-card-rule-generator",
    ":hs-plugin-compatibility",
    ":hs-plugin-template",
    ":hs-sdk-testkit",
    ":shared:hs-auth-core",
    ":shared:hs-builtin-strategy-core",
    ":shared:hs-card-rule-core",
    ":shared:hs-common",
    ":shared:hs-game-automation",
    ":shared:hs-game-api",
    ":shared:hs-game-core",
    ":shared:hs-game-log",
    ":shared:hs-game-replay",
    ":shared:hs-host-core",
    ":shared:hs-plugin-runtime",
    ":shared:hs-plugin-sdk",
    ":shared:hs-simulation",
    ":shared:hs-vision",
    ":windows:app",
    ":windows:hs-builtin-strategy",
    ":windows:hs-plugin-config-javafx",
    ":android:hs-plugin-config-compose",
)
