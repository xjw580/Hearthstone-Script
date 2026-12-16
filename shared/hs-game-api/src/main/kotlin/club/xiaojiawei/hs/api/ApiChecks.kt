package club.xiaojiawei.hs.api


/**
 * 观测契约共用的校验逻辑与防御性不可变快照。
 * @author 肖嘉威
 * @date 2026/10/24
 */
internal object ApiChecks {
    /**
     * 保留 Java String.isBlank 的码点规则；Kotlin 还会把不换行空格视为空白。
     */
    fun isBlank(value: String): Boolean = value.codePoints().allMatch { Character.isWhitespace(it) }
    fun positive(value: Int, name: String) {
        require(value > 0) { "$name must be positive" }
    }

    fun nonNegative(value: Long, name: String) {
        require(value >= 0) { "$name must be non-negative" }
    }

    fun nonNegative(value: Int, name: String) = nonNegative(value.toLong(), name)
    fun optionalEntityId(value: EntityId?, name: String) {
        value?.let { positive(it, name) }
    }

    fun <K : Any, V : Any> immutableMap(source: Map<out K?, V?>?, name: String): Map<K, V> {
        if (source == null) throw NullPointerException(name)
        val result = LinkedHashMap<K, V>(source.size)
        for ((key, value) in source) {
            if (key == null) throw NullPointerException("$name key")
            if (value == null) throw NullPointerException("$name value")
            result[key] = value
        }
        return java.util.Collections.unmodifiableMap(result)
    }

    fun <T : Any> immutableList(source: Collection<T?>?): List<T> =
        java.util.List.copyOf(java.util.Objects.requireNonNull(source)!!.map { java.util.Objects.requireNonNull(it)!! })

    fun entityIds(source: List<EntityId?>?, name: String): List<EntityId> {
        val result = immutableList(java.util.Objects.requireNonNull(source, name))
        val unique = HashSet<EntityId>()
        for (id in result) {
            positive(id, "$name entry")
            require(unique.add(id)) { "$name contains duplicate entity $id" }
        }
        return result
    }
}
