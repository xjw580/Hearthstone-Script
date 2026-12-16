package club.xiaojiawei.hs.core

import java.io.IOException

/**
 * 有界字节流的只读入口。每次读取返回原子视图，游标由各读取器独立持有。
 * 此契约不依赖 JNI，关闭时只释放当前读取器拥有的资源。
 * @author 肖嘉威
 * @date 2026/10/24
 */
interface ChannelSource : AutoCloseable {
    data class Identity(val session: String, val generation: Long) {
        init {
            require(session.isNotBlank() && generation >= 0) { "invalid source identity" }
        }
        fun session() = session
        fun generation() = generation
    }

    data class Cursor(val identity: Identity, val nextByteSequence: Long) {
        init {
            require(nextByteSequence >= 0) { "negative byte sequence" }
        }
        fun identity() = identity
        fun nextByteSequence() = nextByteSequence
    }

    enum class StatusEnum { DATA, EMPTY, OVERRUN, REPLACED, UNAVAILABLE }

    /** 序列号表示绝对字节位置，不是环形槽位或字符下标。 */
    class Chunk(
        val status: StatusEnum,
        val identity: Identity?,
        val oldestByteSequence: Long,
        val writeByteSequence: Long,
        val startByteSequence: Long,
        data: ByteArray,
    ) {
        private val payload = data.clone()
        val data: ByteArray get() = payload.clone()

        init {
            require(oldestByteSequence >= 0 && writeByteSequence >= oldestByteSequence &&
                startByteSequence >= oldestByteSequence && startByteSequence <= writeByteSequence &&
                payload.size <= writeByteSequence - startByteSequence) { "invalid channel range" }
            if (status != StatusEnum.UNAVAILABLE) java.util.Objects.requireNonNull(identity, "identity")
            require((status == StatusEnum.DATA) == payload.isNotEmpty()) { "only DATA carries bytes" }
        }

        fun status() = status
        fun identity() = identity
        fun oldestByteSequence() = oldestByteSequence
        fun writeByteSequence() = writeByteSequence
        fun startByteSequence() = startByteSequence
        fun data() = data

        override fun equals(other: Any?): Boolean = other is Chunk && status == other.status &&
            identity == other.identity && oldestByteSequence == other.oldestByteSequence &&
            writeByteSequence == other.writeByteSequence && startByteSequence == other.startByteSequence &&
            payload.contentEquals(other.payload)

        override fun hashCode(): Int = java.util.Objects.hash(status, identity, oldestByteSequence,
            writeByteSequence, startByteSequence, payload.contentHashCode())

        override fun toString() = "Chunk(status=$status, identity=$identity, oldestByteSequence=$oldestByteSequence, " +
            "writeByteSequence=$writeByteSequence, startByteSequence=$startByteSequence, bytes=${payload.size})"
    }

    /**
     * expected 为 null 时从最早保留字节开始；maxBytes 为零只探测身份和区间。
     * 身份替换或游标落后分别返回 REPLACED/OVERRUN，不携带数据。
     * 实现必须限制复制大小，不能无限等待。
     */
    @Throws(IOException::class)
    fun read(expected: Cursor?, maxBytes: Int): Chunk

    @Throws(IOException::class)
    override fun close()
}
