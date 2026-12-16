package club.xiaojiawei.hs.api

/**
 * 单个精确协议标签的类型化读取器。缺失的布尔值和整数分别为 false 和 0，其他类型为 null。
 * 自定义读取器可支持新标签，无须等待 SDK 发布。
 * @author 肖嘉威
 * @date 2026/10/24
 */
class TagKey<T : Any> private constructor(
    val name: String, val valueType: Class<T>, private val decoder: (String) -> T?,
) {
    init { require(!ApiChecks.isBlank(this.name)) { "tag name must not be blank" } }

    internal fun read(raw: String?): T? = if (raw != null) decoder(raw) else when (valueType) {
        Boolean::class.javaObjectType -> valueType.cast(false)
        Int::class.javaObjectType -> valueType.cast(0)
        else -> null
    }
    override fun toString(): String = name
    companion object {
        internal fun readInteger(raw: String?): Int = raw?.toInt() ?: 0

        internal fun readFlag(name: String, raw: String?): Boolean {
            val value = readInteger(raw)
            require(value == 0 || value == 1) { "布尔标签 $name 的值必须为 0 或 1，实际为 $value" }
            return value == 1
        }

        /**
         * 创建读取整数标签的键。
         */
        fun integer(name: String): TagKey<Int> = TagKey(name, Int::class.javaObjectType, ::readInteger)
        /**
         * 创建读取非负整数标签的键；负值会抛出异常。
         */
        fun nonNegativeInteger(name: String): TagKey<Int> = atLeast(name, 0)
        /**
         * 创建读取正整数标签的键；非正值会抛出异常。
         */
        fun positiveInteger(name: String): TagKey<Int> = atLeast(name, 1)
        private fun atLeast(name: String, minimum: Int): TagKey<Int> {
            return TagKey(name, Int::class.javaObjectType) { raw ->
                val value = readInteger(raw)
                require(value >= minimum) { "标签 $name 的值 $value 小于 $minimum" }
                value
            }
        }
        /**
         * 创建只接受 0 或 1 的布尔标签键。
         */
        fun flag(name: String): TagKey<Boolean> {
            return TagKey(name, Boolean::class.javaObjectType) { raw -> readFlag(name, raw) }
        }
        /**
         * 创建读取非负整数标签的布尔键；大于零表示 true。
         */
        fun positiveFlag(name: String): TagKey<Boolean> {
            val integer = nonNegativeInteger(name)
            return TagKey(name, Boolean::class.javaObjectType) { raw -> integer.read(raw)?.let { it > 0 } }
        }
        /**
         * 创建文本标签键；空白文本读取为 null。
         */
        fun text(name: String): TagKey<String> = TagKey(name, String::class.java) { raw ->
            raw.takeUnless(ApiChecks::isBlank)
        }
        internal fun <E : Enum<E>> enumeration(name: String, type: Class<E>, parser: (String) -> E): TagKey<E> =
            TagKey(name, type) { parser(it) }
    }
}
