package club.xiaojiawei.hs.generator

import club.xiaojiawei.hs.api.CardRaceEnum
import club.xiaojiawei.hs.sdk.cards.RuleSet
import org.jetbrains.kotlin.KtInMemoryTextSourceFile
import org.jetbrains.kotlin.cli.common.diagnosticsCollector
import org.jetbrains.kotlin.cli.common.fir.FirDiagnosticsCompilerResultsReporter
import org.jetbrains.kotlin.cli.common.moduleChunk
import org.jetbrains.kotlin.cli.common.modules.ModuleBuilder
import org.jetbrains.kotlin.cli.common.modules.ModuleChunk
import org.jetbrains.kotlin.cli.common.messages.MessageRenderer
import org.jetbrains.kotlin.cli.common.messages.PrintingMessageCollector
import org.jetbrains.kotlin.cli.jvm.compiler.EnvironmentConfigFiles
import org.jetbrains.kotlin.cli.jvm.compiler.prepareIncrementalCompilationContextAndLibrariesScope
import org.jetbrains.kotlin.cli.jvm.config.addJvmClasspathRoots
import org.jetbrains.kotlin.cli.jvm.config.configureJdkClasspathRoots
import org.jetbrains.kotlin.cli.create
import org.jetbrains.kotlin.cli.pipeline.jvm.JvmBackendPipelinePhase
import org.jetbrains.kotlin.cli.pipeline.jvm.JvmFir2IrPipelinePhase
import org.jetbrains.kotlin.cli.pipeline.jvm.JvmFrontendPipelineArtifact
import org.jetbrains.kotlin.cli.pipeline.jvm.JvmFrontendPipelinePhase
import org.jetbrains.kotlin.com.intellij.openapi.util.Disposer
import org.jetbrains.kotlin.config.*
import org.jetbrains.kotlin.fir.pipeline.AllModulesFrontendOutput
import org.jetbrains.kotlin.fir.pipeline.buildResolveAndCheckFirViaLightTree
import org.jetbrains.kotlin.fir.pipeline.runPlatformCheckers
import org.jetbrains.kotlin.fir.session.environment.AbstractProjectFileSearchScope
import org.jetbrains.kotlin.name.Name
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.PrintStream
import java.nio.charset.StandardCharsets.UTF_8

/**
 * 在内存中编译并加载卡牌规则类
 * @author 肖嘉威
 * @date 2026/11/6 21:16
 */
internal object InMemoryRuleCompiler {
    fun compile(sources: Map<String, String>, packageName: String): Class<*> {
        val messages = ByteArrayOutputStream()
        val disposable = Disposer.newDisposable("card-rule-compiler")
        val bytecode = try {
            PrintStream(messages, true, UTF_8).use { log ->
                val collector = PrintingMessageCollector(log, MessageRenderer.PLAIN_FULL_PATHS, false)
                val configuration = CompilerConfiguration.create(messageCollector = collector).apply {
                    put(CommonConfigurationKeys.MODULE_NAME, "card_rules")
                    put(
                        CommonConfigurationKeys.LANGUAGE_VERSION_SETTINGS,
                        LanguageVersionSettingsImpl.DEFAULT
                    )
                    moduleChunk = ModuleChunk(listOf(ModuleBuilder("card_rules", ".", "java-production")))
                    put(CommonConfigurationKeys.USE_FIR, true)
                    put(CommonConfigurationKeys.USE_LIGHT_TREE, true)
                    put(JVMConfigurationKeys.JVM_TARGET, JvmTarget.JVM_21)
                    put(JVMConfigurationKeys.JDK_HOME, File(System.getProperty("java.home")))
                    addJvmClasspathRoots(listOf(RuleSet::class.java, CardRaceEnum::class.java, Unit::class.java).map {
                        File(it.protectionDomain.codeSource.location.toURI())
                    }.distinct())
                    configureJdkClasspathRoots()
                }
                val environment = JvmFrontendPipelinePhase.createProjectEnvironment(
                    configuration, disposable, EnvironmentConfigFiles.JVM_CONFIG_FILES
                )
                val diagnostics = configuration.diagnosticsCollector
                fun checkErrors() {
                    if (collector.hasErrors() || diagnostics.hasErrors) {
                        FirDiagnosticsCompilerResultsReporter.reportToMessageCollector(diagnostics, configuration)
                        throw IOException("规则内存编译失败：\n" + messages.toString(UTF_8))
                    }
                }
                checkErrors()
                val files = sources.map { (name, source) ->
                    KtInMemoryTextSourceFile(name, name, source)
                }
                val (librariesScope, incrementalContext) = prepareIncrementalCompilationContextAndLibrariesScope(
                    configuration, environment, AbstractProjectFileSearchScope.EMPTY
                )
                val sessions = JvmFrontendPipelinePhase.prepareJvmSessions(
                    files, Name.special("<card_rules>"), configuration, environment, librariesScope,
                    JvmFrontendPipelinePhase.createLibraryListForJvm("card_rules", configuration, emptyList()),
                    isCommonSource = { false }, isScript = { false }, fileBelongsToModule = { _, _ -> false },
                    incrementalCompilationContext = incrementalContext
                )
                val outputs = sessions.map { (session, sessionFiles) ->
                    buildResolveAndCheckFirViaLightTree(session, sessionFiles, diagnostics, null)
                }
                outputs.runPlatformCheckers(diagnostics)
                checkErrors()
                val frontend =
                    JvmFrontendPipelineArtifact(AllModulesFrontendOutput(outputs), configuration, environment, files)
                val ir = JvmFir2IrPipelinePhase.executePhase(frontend)
                checkErrors()
                val compiled = JvmBackendPipelinePhase.executePhase(
                    ir ?: throw IOException("规则内存编译未生成中间表示")
                )
                checkErrors()
                compiled.outputs.flatMap { it.factory.asList() }.filter { it.relativePath.endsWith(".class") }
                    .associate {
                        it.relativePath.removeSuffix(".class").replace('/', '.') to it.asByteArray()
                    }.toMutableMap()
            }
        } finally {
            Disposer.dispose(disposable)
        }
        val loader = object : ClassLoader(RuleSet::class.java.classLoader) {
            override fun loadClass(name: String, resolve: Boolean): Class<*> = synchronized(getClassLoadingLock(name)) {
                val loaded = findLoadedClass(name) ?: bytecode.remove(name)?.let { defineClass(name, it, 0, it.size) }
                ?: super.loadClass(name, false)
                if (resolve) resolveClass(loaded)
                loaded
            }
        }
        return loader.loadClass("$packageName.GeneratedCardRules")
    }
}
