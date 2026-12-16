package club.xiaojiawei.hs.sdk

/**
 * 插件配置的只读视图。
 * @author 肖嘉威
 * @date 2026/11/5 15:36
 */
fun interface ConfigView {
    /**
     * 获取当前不可变快照，后续保存不会改变该快照。
     */
    fun snapshot(): Map<String, String>

    /**
     * 读取当前值；保存成功后，已有视图可直接读取最新值。
     */
    operator fun get(key: String): String? = snapshot()[key]

    companion object {
        /**
         * 复制给定配置并创建固定视图；调用方之后修改原 Map 不会影响此视图。
         */
        fun fixed(values: Map<String, String>): ConfigView {
            val snapshot = java.util.Map.copyOf(values)
            return ConfigView { snapshot }
        }
    }
}
