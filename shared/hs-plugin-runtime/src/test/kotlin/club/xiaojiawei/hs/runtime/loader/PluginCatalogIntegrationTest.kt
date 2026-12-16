package club.xiaojiawei.hs.runtime.loader

import club.xiaojiawei.hs.sdk.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import java.util.jar.Manifest

/**
 * 验证策略插件发现、类加载和生命周期隔离
 * @author 肖嘉威
 * @date 2026/12/16 00:09
 */
@Tag("integration")
class PluginCatalogIntegrationTest {
    private val events = mutableListOf<String>()
    private val contexts = PluginContextFactory { _, _ -> PluginContext(emptyMap()) }

    private fun provider(id: String, failAt: String = "") = PluginProvider(id) {
        object : StrategyPlugin {
            override fun definition() = plugin(id, id, "1") {
                check(failAt != "definition")
                strategy("play", "测试") {
                    modes = setOf(RunModeEnum.STANDARD)
                    session {
                        events += "session $id"
                        StrategySession { Decision.Wait("等待") }
                    }
                }
            }

            override fun initialize(config: ConfigView, log: PluginLog) {
                events += "init $id"
                check(failAt != "init") { "init $id" }
            }

            override fun close() {
                events += "close $id"
                check(failAt != "close") { "close $id" }
            }
        }
    }

    private fun load(vararg providers: PluginProvider) =
        PluginCatalog.loadProviders(providers.toList(), emptySet(), contexts)

    private fun LoadedStrategyPlugin.start() = strategies().getValue("play").createSession(context()).close()

    @Test
    fun discoversExternalPackageAndReleasesJar(@TempDir root: Path) {
        val jar = Files.createDirectory(root.resolve("中文 插件")).resolve("plugin.jar")
        val entry = ExternalPlugin::class.java
        val descriptor = ExternalPlugin().definition().descriptor()
        val manifest = Manifest().apply {
            mainAttributes.putValue("Manifest-Version", "1.0")
            mainAttributes.putValue(PluginApiManifest.API_MAJOR, descriptor.apiMajor.toString())
            mainAttributes.putValue(PluginApiManifest.API_MIN_REVISION, descriptor.minimumApiRevision.toString())
        }
        JarOutputStream(Files.newOutputStream(jar), manifest).use { archive ->
            val path = entry.name.replace('.', '/') + ".class"
            archive.putNextEntry(JarEntry(path))
            requireNotNull(entry.getResourceAsStream("/$path")).use { it.copyTo(archive) }
            archive.putNextEntry(JarEntry("META-INF/services/" + StrategyPlugin::class.java.name))
            archive.write(entry.name.toByteArray())
        }
        Files.createDirectory(root.resolve("缺失入口"))
        val parent = object : ClassLoader(javaClass.classLoader) {
            override fun loadClass(name: String, resolve: Boolean): Class<*> {
                if (name == entry.name) throw ClassNotFoundException(name)
                return super.loadClass(name, resolve)
            }
        }
        PluginCatalog.load(root, parent, false, emptySet(), contexts).use { catalog ->
            assertEquals(1, catalog.failedPlugins().size, catalog.failedPlugins().toString())
            assertEquals("缺失入口", catalog.failedPlugins().single().packagePath?.fileName.toString())
            val external = catalog.plugins().getValue("external")
            assertNotSame(entry.classLoader, external.initialize().javaClass.classLoader)
            assertEquals(jar.parent, external.packagePath())
        }
        Files.delete(jar)
    }

    @ParameterizedTest
    @ValueSource(strings = ["Sample", "sample", "SAMPLE"])
    fun duplicateIdsAreAllRejectedAndReleased(duplicate: String) {
        load(provider("Sample"), provider(duplicate), provider("other")).use { catalog ->
            assertEquals(setOf("other"), catalog.plugins().keys)
            assertEquals(2, catalog.failedPlugins().size)
            assertEquals(listOf("close Sample", "close $duplicate"), events)
            catalog.plugins().getValue("other").start()
        }
        assertEquals(listOf("init other", "session other", "close other"), events.takeLast(3))
    }

    @ParameterizedTest
    @ValueSource(strings = ["../path", "a/b", "a b", ".hidden", "中文"])
    fun invalidIdentifiersNeverBecomePackagePaths(id: String, @TempDir root: Path) {
        assertThrows(IllegalArgumentException::class.java) { PluginPackageLayout.installDirectory(root, id) }
        load(provider(id)).use { catalog ->
            assertTrue(catalog.plugins().isEmpty())
            assertInstanceOf(IllegalArgumentException::class.java, catalog.failedPlugins().single().error)
        }
        assertEquals(listOf("close $id"), events)
    }

    @Test
    fun failedDeclarationAndProviderDoNotHideHealthyPlugin() {
        val failing = PluginProvider("broken") { error("create") }
        load(failing, provider("bad", "definition"), provider("ok")).use { catalog ->
            assertEquals(listOf("broken", "bad"), catalog.failedPlugins().map { it.source })
            assertEquals(listOf("close bad"), events)
            catalog.plugins().getValue("ok").start()
        }
        assertEquals(listOf("close bad", "init ok", "session ok", "close ok"), events)
    }

    @Test
    fun initializationIsLazyAndCachesFailuresPerPlugin() {
        val catalog = load(provider("bad", "init"), provider("ok"))
        val invalid = catalog.plugins().getValue("bad")
        val healthy = catalog.plugins().getValue("ok")
        catalog.use {
            assertTrue(events.isEmpty())
            repeat(2) {
                assertEquals("init bad", assertThrows(IllegalStateException::class.java) { invalid.start() }.message)
                healthy.start()
            }
        }
        catalog.close()
        assertEquals(listOf("init bad", "init ok", "session ok", "session ok", "close ok", "close bad"), events)
        assertThrows(IllegalStateException::class.java) { healthy.start() }
        assertTrue(healthy.isClosed() && invalid.isClosed())
    }

    @Test
    fun disabledPluginRetainsMetadataButCannotStart() {
        PluginCatalog.loadProviders(listOf(provider("sample")), setOf("SAMPLE"), contexts).use { catalog ->
            val plugin = catalog.plugins().getValue("sample")
            assertEquals("sample", catalog.disabledPlugins().single().id)
            assertEquals(setOf("play"), plugin.strategyDescriptors().keys)
            assertThrows(IllegalStateException::class.java) { plugin.start() }
            assertTrue(events.isEmpty())
            plugin.setEnabled(true)
            plugin.start()
            assertTrue(catalog.disabledPlugins().isEmpty())
        }
        assertEquals(listOf("init sample", "session sample", "close sample"), events)
    }

    @Test
    fun closeContinuesInReverseOrderAndCollectsErrors() {
        val catalog = load(provider("ok"), provider("b", "close"), provider("c", "close"))
        val error = assertThrows(IllegalStateException::class.java) { catalog.close() }
        assertEquals("close c", error.message)
        assertEquals("close b", error.suppressed.single().message)
        catalog.close()
        assertEquals(listOf("close c", "close b", "close ok"), events)
    }

    class ExternalPlugin : StrategyPlugin {
        override fun definition() = PluginDefinitionBuilder("external", "外部", "1")
    }
}
