import org.gradle.api.attributes.java.TargetJvmVersion

plugins {
    `java-library`
    id("org.jetbrains.kotlin.jvm")
}

dependencies {
    api(project(":shared:hs-plugin-sdk"))
    api(project(":shared:hs-simulation"))
    implementation(project(":shared:hs-common"))
    testImplementation(project(":hs-card-rule-generator"))
    testImplementation(project(":shared:hs-game-core"))
}

listOf("testCompileClasspath", "testRuntimeClasspath").forEach { name ->
    configurations.named(name) {
        attributes.attribute(TargetJvmVersion.TARGET_JVM_VERSION_ATTRIBUTE, 25)
    }
}
