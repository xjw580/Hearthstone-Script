/**
 * 读取 UnityFS 资源包并解压包内数据。
 *
 * @author 肖嘉威
 * @date 2026/10/26
 */
package club.xiaojiawei.hs.extractor.unity

import net.jpountz.lz4.LZ4Factory
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path

internal class UnityBundle private constructor(val entries: Map<String, ByteArray>) {
    val assets: List<SerializedAsset> by lazy {
        entries.filterKeys { !it.endsWith(".resS", true) && !it.endsWith(".resource", true) }
            .map { (name, bytes) -> SerializedAsset(name, bytes) }
    }

    fun stream(path: String, offset: Long, size: Int): ByteArray {
        val name = path.replace('\\', '/').substringAfterLast('/')
        val data = entries.entries.firstOrNull { it.key.substringAfterLast('/').equals(name, true) }?.value
            ?: error("Missing stream $path in bundle")
        val start = offset.checkedInt()
        require(size >= 0 && start.toLong() + size <= data.size) { "Stream range outside $path" }
        return data.copyOfRange(start, start + size)
    }

    companion object {
        fun load(path: Path): UnityBundle = parse(Files.readAllBytes(path))

        internal fun parse(bytes: ByteArray): UnityBundle {
            val reader = BinaryReader(bytes)
            require(reader.cString() == "UnityFS") { "Only UnityFS bundles are supported" }
            val version = reader.i32()
            require(version in 7..8) { "Unsupported UnityFS format $version (expected 7 or 8)" }
            reader.cString() // 播放器版本，炉石客户端通常不提供。
            reader.cString() // 资源包内嵌 TypeTree 时无需读取引擎版本。
            require(reader.i64() == bytes.size.toLong()) { "Truncated UnityFS bundle" }
            val compressedSize = reader.u32().checkedInt()
            val uncompressedSize = reader.u32().checkedInt()
            val flags = reader.i32()
            require(flags and 0x1400 == 0) { "Encrypted UnityFS bundles are unsupported" }
            reader.align(16)
            val contentStart = reader.position
            if (flags and 0x80 != 0) reader.position = bytes.size - compressedSize
            val metadata = BinaryReader(decompress(reader.bytes(compressedSize), uncompressedSize, flags))
            if (flags and 0x80 != 0) reader.position = contentStart
            if (flags and 0x200 != 0) reader.align(16)
            metadata.skip(16)
            data class Block(val size: Int, val compressed: Int, val flags: Int)
            val blocks = List(metadata.count()) {
                Block(metadata.u32().checkedInt(), metadata.u32().checkedInt(), metadata.u16())
            }
            data class Entry(val offset: Int, val size: Int, val name: String)
            val entries = List(metadata.count()) {
                val offset = metadata.i64().checkedInt()
                val size = metadata.i64().checkedInt()
                metadata.i32()
                Entry(offset, size, metadata.cString())
            }
            val total = blocks.sumOf { it.size.toLong() }.checkedInt()
            val raw = ByteArrayOutputStream(total)
            for (block in blocks) raw.write(decompress(reader.bytes(block.compressed), block.size, block.flags))
            val data = raw.toByteArray()
            val result = linkedMapOf<String, ByteArray>()
            for (entry in entries) {
                require(entry.offset.toLong() + entry.size <= data.size) { "Bundle entry outside data: ${entry.name}" }
                require(entry.name !in result) { "Duplicate bundle entry ${entry.name}" }
                result[entry.name] = data.copyOfRange(entry.offset, entry.offset + entry.size)
            }
            return UnityBundle(result)
        }

        private fun decompress(bytes: ByteArray, size: Int, flags: Int): ByteArray = when (val compression = flags and 0x3f) {
            0 -> bytes.also { require(it.size == size) { "Uncompressed block length mismatch" } }
            2, 3 -> ByteArray(size).also {
                val written = LZ4Factory.safeInstance().safeDecompressor()
                    .decompress(bytes, 0, bytes.size, it, 0, size)
                require(written == size) { "LZ4 block length mismatch" }
            }
            else -> error("Unsupported UnityFS compression $compression; expected uncompressed or LZ4")
        }
    }
}
