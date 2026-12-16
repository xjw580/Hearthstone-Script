package club.xiaojiawei.hs.app.config

import java.util.concurrent.locks.ReentrantLock

/**
 * @author 肖嘉威
 * @date 2025/3/24 17:36
 */

val DRIVER_LOCK by lazy { ReentrantLock(true) }