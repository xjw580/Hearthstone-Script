/**
 * 生成视觉配置的 Kotlin 引用
 * @author 肖嘉威
 * @date 2026/11/26 17:24
 */
val visualTool = configurations.create("visualTool") {
    isCanBeConsumed = false
}
dependencies.add(visualTool.name, "com.fasterxml.jackson.core:jackson-databind:2.18.0")

val publicRoot = layout.projectDirectory.dir("../..")
val windowsConfirmation = publicRoot.dir("data/visual-templates/large-screen")
val controlIds = publicRoot.file("data/visual-templates/page-control-ids.json")
val visualSource = publicRoot.file("gradle/GenerateVisualReferences.java")
val visualOutput = layout.buildDirectory.dir("generated/sources/visual")

tasks.register<JavaExec>("generateVisualReferences") {
    group = "visual"
    description = "根据视觉配置生成 Kotlin 引用代码"
    classpath = visualTool
    mainClass.set(visualSource.asFile.absolutePath)
    inputs.file(visualSource)
    outputs.dir(visualOutput)
    val output = visualOutput.get().asFile.absolutePath
    when (project.path) {
        ":shared:hs-plugin-runtime" -> {
            args("controls", output, controlIds.asFile.absolutePath)
            inputs.file(controlIds)
        }
        ":windows:app" -> {
            dependsOn(":shared:hs-plugin-runtime:generateVisualReferences")
            args("windows", output, windowsConfirmation.asFile.absolutePath)
            inputs.files(fileTree(windowsConfirmation) { include("result-templates/json/**/*.json", "object-frames/json/*.json") })
        }
        else -> error("未配置项目 ${project.path} 的视觉引用生成")
    }
}
