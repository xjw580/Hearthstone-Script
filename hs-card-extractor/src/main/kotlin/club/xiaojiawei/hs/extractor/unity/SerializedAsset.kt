/**
 * 按 TypeTree 结构读取 Unity 序列化对象。
 *
 * @author 肖嘉威
 * @date 2026/10/26
 */
package club.xiaojiawei.hs.extractor.unity

import java.nio.ByteOrder
import java.util.Properties

internal data class TreeNode(
    val type: String, val name: String, val size: Int, val flags: Int,
    val children: MutableList<TreeNode> = mutableListOf()
) {
    fun read(reader: BinaryReader): Any? {
        val array = children.firstOrNull()?.takeIf { it.type == "Array" }
        val value: Any? = when (type) {
            "bool" -> reader.u8() != 0
            "UInt8", "char" -> reader.u8()
            "SInt8" -> reader.u8().toByte().toInt()
            "short", "SInt16" -> reader.i16().toInt()
            "UInt16", "unsigned short" -> reader.u16()
            "int", "SInt32" -> reader.i32()
            "UInt32", "unsigned int", "Type*" -> reader.u32()
            "SInt64", "long long", "UInt64", "unsigned long long", "FileSize" -> reader.i64()
            "float" -> reader.f32()
            "double" -> reader.f64()
            "string" -> reader.string()
            "TypelessData" -> reader.bytes(reader.i32())
            else -> when {
                array != null -> {
                    val count = reader.count()
                    require(array.children.size == 2) { "Invalid Array node in $name" }
                    List(count) { array.children[1].read(reader) }
                }
                children.isNotEmpty() -> children.associate { it.name to it.read(reader) }
                size == 0 -> null
                else -> error("Unsupported TypeTree leaf $type $name")
            }
        }
        if (flags and 0x4000 != 0 || (array?.flags ?: 0) and 0x4000 != 0) reader.align()
        return value
    }
}

internal class SerializedAsset(
    val name: String, private val bytes: ByteArray, schemas: Map<Int, TreeNode> = emptyMap(),
) {
    internal data class AssetType(val classId: Int, val tree: TreeNode?)
    inner class AssetObject(val pathId: Long, val classId: Int, private val start: Int,
                            private val size: Int, val typeTree: TreeNode?) {
        /** 逐行读取 DBF 记录数组，每次只保留一行解码结果。 */
        fun records(fieldName: String = "Records", consume: (Map<String, Any?>) -> Unit): Int {
            val node = requireNotNull(typeTree) { "Embedded TypeTree required in $name" }
            val reader = BinaryReader(bytes.copyOfRange(start, start + size), endian)
            for (field in node.children) {
                if (field.name != fieldName) {
                    field.read(reader)
                    continue
                }
                val array = field.children.singleOrNull()?.takeIf { it.type == "Array" }
                    ?: error("DBF $fieldName is not an array in $name")
                require(array.children.size == 2) { "Invalid DBF array schema in $name" }
                val count = reader.count()
                repeat(count) { consume(array.children[1].read(reader).asFields()) }
                if ((field.flags or array.flags) and 0x4000 != 0) reader.align()
                require(field === node.children.last() && reader.remaining == 0) { "Unexpected data after DBF records in $name" }
                return count
            }
            error("Missing DBF array $fieldName in $name")
        }

        /** 仅读取所需的前缀字段；CardDef 中还有大量无关的动画与脚本字段。 */
        fun fields(required: Set<String>? = null): Map<String, Any?> = fields(required, null)

        fun fields(required: Set<String>?, fallbackTree: TreeNode?): Map<String, Any?> {
            val node = requireNotNull(typeTree ?: fallbackTree) { "TypeTree required for class $classId in $name" }
            val reader = BinaryReader(bytes.copyOfRange(start, start + size), endian)
            val result = linkedMapOf<String, Any?>()
            for (child in node.children) {
                result[child.name] = child.read(reader)
                if (required != null && result.keys.containsAll(required)) break
            }
            if (required == null) require(reader.remaining == 0) { "Unread bytes for class $classId in $name" }
            return result
        }
    }

    private val endian: ByteOrder
    private val referencesOffset: Int
    val objects: Map<Long, AssetObject>
    val externalFiles: List<String> by lazy {
        val reader = BinaryReader(bytes, endian)
        reader.position = referencesOffset
        repeat(reader.count()) {
            reader.skip(4)
            reader.align()
            reader.skip(8)
        }
        List(reader.count()) {
            reader.cString()
            reader.skip(20)
            reader.cString().substringAfterLast('/')
        }
    }

    init {
        val reader = BinaryReader(bytes)
        reader.u32()
        reader.u32()
        val version = reader.i32()
        require(version in 17..22) { "Unsupported SerializedFile format $version in $name" }
        var dataOffset = reader.u32()
        endian = if (reader.u8() == 0) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
        reader.skip(3)
        if (version >= 22) {
            reader.u32()
            require(reader.i64() == bytes.size.toLong()) { "Truncated SerializedFile $name" }
            dataOffset = reader.i64()
            reader.i64()
        }
        reader.order = endian
        reader.cString()
        reader.i32()
        val hasTree = reader.u8() != 0
        val types = List(reader.count()) {
            val classId = reader.i32()
            reader.u8()
            reader.i16()
            if (classId == 114) reader.skip(16)
            reader.skip(16)
            val tree = if (hasTree) readTree(reader, version) else schemas[classId]
            if (hasTree && version >= 21) reader.skip(Math.multiplyExact(reader.count(), 4))
            AssetType(classId, tree)
        }
        val count = reader.count()
        objects = buildMap {
            repeat(count) {
                reader.align()
                val pathId = reader.i64()
                val start = ((if (version >= 22) reader.i64() else reader.u32()) + dataOffset).checkedInt()
                val size = reader.u32().checkedInt()
                val typeId = reader.i32()
                require(start.toLong() + size <= bytes.size) { "Object outside $name" }
                val type = types.getOrNull(typeId) ?: error("Invalid type index $typeId")
                require(!containsKey(pathId)) { "Duplicate path ID $pathId" }
                put(pathId, AssetObject(pathId, type.classId, start, size, type.tree))
            }
        }
        referencesOffset = reader.position
    }

    private fun readTree(reader: BinaryReader, version: Int): TreeNode {
        val count = reader.count()
        require(count > 0) { "Empty TypeTree" }
        val stringSize = reader.i32()
        data class Raw(val level: Int, val type: Int, val name: Int, val size: Int, val flags: Int)
        val raw = List(count) {
            reader.u16()
            val level = reader.u8()
            reader.u8()
            val type = reader.i32()
            val name = reader.i32()
            val size = reader.i32()
            reader.i32()
            val flags = reader.i32()
            if (version >= 19) reader.i64()
            Raw(level, type, name, size, flags)
        }
        val strings = BinaryReader(reader.bytes(stringSize))
        fun resolve(offset: Int): String = if (offset < 0) {
            commonStrings[offset and Int.MAX_VALUE] ?: error("Unknown Unity common string ${offset and Int.MAX_VALUE}")
        } else {
            strings.position = offset
            strings.cString()
        }
        val stack = mutableListOf<TreeNode>()
        var root: TreeNode? = null
        for (item in raw) {
            while (stack.size > item.level) stack.removeAt(stack.lastIndex)
            require(stack.size == item.level) { "Invalid TypeTree hierarchy" }
            val node = TreeNode(resolve(item.type), resolve(item.name), item.size, item.flags)
            if (stack.isEmpty()) {
                require(root == null) { "Multiple TypeTree roots" }
                root = node
            } else stack.last().children.add(node)
            stack.add(node)
        }
        return requireNotNull(root)
    }

    companion object {
        private val commonStrings: Map<Int, String> = Properties().apply {
            val stream = requireNotNull(SerializedAsset::class.java.getResourceAsStream("/unity-common-strings.properties"))
            stream.use { load(it) }
        }.entries.associate { it.key.toString().toInt() to it.value.toString() }
    }
}

@Suppress("UNCHECKED_CAST")
internal fun Any?.asFields(): Map<String, Any?> = this as? Map<String, Any?> ?: error("Expected asset field map")
internal fun Map<String, Any?>.number(name: String): Long = (get(name) as? Number)?.toLong() ?: error("Missing number $name")
internal fun Map<String, Any?>.text(name: String): String = get(name) as? String ?: error("Missing string $name")
