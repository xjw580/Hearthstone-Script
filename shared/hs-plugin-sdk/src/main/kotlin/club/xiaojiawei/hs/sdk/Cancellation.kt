package club.xiaojiawei.hs.sdk


/**
 * 宿主持有的只读取消信号，实现须保证线程安全。
 * @author 肖嘉威
 * @date 2026/10/24
 */
fun interface Cancellation {
    /**
     * 是否已请求停止当前工作；耗时计算可定期查询此信号。
     */
    fun isCancelled(): Boolean

    /**
     * 已取消时抛出 CancellationException，以终止当前计算；否则正常返回。
     */
    fun throwIfCancelled() {
        if (isCancelled()) throw java.util.concurrent.CancellationException("Decision was cancelled")
    }

    companion object {
        /**
         * 始终保持未取消状态的信号。
         */
        val NONE = Cancellation { false }
    }
}
