package club.xiaojiawei.hs.app

import club.xiaojiawei.hs.app.component.ConfigCheckBox
import club.xiaojiawei.hs.app.component.ConfigNumberField
import club.xiaojiawei.hs.app.component.PluginItem
import club.xiaojiawei.hs.app.component.SettingHBox
import club.xiaojiawei.hs.app.controller.javafx.StatisticsController
import club.xiaojiawei.hs.app.controller.javafx.settings.PluginSettingsController
import club.xiaojiawei.hs.app.controller.javafx.settings.SettingsController
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.enums.WindowEnum
import club.xiaojiawei.hs.app.plugin.PluginManagementSession
import club.xiaojiawei.hs.app.utils.*
import javafx.animation.AnimationTimer
import javafx.application.Platform
import javafx.embed.swing.SwingFXUtils
import javafx.scene.Parent
import javafx.scene.Scene
import javafx.scene.control.*
import javafx.scene.layout.StackPane
import javafx.scene.text.Text
import javafx.stage.Stage
import javafx.stage.Window
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.File
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.imageio.ImageIO
import kotlin.test.*

/**
 * JavaFX 窗口、设置、插件生命周期及统计刷新测试
 * @author 肖嘉威
 * @date 2026/12/16 00:16
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DesktopUiTest {
    private val uncaught = AtomicReference<Throwable>()

    @BeforeAll
    fun start() {
        val ready = CompletableFuture<Unit>()
        Platform.startup {
            Platform.setImplicitExit(false)
            Thread.currentThread().uncaughtExceptionHandler =
                Thread.UncaughtExceptionHandler { _, ex -> uncaught.compareAndSet(null, ex) }
            ready.complete(Unit)
        }
        ready.get(15, TimeUnit.SECONDS)
    }

    @AfterAll
    fun stop() = Platform.exit()

    private fun <T> fx(block: () -> T): T {
        val result = CompletableFuture<T>()
        runUI { runCatching(block).fold(result::complete, result::completeExceptionally) }
        return result.get(15, TimeUnit.SECONDS)
    }

    private fun awaitState(condition: () -> Boolean) {
        val done = CompletableFuture<Unit>()
        val timer = fx {
            object : AnimationTimer() {
                override fun handle(now: Long) {
                    runCatching(condition).fold({ if (it) done.complete(Unit) }, done::completeExceptionally)
                }
            }.apply { start() }
        }
        try {
            done.get(12, TimeUnit.SECONDS)
        } finally {
            fx { timer.stop() }
        }
    }

    private fun scenario(name: String, block: () -> Unit) {
        try {
            block()
            fx { uncaught.getAndSet(null)?.let { throw it } }
        } catch (failure: Throwable) {
            runCatching {
                fx {
                    val dir = File(System.getProperty("ui.reports")).apply { mkdirs() }
                    Window.getWindows().forEachIndexed { i, window ->
                        val snapshot = window.scene.snapshot(null)
                        ImageIO.write(SwingFXUtils.fromFXImage(snapshot, null), "png", dir.resolve("$name-$i.png"))
                    }
                }
            }.onFailure(failure::addSuppressed)
            throw failure
        } finally {
            fx { Window.getWindows().toList().forEach { it.hide() } }
        }
    }

    @TestFactory
    fun managedResources() = fx {
        WindowEnum.entries.map { window ->
            DynamicTest.dynamicTest("UI-01 ${window.name}") {
                fx { assertNotNull(WindowUtil.getLoader(window).location) }
            }
        }
    }

    @Test
    fun settingsRoundTrip() = scenario("UI-02") {
        fx {
            val flag = ConfigEnum.CONFIRM_PLAY_MINION_LOG
            val number = ConfigEnum.ACTION_CONFIRMATION_TIMEOUT
            val checkbox = ConfigCheckBox().apply { config = flag }
            val expected = !checkbox.isSelected
            checkbox.fire()
            assertEquals(expected, ConfigCheckBox().apply { config = flag }.isSelected)
            val field = ConfigNumberField().apply { config = number }
            field.text = "21"
            field.clear()
            assertEquals(21, number.getInt())
            assertEquals("21", ConfigNumberField().apply { config = number }.text)
        }
    }

    @Test
    fun lazySettingsTabs() = scenario("UI-04") {
        fx {
            ConfigEnum.ENABLE_SETTINGS_SEARCH_SERVICE.putBoolean(false)
            val loader = WindowUtil.getLoader(WindowEnum.SETTINGS)
            val root = loader.load<Parent>()
            Stage().apply { scene = Scene(root); show() }
            val tabs = loader.namespace["tabPane"] as TabPane
            val first = tabs.selectionModel.selectedItem
            val confirmation = loader.namespace["confirmationTab"] as Tab
            val controller = loader.getController<SettingsController>()
            controller.onShown()
            val initial = assertNotNull(first.content)
            assertNull(confirmation.content)
            tabs.selectionModel.select(confirmation)
            val page = assertNotNull(confirmation.content)
            repeat(3) {
                tabs.selectionModel.select(first)
                assertSame(initial, first.content)
                tabs.selectionModel.select(confirmation)
                assertSame(page, confirmation.content)
            }
            controller.onHidden()
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["success", "failure", "cancel"])
    fun pluginLoading(mode: String) = scenario("UI-03-$mode") {
        val opened = CompletableFuture<PluginManagementSession>()
        val requested = CompletableFuture<Unit>()
        val loader = fx {
            val loader = WindowUtil.getLoader(WindowEnum.PLUGIN_SETTINGS)
            val root = loader.load<Parent>()
            Stage().apply { scene = Scene(root); show() }
            val controller = loader.getController<PluginSettingsController>()
            controller.openSession = { requested.complete(Unit); opened }
            controller.onShown()
            loader
        }
        val controller = loader.getController<PluginSettingsController>()
        val plugins = loader.namespace["pluginListView"] as ListView<*>
        val strategies = loader.namespace["strategyListView"] as ListView<*>
        val content = loader.namespace["settingsContent"] as StackPane
        try {
            requested.get(10, TimeUnit.SECONDS)
            fx { assertTrue(plugins.isDisable) }
            when (mode) {
                "success" -> opened.complete(
                    PluginManagementSession.openAsync(Path.of("packages"), Path.of("configs")).toCompletableFuture()
                        .get(10, TimeUnit.SECONDS)
                )

                "failure" -> opened.completeExceptionally(IllegalStateException("UI-05"))
                else -> opened.cancel(false)
            }
            awaitState { !plugins.isDisable }
            if (mode == "success") {
                fx {
                    val example = plugins.items.indexOfFirst { (it as PluginItem).id == "example.strategy" }
                    assertTrue(example >= 0)
                    plugins.selectionModel.select(example)
                    assertNotNull(strategies.selectionModel.selectedItem)
                    val tabs = loader.namespace["pluginTabs"] as TabPane
                    tabs.selectionModel.select(loader.namespace["settingsTab"] as Tab)
                }
                awaitState { !plugins.isDisable && content.children.size == 1 }
                fx {
                    val builtin = plugins.items.indexOfFirst { (it as PluginItem).id == "builtin" }
                    assertTrue(builtin >= 0)
                    plugins.selectionModel.select(builtin)
                    assertTrue(content.children.isEmpty())
                    assertNotNull(strategies.selectionModel.selectedItem)
                }
            } else fx { assertTrue(plugins.items.isEmpty()) }
        } finally {
            opened.cancel(false)
            fx { controller.onHidden(); controller.closeAsync() }.toCompletableFuture().get(10, TimeUnit.SECONDS)
        }
        fx { assertTrue(plugins.items.isEmpty()) }
    }

    @Test
    fun progressOverlay() = scenario("UI-05") {
        val row = fx {
            SettingHBox().apply {
                Stage().also { it.scene = Scene(this); it.show() }
                showLoading("加载", 1.5)
                assertEquals("100%", (lookup("#loadingPercentage") as Label).text)
                updateLoadingProgress(null)
                assertFalse(lookup("#loadingPercentage").isVisible)
                hideLoading()
                showLoading("继续")
                assertTrue(lookup("#loadingOverlay").isVisible)
                hideLoading()
            }
        }
        awaitState { !row.lookup("#loadingOverlay").isVisible }
    }

    @Test
    fun managedMainWindow() = scenario("UI-06-main") {
        val main = fx {
            WindowUtil.showStage(WindowEnum.MAIN)
            assertNotNull(WindowUtil.getStage(WindowEnum.MAIN))
        }
        awaitState { main.isShowing && main.scene.width > 0 && main.scene.height > 0 }
        fx {
            assertEquals(WindowEnum.MAIN.title, main.title)
            assertNotNull(WindowUtil.getController(WindowEnum.MAIN))
            main.close()
            assertFalse(main.isShowing)
        }
    }

    @Test
    fun emptyStatistics() = scenario("UI-06") {
        val loader = fx {
            val loader = WindowUtil.getLoader(WindowEnum.STATISTICS)
            Stage().apply { scene = Scene(loader.load<Parent>()); show() }
            loader
        }
        repeat(2) {
            fx {
                (loader.namespace["totalCount"] as Text).text = ""
                loader.getController<StatisticsController>().onShowing()
            }
            awaitState { (loader.namespace["totalCount"] as Text).text.startsWith("0（") }
            fx { assertEquals(1, (loader.namespace["strategyComboBox"] as ComboBox<*>).items.size) }
        }
    }
}
