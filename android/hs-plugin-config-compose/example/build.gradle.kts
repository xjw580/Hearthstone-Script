import com.android.build.api.artifact.SingleArtifact
import com.android.tools.r8.D8
import java.io.File

plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "club.xiaojiawei.hs.example.compose"
    compileSdk = 36
    defaultConfig {
        minSdk = 24
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation("club.xiaojiawei.hs:hs-plugin-config-compose:v5.0.0-GA")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.compose.foundation:foundation:1.9.0")
    implementation("androidx.compose.material3:material3:1.4.0")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
}

val bytecode = layout.buildDirectory.dir("intermediates/samplePlugin/bytecode")
val dexOutput = layout.buildDirectory.dir("intermediates/samplePlugin/dex")
val sdk = androidComponents.sdkComponents.sdkDirectory

androidComponents.onVariants(androidComponents.selector().withBuildType("release")) { variant ->
    val aar = variant.artifacts.get(SingleArtifact.AAR)
    val extractPluginClasses = tasks.register<Sync>("extractPluginClasses") {
        group = "preparation"
        description = "从示例插件 AAR 提取 classes.jar"
        dependsOn(aar)
        from(aar.map { zipTree(it.asFile) }) {
            include("classes.jar")
        }
        into(bytecode)
    }
    val compilePluginDex = tasks.register<JavaExec>("compilePluginDex") {
        group = "preparation"
        description = "将示例插件的 Java 字节码转换为 DEX"
        dependsOn(extractPluginClasses)
        inputs.file(bytecode.map { it.file("classes.jar") })
        outputs.dir(dexOutput)
        classpath(File(D8::class.java.protectionDomain.codeSource.location.toURI()))
        mainClass.set(D8::class.java.name)
        doFirst {
            val androidSdk = sdk.get().asFile
            val output = dexOutput.get().asFile
            check(output.isDirectory || output.mkdirs()) { "无法创建示例插件的 DEX 输出目录" }
            args("--release", "--min-api", android.defaultConfig.minSdk.toString(),
                "--lib", androidSdk.resolve("platforms/android-${android.compileSdk}/android.jar").absolutePath,
                "--output", output.absolutePath, bytecode.get().file("classes.jar").asFile.absolutePath)
        }
    }
    tasks.register<Zip>("assembleDexPluginSample") {
        group = "distribution"
        description = "生成可导入的 Android Compose 示例插件包"
        dependsOn(compilePluginDex)
        archiveFileName.set("compose-sample-plugin.jar")
        destinationDirectory.set(layout.buildDirectory.dir("outputs/plugin"))
        from(dexOutput) {
            include("classes*.dex")
        }
        from("src/main/plugin")
    }
}
