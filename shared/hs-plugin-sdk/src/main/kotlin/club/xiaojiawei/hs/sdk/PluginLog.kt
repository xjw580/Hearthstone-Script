package club.xiaojiawei.hs.sdk


/**
 * 以宿主为作用域、线程安全且不依赖日志框架的插件日志接口。
 * @author 肖嘉威
 * @date 2026/10/24
 */
fun interface PluginLog {
    /**
     * 插件日志级别。
     */
    enum class LevelEnum { DEBUG, INFO, WARN, ERROR }

    /**
     * 向宿主写入指定级别的日志。
     * @param message 日志正文。
     * @param error 需要附带的异常；没有异常时传 null。
     */
    fun log(level: LevelEnum, message: String, error: Throwable?)

    /**
     * 记录用于排查决策过程的调试信息。
     */
    fun debug(message: String) = log(LevelEnum.DEBUG, message, null)

    /**
     * 记录正常运行信息。
     */
    fun info(message: String) = log(LevelEnum.INFO, message, null)

    /**
     * 记录需要关注但未作为异常抛出的情况。
     */
    fun warn(message: String) = log(LevelEnum.WARN, message, null)

    /**
     * 记录错误信息及可选异常；写日志本身不会抛出传入的异常。
     */
    fun error(message: String, error: Throwable?) = log(LevelEnum.ERROR, message, error)

    companion object {
        private val NOOP = PluginLog { level, message, _ ->
            java.util.Objects.requireNonNull(level, "level")
            java.util.Objects.requireNonNull(message, "message")
            Unit
        }

        /**
         * 返回丢弃日志内容的实现，适用于不需要日志输出的测试或独立调用。
         */
        fun noop(): PluginLog = NOOP
    }
}
