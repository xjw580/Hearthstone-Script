package club.xiaojiawei.hs.app.tools

import club.xiaojiawei.hs.app.bean.GameRect
import club.xiaojiawei.hs.app.dll.moveMouseChecked
import club.xiaojiawei.hs.app.dll.CSystemDll
import club.xiaojiawei.hs.app.dll.User32ExDll
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.enums.MouseControlModeEnum
import club.xiaojiawei.hs.app.initializer.GameLogInitializer
import club.xiaojiawei.hs.app.plugin.NativeDesktopInput
import club.xiaojiawei.hs.app.plugin.checkDragResult
import club.xiaojiawei.hs.app.utils.ConfigUtil
import club.xiaojiawei.hs.app.plugin.Pixel
import club.xiaojiawei.hs.app.utils.GameUtil
import club.xiaojiawei.hs.app.utils.SystemUtil
import club.xiaojiawei.hs.app.utils.getString
import club.xiaojiawei.hs.common.geometry.CoordinateTransform
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinDef.RECT
import com.sun.jna.win32.StdCallLibrary
import java.nio.file.Files
import java.awt.event.KeyEvent
import java.nio.file.Path
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.system.exitProcess

/**
 * 游戏鼠标操作、控件测量与 WGC 截图命令入口
 * @author 肖嘉威
 * @date 2026/10/28 20:19
 */
object GameControl {
    private const val USAGE = """
GameControl status
GameControl launch
GameControl init-logs
GameControl esc
GameControl move x y
GameControl click x y
GameControl right-click x y
GameControl drag fromX fromY toX toY
GameControl click-rect left right top bottom
GameControl measure leftPx topPx rightPx bottomPx
GameControl capture wgcExecutable output.png [--hdr-to-sdr]
GameControl batch commands.json
GameControl wait milliseconds
坐标使用游戏客户区物理像素。click-rect 以客户区中心为原点，横纵坐标分别以客户区宽高为单位。
"""

    @JvmStatic
    fun main(args: Array<String>) {
        if (args.isEmpty() || args.contentEquals(arrayOf("--help"))) {
            println(USAGE.trimIndent())
            return
        }
        val code = try {
            val command = parse(args)
            System.setProperty("jna.library.path", "lib")
            val dpi = Native.load("user32", DpiApi::class.java)
            val previous = dpi.SetThreadDpiAwarenessContext(Pointer.createConstant(-4L))
                ?: error("无法设置客户区物理像素坐标模式，Windows 错误码=${Native.getLastError()}")
            try {
                execute(command)
            } finally {
                dpi.SetThreadDpiAwarenessContext(previous)
            }
            0
        } catch (failure: Exception) {
            System.err.println("ERROR: ${failure.message}")
            1
        }
        exitProcess(code)
    }

    private fun execute(command: Command) {
        if (command.name == "init-logs") {
            GameLogInitializer().exec()
            println("LOG_CONFIGURED; 请重启游戏")
            return
        }
        if (command.name == "batch") {
            val document = jacksonObjectMapper().readTree(Files.readAllBytes(Path.of(command.arguments[0])))
            if (!document.isArray || document.isEmpty) error("命令文件必须是非空数组")
            val commands = document.map { row ->
                if (!row.isArray || row.isEmpty || row.any { !it.isTextual }) error("每条命令必须是字符串数组")
                parse(row.map { it.asText() }.toTypedArray()).also {
                    if (it.name == "batch") error("不支持嵌套命令文件")
                }
            }
            commands.forEach(::execute)
            return
        }
        if (command.name == "wait") {
            Thread.sleep(command.numbers.single().toLong())
            return
        }
        if (command.name == "launch") {
            val platform = ConfigEnum.PLATFORM_PATH.getString()
            if (platform.isBlank() || !Files.isRegularFile(Path.of(platform))) {
                error("战网启动路径不存在，请检查项目配置")
            }
            GameUtil.launchPlatformAndGame()
            println("LAUNCH_REQUESTED")
            return
        }
        val hwnd = GameUtil.findGameHWND()
        if (hwnd == null) {
            if (command.name == "status") {
                println("NOT_RUNNING")
                return
            }
            error("未找到炉石传说窗口")
        }
        val bounds = clientBounds(hwnd)
        if (command.name == "esc") {
            CSystemDll.INSTANCE.frontWindow(hwnd)
            Thread.sleep(100)
            if (User32.INSTANCE.GetForegroundWindow() != hwnd) error("无法将炉石传说置于前台")
            SystemUtil.sendKey(KeyEvent.VK_ESCAPE)
            println("INPUT_SENT esc")
            return
        }
        val width = bounds.right
        val height = bounds.bottom
        when (command.name) {
            "status" -> {
                val title = CharArray(512)
                User32.INSTANCE.GetWindowText(hwnd, title, title.size)
                println(
                    "WINDOW title=${Native.toString(title)} width=$width height=$height minimized=${
                        User32ExDll.INSTANCE.IsIconic(
                            hwnd
                        )
                    }"
                )
            }

            "capture" -> {
                val executable = Path.of(command.arguments[0]).toAbsolutePath()
                if (!Files.isRegularFile(executable)) error("WGC 程序不存在：$executable")
                val output = Path.of(command.arguments[1]).toAbsolutePath()
                val title = CharArray(512)
                User32.INSTANCE.GetWindowText(hwnd, title, title.size)
                val arguments =
                    mutableListOf(executable.toString(), Native.toString(title), output.toString(), "--client-only")
                if (command.arguments.size == 3) arguments.add("--hdr-to-sdr")
                val process = ProcessBuilder(arguments).inheritIO().start()
                if (!process.waitFor(15, TimeUnit.SECONDS)) {
                    process.destroyForcibly().waitFor()
                    error("WGC 截图超时")
                }
                if (process.exitValue() != 0) error("WGC 截图失败，退出码 ${process.exitValue()}")
                if (!Files.isRegularFile(output)) error("WGC 未生成截图：$output")
                println("CAPTURED $output")
            }

            "measure" -> {
                val values = command.numbers
                val rect = measure(width, height, values[0], values[1], values[2], values[3])
                println(
                    String.format(
                        Locale.ROOT,
                        "GameRect(%.4f, %.4f, %.4f, %.4f)",
                        rect.left,
                        rect.right,
                        rect.top,
                        rect.bottom
                    )
                )
            }

            else -> {
                if (User32ExDll.INSTANCE.IsIconic(hwnd)) error("游戏窗口已最小化")
                val values = command.numbers
                val from = if (command.name == "click-rect") {
                    rectCenter(width, height, GameRect(values[0], values[1], values[2], values[3]))
                } else Pixel(values[0].roundToInt(), values[1].roundToInt())
                val to = if (command.name == "drag") Pixel(values[2].roundToInt(), values[3].roundToInt()) else from
                validatePoint(width, height, from)
                validatePoint(width, height, to)
                CSystemDll.INSTANCE.frontWindow(hwnd)
                Thread.sleep(100)
                fun checkWindow() {
                    check(User32.INSTANCE.IsWindow(hwnd) && User32.INSTANCE.GetForegroundWindow() == hwnd) {
                        "游戏窗口已失去焦点"
                    }
                    check(clientBounds(hwnd).let { it.right == width && it.bottom == height }) { "游戏窗口尺寸已变化，请重新截图" }
                }
                checkWindow()
                val mode = MouseControlModeEnum.EVENT.code
                val speed = ConfigUtil.getInt(ConfigEnum.PAUSE_STEP)
                pointerCommand(command.name, move = {
                    val start = NativeDesktopInput.clientCursor(hwnd)
                    moveMouseChecked(start.x, start.y, from.x, from.y, hwnd, speed, mode)
                }, click = { right ->
                    checkWindow()
                    if (right) CSystemDll.INSTANCE.rightClick(from.x.toLong(), from.y.toLong(), hwnd, mode)
                    else CSystemDll.INSTANCE.leftClick(from.x.toLong(), from.y.toLong(), hwnd, mode)
                }, drag = {
                    checkDragResult(::checkWindow) { canContinue, releaseError ->
                        CSystemDll.INSTANCE.simulateHumanDragMouse(
                            from.x, from.y, to.x, to.y, hwnd, speed, mode, canContinue, releaseError
                        )
                    }
                })
                println("INPUT_SENT ${command.name} from=${from.x},${from.y} to=${to.x},${to.y}")
            }
        }
    }

    private fun clientBounds(hwnd: HWND): RECT {
        val bounds = RECT()
        if (!User32.INSTANCE.GetClientRect(hwnd, bounds) || bounds.right <= 0 || bounds.bottom <= 0) {
            error("无法读取游戏客户区尺寸")
        }
        return bounds
    }

    internal fun pointerCommand(name: String, move: () -> Unit, click: (Boolean) -> Unit, drag: () -> Unit) {
        when (name) {
            "move" -> move()
            "drag" -> drag()
            "click", "click-rect", "right-click" -> {
                move()
                click(name == "right-click")
            }
            else -> error("未知鼠标命令：$name")
        }
    }

    internal fun parse(args: Array<String>): Command {
        val name = args.firstOrNull() ?: error("缺少命令")
        val arguments = args.drop(1)
        val expected = when (name) {
            "status", "launch", "init-logs", "esc" -> 0
            "wait" -> 1
            "batch" -> {
                if (arguments.size != 1) error("batch 参数：commands.json")
                return Command(name, arguments)
            }

            "move", "click", "right-click" -> 2
            "drag", "measure", "click-rect" -> 4
            "capture" -> {
                if (arguments.size !in 2..3 || arguments.size == 3 && arguments[2] != "--hdr-to-sdr") {
                    error("capture 参数：wgcExecutable output.png [--hdr-to-sdr]")
                }
                return Command(name, arguments)
            }

            else -> error("未知命令：$name")
        }
        if (arguments.size != expected) error("$name 需要 $expected 个参数")
        val numbers = arguments.map { it.toDoubleOrNull()?.takeIf(Double::isFinite) ?: error("坐标必须是有限数字：$it") }
        if (name == "wait" && (numbers.single() !in 0.0..60000.0 || numbers.single() != floor(numbers.single())))
            error("等待时长必须为 0～60000 毫秒的整数")
        if (name == "click-rect") {
            if (numbers.any { it !in -0.5..0.5 } || numbers[0] >= numbers[1] || numbers[2] >= numbers[3]) {
                error("GameRect 范围必须在 [-0.5, 0.5] 内且左右、上下有序")
            }
        } else if (numbers.any { it < 0 || it > Int.MAX_VALUE - 1.0 || it != floor(it) }) {
            error("像素坐标必须是非负整数")
        }
        return Command(name, arguments, numbers)
    }

    internal fun measure(width: Int, height: Int, left: Double, top: Double, right: Double, bottom: Double): GameRect {
        if (width <= 0 || height <= 0 || left < 0 || top < 0 || right > width || bottom > height || left >= right || top >= bottom) {
            error("测量区域必须位于客户区内且具有正宽高")
        }
        val coordinates = CoordinateTransform.viewport(width, height)
        return GameRect(
            coordinates.inverseX(left), coordinates.inverseX(right),
            coordinates.inverseY(top), coordinates.inverseY(bottom),
        )
    }

    internal fun rectCenter(width: Int, height: Int, rect: GameRect): Pixel {
        val coordinates = CoordinateTransform.viewport(width, height)
        val center = coordinates.rotatedRect(rect.relativeRect())
        return Pixel(floor(center.centerX).toInt(), floor(center.centerY).toInt())
    }

    private fun validatePoint(width: Int, height: Int, point: Pixel) {
        if (point.x !in 0 until width || point.y !in 0 until height) error("坐标超出客户区：$point，尺寸 ${width}x$height")
    }

    internal data class Command(val name: String, val arguments: List<String>, val numbers: List<Double> = emptyList())

    private interface DpiApi : StdCallLibrary {
        fun SetThreadDpiAwarenessContext(context: Pointer): Pointer?
    }
}
