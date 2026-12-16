package club.xiaojiawei.hs.app.utils

import club.xiaojiawei.hs.app.injection.InjectionManager
import java.io.Closeable
import java.io.IOException

/**
 * 共享游戏画面采集的使用期限
 * @author 肖嘉威
 * @date 2026/10/28 14:48
 */
object GameCapture {
    private var users = 0

    fun acquire(): Closeable = acquire(
        { InjectionManager.ensureGameConnected() },
        InjectionManager::setGameCapture,
    )

    @Synchronized
    internal fun acquire(ensureConnected: () -> Unit, capture: (Boolean) -> Unit): Closeable {
        if (users == 0) {
            try {
                ensureConnected()
                capture(true)
            } catch (failure: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IOException("初始化游戏画面采集已中断", failure)
            } catch (failure: LinkageError) {
                throw IOException("游戏画面采集组件无法加载：${failure.message}", failure)
            }
        }
        users++
        var released = false
        return Closeable {
            synchronized(this) {
                if (!released) {
                    if (users == 1) capture(false)
                    users--
                    released = true
                }
            }
        }
    }

}
