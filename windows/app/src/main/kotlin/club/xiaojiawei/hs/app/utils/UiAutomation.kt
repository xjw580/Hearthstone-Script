package club.xiaojiawei.hs.app.utils

import club.xiaojiawei.hs.app.dll.UiAutomationDll
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import java.io.Closeable
import java.time.Duration
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Windows UI Automation 的线程和会话管理
 * @author 肖嘉威
 * @date 2026/11/9 10:38
 */
internal class UiAutomation(library: () -> UiAutomationDll = { UiAutomationDll.instance }) : Closeable {
    private val api by lazy(library)
    private val executor = Executors.newSingleThreadExecutor { action ->
        Thread(action, "UI Automation").apply { isDaemon = true }
    }

    fun <T> call(timeout: Duration? = null, action: Session.() -> T): T {
        val pending = executor.submit<T> {
            val output = PointerByReference()
            check(api.UiaCreateContext(output))
            Session(output.value).use { it.action() }
        }
        try {
            return if (timeout == null) pending.get() else pending.get(timeout.toNanos(), TimeUnit.NANOSECONDS)
        } catch (error: TimeoutException) {
            pending.cancel(true)
            throw error
        } catch (error: InterruptedException) {
            pending.cancel(true)
            throw error
        } catch (error: ExecutionException) {
            throw error.cause ?: error
        }
    }

    inner class Session internal constructor(private val context: Pointer) : Closeable {
        private val elements = mutableSetOf<Element>()

        private fun element(pointer: Pointer?): Element? = pointer?.let { Element(it).also(elements::add) }

        fun root(window: HWND): Element {
            val output = PointerByReference()
            check(api.UiaElementFromHandle(context, window, output))
            return element(output.value) ?: throw UiAutomationException(-2147467259)
        }

        inner class Element internal constructor(private val pointer: Pointer) : Closeable {
            fun find(property: UiStringPropertyEnum, value: String, type: UiControlTypeEnum? = null): Element? {
                val output = PointerByReference()
                check(api.UiaFind(context, pointer, property.id, WString(value), type?.id ?: 0, output))
                return element(output.value)
            }

            fun navigate(direction: UiDirectionEnum): Element? {
                val output = PointerByReference()
                check(api.UiaNavigate(context, pointer, direction.id, output))
                return element(output.value)
            }

            fun text(property: UiStringPropertyEnum): String {
                val required = IntByReference()
                val status = api.UiaGetString(context, pointer, property.id, null, 0, required)
                if (status != -2147024774) check(status)
                val buffer = CharArray(required.value)
                check(api.UiaGetString(context, pointer, property.id, buffer, buffer.size, required))
                return Native.toString(buffer)
            }

            fun number(property: UiIntPropertyEnum): Int {
                val result = IntByReference()
                check(api.UiaGetInt(context, pointer, property.id, result))
                return result.value
            }

            fun invoke() = check(api.UiaInvoke(context, pointer))
            fun toggle() = check(api.UiaToggle(context, pointer))
            fun toggleState(): UiToggleStateEnum {
                val state = IntByReference()
                check(api.UiaGetToggleState(context, pointer, state))
                return UiToggleStateEnum.entries.first { it.id == state.value }
            }

            fun findRaw(property: UiStringPropertyEnum, value: String, limit: Int): Element? =
                findRaw(limit) { text(property) == value }

            fun findRaw(limit: Int, predicate: Element.() -> Boolean): Element? {
                var remaining = limit
                fun visit(node: Element, depth: Int): Element? {
                    if (depth > 20 || remaining-- <= 0) return null
                    if (node.predicate()) {
                        check(api.UiaRetainElement(context, node.pointer))
                        return element(node.pointer)
                    }
                    var child = node.navigate(UiDirectionEnum.FIRST_CHILD)
                    while (child != null) {
                        val current = child
                        current.use {
                            val found = visit(current, depth + 1)
                            if (found != null) return found
                            child = if (remaining > 0) current.navigate(UiDirectionEnum.NEXT_SIBLING) else null
                        }
                    }
                    return null
                }
                return visit(this, 0)
            }

            override fun close() {
                if (elements.remove(this)) check(api.UiaReleaseElement(context, pointer))
            }
        }

        override fun close() {
            try {
                elements.toList().forEach { it.close() }
            } finally {
                check(api.UiaDestroyContext(context))
            }
        }
    }

    override fun close() {
        executor.shutdownNow()
    }

    private fun check(status: Int) {
        if (status < 0) throw UiAutomationException(status)
    }
}

internal class UiAutomationException(val status: Int) :
    Exception("UI Automation HRESULT=0x" + status.toUInt().toString(16))

internal enum class UiStringPropertyEnum(val id: Int) {
    NAME(30005), AUTOMATION_ID(30011), CLASS_NAME(30012)
}

internal enum class UiIntPropertyEnum(val id: Int) {
    CONTROL_TYPE(30003), IS_ENABLED(30010)
}

internal enum class UiControlTypeEnum(val id: Int) {
    BUTTON(50000), CHECK_BOX(50002), HYPERLINK(50005), MENU_ITEM(50011), TEXT(50020)
}

internal enum class UiDirectionEnum(val id: Int) {
    FIRST_CHILD(0), NEXT_SIBLING(1), PARENT(2)
}

internal enum class UiToggleStateEnum(val id: Int) {
    OFF(0), ON(1), INDETERMINATE(2)
}
