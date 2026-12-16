package club.xiaojiawei.hs.app.utils

import club.xiaojiawei.controls.ico.CopyIco
import club.xiaojiawei.controls.ico.OKIco
import club.xiaojiawei.hs.app.config.VIRTUAL_THREAD_POOL
import club.xiaojiawei.hs.common.util.isFalse
import club.xiaojiawei.hs.common.util.isTrue
import club.xiaojiawei.kt.ext.runUILater
import javafx.animation.PauseTransition
import javafx.application.Platform
import javafx.beans.value.WritableValue
import javafx.embed.swing.SwingFXUtils
import javafx.event.ActionEvent
import javafx.event.EventHandler
import javafx.event.EventType
import javafx.scene.Node
import javafx.scene.control.*
import javafx.scene.image.WritableImage
import javafx.scene.input.KeyCode
import javafx.scene.input.KeyEvent
import javafx.scene.input.MouseEvent
import javafx.stage.Window
import javafx.util.Duration
import java.awt.image.BufferedImage
import java.io.FileOutputStream
import java.util.concurrent.Future
import javax.imageio.ImageIO
import kotlin.reflect.KProperty

/**
 * @author 肖嘉威
 * @date 2024/9/28 14:22
 */

/**
 * 虚拟线程中执行
 */
inline fun go(crossinline block: () -> Unit): Future<*> {
    return VIRTUAL_THREAD_POOL.submit(LRunnable {
        block()
    })
}

inline fun goByLock(lock: Any, crossinline block: () -> Unit): Future<*> {
    return VIRTUAL_THREAD_POOL.submit(LRunnable {
        synchronized(lock) {
            block()
        }
    })
}

/**
 * 虚拟线程中执行
 */
fun Runnable.go(): Future<*> {
    return VIRTUAL_THREAD_POOL.submit(LRunnable { this.run() })
}

/**
 * 虚拟线程中执行
 */
fun (() -> Any).goWithResult(): Future<*> {
    return VIRTUAL_THREAD_POOL.submit(LRunnable { this() })
}

/**
 * 确保在ui线程中执行
 */
inline fun runUI(crossinline block: () -> Unit) {
    Platform.isFxApplicationThread().isTrue {
        block()
    }.isFalse {
        runUILater { LRunnable { block() }.run() }
    }
}

fun Node.ownWindow(): Window? = this.scene?.window

/**
 * 更新滚动内容并保持视口的像素偏移，内容缩短时限制在可滚动范围内。
 */
fun ScrollPane.keepScrollPosition(update: () -> Unit) {
    val offset = vvalue * (content.layoutBounds.height - viewportBounds.height).coerceAtLeast(0.0)
    update()
    applyCss()
    layout()
    val range = content.layoutBounds.height - viewportBounds.height
    vvalue = if (range > 0) (offset / range).coerceIn(0.0, 1.0) else 0.0
}

fun TextField.addKeyFilter(
    eventType: EventType<KeyEvent> = KeyEvent.KEY_RELEASED,
    keyCode: KeyCode,
    callback: (event: KeyEvent) -> Unit
) {
    val handler = EventHandler<KeyEvent> {
        if (it.code === keyCode) {
            callback(it)
        }
    }
    this.addEventFilter(eventType, handler)
}

fun TextField.addEnterKeyFilter(
    eventType: EventType<KeyEvent> = KeyEvent.KEY_RELEASED,
    callback: (text: String, event: KeyEvent) -> Unit
) {
    val handler = EventHandler<KeyEvent> {
        if (it.code === KeyCode.ENTER) {
            callback(this.text, it)
        }
    }
    this.addEventFilter(eventType, handler)
}

fun <T> ListView<T>.addDeleteKeyFilter(
    eventType: EventType<KeyEvent> = KeyEvent.KEY_RELEASED,
    callback: (event: KeyEvent) -> Unit
) {
    val handler = EventHandler<KeyEvent> {
        if (it.code === KeyCode.DELETE) {
            callback(it)
        }
    }
    this.addEventFilter(eventType, handler)
}

fun <T> TableView<T>.addDeleteKeyFilter(
    eventType: EventType<KeyEvent> = KeyEvent.KEY_RELEASED,
    callback: (event: KeyEvent) -> Unit
) {
    val handler = EventHandler<KeyEvent> {
        if (it.code === KeyCode.DELETE) {
            callback(it)
        }
    }
    this.addEventFilter(eventType, handler)
}

/**
 * 为 Property<T> 创建委托，直接操作其值
 */
operator fun <T> WritableValue<T>.getValue(thisRef: Any?, property: KProperty<*>): T {
    return this.value
}

operator fun <T> WritableValue<T>.setValue(thisRef: Any?, property: KProperty<*>, value: T) {
    this.value = value
}

fun <T> ListView<T>.scrollToLast() {
    if (this.items.isNotEmpty()) {
        this.scrollTo(this.items.size - 1)
    }
}

fun <T> ListView<T>.scrollToFirst() {
    if (this.items.isNotEmpty()) {
        this.scrollTo(0)
    }
}

fun <T> ListView<T>.addAndScroll(item: T, index: Int = -1) {
    if (index < 0) {
        items.add(item)
        scrollToLast()
    } else {
        items.add(index, item)
        scrollTo(index)
    }
}

fun WritableImage.toBufferedImage(): BufferedImage = SwingFXUtils.fromFXImage(this, null)

fun WritableImage.save(formatName: String, output: FileOutputStream) =
    ImageIO.write(SwingFXUtils.fromFXImage(this, null), formatName, output)
