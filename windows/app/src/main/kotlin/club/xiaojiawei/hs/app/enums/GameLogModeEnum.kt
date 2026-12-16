package club.xiaojiawei.hs.app.enums

/**
 * 游戏日志存储模式
 * @author 肖嘉威
 * @date 2025/9/11 16:14
 */
enum class GameLogModeEnum {
    DISK, // 磁盘
    MEMORY,// 内存
    ;

    companion object {
        /** 负数配置明确选择内存采集，不受旧日志文件影响。 */
        fun fromLogLimit(limitKB: Int): GameLogModeEnum = if (limitKB < 0) MEMORY else DISK
    }
}
