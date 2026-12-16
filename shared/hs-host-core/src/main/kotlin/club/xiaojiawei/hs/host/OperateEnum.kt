package club.xiaojiawei.hs.host

/**
 * 工作时段结束后可执行的操作
 * @author 肖嘉威
 * @date 2025/4/8 15:19
 */
enum class OperateEnum(val value: String, val order: Int) {
    OFF_SCREEN("关闭屏幕", 5),
    SLEEP_SYSTEM("睡眠", 4),
    SHUTDOWN("关机", 3),
    LOCK_SCREEN("锁屏", 2),
    CLOSE_PLATFORM("关闭战网", 1),
    CLOSE_GAME("关闭炉石传说", 0),
}
