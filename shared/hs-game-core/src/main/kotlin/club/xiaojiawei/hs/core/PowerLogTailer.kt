package club.xiaojiawei.hs.core

import club.xiaojiawei.hs.log.LogRecord
import java.io.EOFException
import java.io.IOException
import java.lang.AutoCloseable
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.channels.SeekableByteChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.*
import kotlin.math.min

/**
 * 由宿主轮询的只读 Power.log 适配器，不启动线程、插件或真实动作。
 * 每次轮询都会关闭文件句柄，允许日志写入方替换路径。
 * 重建时保留同一会话标识，由核心推进纪元。
 *
 *
 * 通过文件身份、长度缩短及有界的文件头和游标锚点检测常见轮换或改写。
 * 这些检查无法证明任意非锚点字节从未改变，
 * 尤其是在缺少文件标识的文件系统上。此适配器读取追加日志，
 * 不提供具有事务一致性的文件系统快照。

 * @author 肖嘉威
 * @date 2026/10/24
 */
class PowerLogTailer internal constructor(path: Path, sessionId: String, maxLineBytes: Int, access: SourceAccess,
    private val onRecord: ((LogRecord, GameLogSession.Frame) -> Unit)? = null,
    private val nanoTime: () -> Long = System::nanoTime,
    private val startAtLatestGame: Boolean = false) :
    AutoCloseable {
    enum class SourceStatusEnum {
        CATCHING_UP, CAUGHT_UP, WAITING_FOR_LINE, MISSING
    }

    /**
     * 启动扫描选定的位置，以及跳过记录中的终局和观战状态。
     */
    data class Startup(val offset: Long, val gameEnded: Boolean, val spectating: Boolean)

    var startup: Startup? = null
        private set

    class SourceDiagnostic(override val code: String, override val message: String) : PowerLogSourceDiagnostic {
        fun code() = code
        fun message() = message
        override fun equals(other: Any?): Boolean = other is SourceDiagnostic && code == other.code && message == other.message
        override fun hashCode() = java.util.Objects.hash(code, message)
        override fun toString() = "SourceDiagnostic(code=$code, message=$message)"
    }

    /**
     * Frame 包含本轮产生的全部事件、诊断及最新快照。
     * bytesRead 统计负载读入量，包括未使用的预读字节；每次验证至多额外读取
     * 两个 64 字节锚点。未使用的字节会在下一轮重新读取。
     * caughtUp 要求已到达 EOF 且没有不完整行，但核心仍可能尚未就绪。
     */
    class PollResult @JvmOverloads constructor(
        frame: GameLogSession.Frame,
        linesRead: Int,
        bytesRead: Int,
        caughtUp: Boolean,
        sourceStatus: SourceStatusEnum,
        sourceDiagnostics: List<SourceDiagnostic>,
        override val liveActivity: PowerLogActivityEnum? = null,
        override val historyBoundaryMissing: Boolean = false
    ) : PowerLogPollResult {
        override val available get() = sourceStatus != SourceStatusEnum.MISSING
        override val frame: GameLogSession.Frame
        override val linesRead: Int
        override val bytesRead: Int
        override val caughtUp: Boolean
        val sourceStatus: SourceStatusEnum
        override val sourceDiagnostics: List<SourceDiagnostic>

        init {
            this.sourceStatus = sourceStatus
            this.caughtUp = caughtUp
            this.bytesRead = bytesRead
            this.linesRead = linesRead
            this.frame = frame
            var sourceDiagnostics = sourceDiagnostics
            sourceDiagnostics = java.util.List.copyOf<SourceDiagnostic>(sourceDiagnostics)
            this.sourceDiagnostics = sourceDiagnostics
        }
    
        fun frame() = frame
        fun linesRead() = linesRead
        fun bytesRead() = bytesRead
        fun caughtUp() = caughtUp
        fun sourceStatus() = sourceStatus
        fun sourceDiagnostics() = sourceDiagnostics
        override fun equals(other: Any?): Boolean = other is PollResult && frame == other.frame && linesRead == other.linesRead && bytesRead == other.bytesRead && caughtUp == other.caughtUp && sourceStatus == other.sourceStatus && sourceDiagnostics == other.sourceDiagnostics && liveActivity == other.liveActivity && historyBoundaryMissing == other.historyBoundaryMissing
        override fun hashCode() = java.util.Objects.hash(frame, linesRead, bytesRead, caughtUp, sourceStatus, sourceDiagnostics, liveActivity, historyBoundaryMissing)
        override fun toString() = "PollResult(frame=$frame, linesRead=$linesRead, bytesRead=$bytesRead, caughtUp=$caughtUp, sourceStatus=$sourceStatus, sourceDiagnostics=$sourceDiagnostics, liveActivity=$liveActivity, historyBoundaryMissing=$historyBoundaryMissing)"
    }

    /** 包内 I/O 测试接缝，用于确定性失败测试，不作为插件扩展接口。  */
    internal interface SourceAccess {
        @Throws(IOException::class)
        fun attributes(path: Path): BasicFileAttributes

        @Throws(IOException::class)
        fun open(path: Path): SeekableByteChannel
    }

    private val path: Path
    private val session: GameLogSession
    private val access: SourceAccess
    private val maxLineBytes: Int
    private val input: PowerLogInput
    private val prefix: ByteArray = ByteArray(ANCHOR_BYTES)
    private val tail: ByteArray = ByteArray(ANCHOR_BYTES)
    private var prefixCount = 0
    private var tailCount = 0
    private var tailNext = 0
    private var offset: Long = 0
    private var hasSource = false
    private var fileKey: Any? = null
    private var observedLength: Long = 0
    private var closed = false
    private data class TailKey(val fileKey: Any?, val size: Long, val modified: java.nio.file.attribute.FileTime)

    private val optionsTail = LogOptionsTail<TailKey>(nanoTime)

    /** 构造时不打开或创建文件；首次轮询从字节零开始。  */
    constructor(path: Path, sessionId: String) : this(path, sessionId, DEFAULT_MAX_LINE_BYTES, DISK)

    constructor(path: Path, sessionId: String, maxLineBytes: Int) : this(path, sessionId, maxLineBytes, DISK)

    constructor(path: Path, sessionId: String, onRecord: (LogRecord, GameLogSession.Frame) -> Unit) :
        this(path, sessionId, DEFAULT_MAX_LINE_BYTES, DISK, onRecord)

    constructor(path: Path, sessionId: String, startAtLatestGame: Boolean,
                onRecord: (LogRecord, GameLogSession.Frame) -> Unit) :
        this(path, sessionId, DEFAULT_MAX_LINE_BYTES, DISK, onRecord, startAtLatestGame = startAtLatestGame)

    init {
        this.path = Objects.requireNonNull<Path>(path, "path").toAbsolutePath().normalize()
        this.session = GameLogSession(sessionId)
        this.maxLineBytes = maxLineBytes
        this.access = Objects.requireNonNull<SourceAccess>(access, "access")
        input = PowerLogInput(session, maxLineBytes)
    }

    /**
     * 读取量不超过 maxLines 个完整行和 maxBytes 个负载字节。
     * 启动时定位最后一局的扫描读取不计入解析预算。
     * 在行终止符到达前，不完整 UTF-8 序列保留为原始字节。CR 本身就是有效终止符，
     * 后续 LF 即使在下一轮才追加，也不会生成额外日志行。
     * 轮询到 EOF 不会结束解析器。读取失败直接抛出原异常，由调用方处理。
     */
    @Synchronized
    @Throws(IOException::class)
    fun poll(maxLines: Int, maxBytes: Int): PollResult {
        check(!closed) { "Power log tailer is closed" }
        require(maxLines > 0 && maxBytes > 0) { "poll budgets must be positive" }
        val batch: Batch = Batch()
        val before = attributes()
        access.open(path).use { channel ->
            if (hasSource && (differentKey(fileKey, before.fileKey())
                        || before.size() < observedLength || before.size() < offset || !anchorsMatch(channel))
            ) {
                rebuild()
                batch.source.add(
                    SourceDiagnostic(
                        "SOURCE_REBUILT",
                        "File identity, length or consumed-byte anchors changed"
                    )
                )
            }
            optionsTail.beforeRead(tailKey(before), session)?.let { input.observe(it, batch) }
            if (!hasSource && startAtLatestGame) {
                val selected = PowerLogStart.locate(channel, before.size(), maxLineBytes)
                offset = selected.offset
                // 跳读后仍使用文件头和游标前的字节检测来源替换。
                prefixCount = minOf(ANCHOR_BYTES.toLong(), offset).toInt()
                tailCount = prefixCount
                for ((position, bytes) in listOf(0L to prefix, (offset - tailCount) to tail)) {
                    val buffer = ByteBuffer.wrap(bytes, 0, prefixCount)
                    channel.position(position)
                    while (buffer.hasRemaining()) {
                        val count = channel.read(buffer)
                        if (count < 0) throw EOFException("File ended while positioning Power log")
                        if (count == 0) throw IOException("Source made no progress while positioning Power log")
                    }
                }
                tailNext = tailCount % ANCHOR_BYTES
                startup = selected
                input.reset(ended = selected.gameEnded)
            }
            if (!hasSource) input.attachedAt = before.size()
            hasSource = true
            fileKey = before.fileKey()
            observedLength = before.size()
            read(channel, before.size(), maxLines, maxBytes, batch)

            val after = attributes()
            if (differentKey(
                    before.fileKey(),
                    after.fileKey()
                ) || after.size() < before.size() || after.size() < offset || !anchorsMatch(channel)
            ) {
                rebuild()
                // 替换快照不能携带旧代次的事件。
                batch.events.clear()
                batch.liveActivity = null
                batch.source.add(
                    SourceDiagnostic(
                        "SOURCE_CHANGED_DURING_POLL",
                        "File changed during reading; replay restarts on the next poll"
                    )
                )
                return result(batch, false, SourceStatusEnum.CATCHING_UP)
            }
            observedLength = after.size()
            val atEnd = offset >= after.size()
            val caughtUp = input.caughtUp(atEnd)
            settleDiskOptions(after, caughtUp, batch)
            val status: SourceStatusEnum = if (caughtUp)
                SourceStatusEnum.CAUGHT_UP
            else
                if (atEnd) SourceStatusEnum.WAITING_FOR_LINE else SourceStatusEnum.CATCHING_UP
            return result(batch, caughtUp, status)
        }
    }

    /**
     * 磁盘日志不输出 Options 结束标记。完整行尾部至少稳定 250 毫秒后暂定发布，
     * 不把 EOF 当作 finish；追加后先撤销，保留原包继续收集。
     */
    private fun settleDiskOptions(attributes: BasicFileAttributes, caughtUp: Boolean, batch: Batch) {
        val frame = optionsTail.settle(tailKey(attributes), caughtUp, session) ?: return
        input.observe(frame, batch)
        if (caughtUp && frame.events().isNotEmpty()) {
            batch.source += SourceDiagnostic("DISK_OPTIONS_STABLE_TAIL",
                "磁盘完整行尾部持续稳定，暂定发布动作选项；后续追加立即撤销，不代表协议已证实完整")
        }
    }

    private fun tailKey(attributes: BasicFileAttributes) =
        TailKey(attributes.fileKey(), attributes.size(), attributes.lastModifiedTime())

    @Throws(IOException::class)
    private fun attributes(): BasicFileAttributes {
        val attributes = access.attributes(path)
        if (!attributes.isRegularFile) throw IOException("Power log source is not a regular file: " + path)
        return attributes
    }

    @Throws(IOException::class)
    private fun read(channel: SeekableByteChannel, boundary: Long, maxLines: Int, maxBytes: Int, batch: Batch) {
        val buffer = ByteBuffer.allocate(min(BUFFER_BYTES, maxBytes))
        while (offset < boundary && batch.lines < maxLines && batch.bytes < maxBytes) {
            buffer.clear()
            buffer.limit(min(min(buffer.capacity(), maxBytes - batch.bytes).toLong(), boundary - offset).toInt())
            channel.position(offset)
            val count = channel.read(buffer)
            if (count < 0) throw EOFException("File ended before the observed read boundary")
            if (count == 0) break
            batch.bytes += count
            val start = offset
            try {
                input.consume(buffer.array(), 0, count, start, maxLines, batch, onRecord)
            } finally {
                for (index in 0 until (input.nextByteSequence - start).toInt()) consumed(buffer.array()[index])
            }
        }
    }

    private fun consumed(value: Byte) {
        if (prefixCount < ANCHOR_BYTES) prefix[prefixCount++] = value
        tail[tailNext] = value
        tailNext = (tailNext + 1) % ANCHOR_BYTES
        tailCount = min(tailCount + 1, ANCHOR_BYTES)
        offset++
    }

    @Throws(IOException::class)
    private fun anchorsMatch(channel: SeekableByteChannel): Boolean {
        if (!matches(channel, 0, prefix.copyOf(prefixCount))) return false
        val expected: ByteArray = ByteArray(tailCount)
        val start: Int = (tailNext + ANCHOR_BYTES - tailCount) % ANCHOR_BYTES
        for (i in 0..<tailCount) expected[i] = tail[(start + i) % ANCHOR_BYTES]
        return matches(channel, offset - tailCount, expected)
    }

    private fun rebuild() {
        session.beginRebuild()
        input.reset()
        prefixCount = 0
        tailCount = 0
        tailNext = 0
        offset = 0
        hasSource = false
        fileKey = null
        observedLength = 0
        optionsTail.reset()
        startup = null
    }

    private fun result(batch: Batch, caughtUp: Boolean, status: SourceStatusEnum): PollResult =
        PollResult(
            input.resultFrame(batch, caughtUp), batch.lines, batch.bytes, caughtUp, status,
            batch.source, batch.liveActivity, input.historyBoundaryMissing(caughtUp)
        )

    /** 关闭操作幂等；先等待进行中的轮询结束，之后拒绝新轮询。  */
    @Synchronized
    override fun close() {
        closed = true
        input.reset()
    }

    private class Batch : PowerLogBatch() {
        val source = ArrayList<SourceDiagnostic>()
    }

    companion object {
        private const val BUFFER_BYTES = 8192
        private const val ANCHOR_BYTES = 64
        private const val DEFAULT_MAX_LINE_BYTES = 1024 * 1024

        private val DISK: SourceAccess = object : SourceAccess {
            @Throws(IOException::class)
            override fun attributes(path: Path): BasicFileAttributes {
                return Files.readAttributes<BasicFileAttributes>(path, BasicFileAttributes::class.java)
            }

            @Throws(IOException::class)
            override fun open(path: Path): SeekableByteChannel {
                return FileChannel.open(path, StandardOpenOption.READ)
            }
        }

        @Throws(IOException::class)
        private fun matches(channel: SeekableByteChannel, position: Long, expected: ByteArray): Boolean {
            if (expected.size == 0) return true
            val actual = ByteBuffer.allocate(expected.size)
            channel.position(position)
            while (actual.hasRemaining()) {
                val count = channel.read(actual)
                if (count < 0) return false
                if (count == 0) throw IOException("Source made no progress while verifying consumed-byte anchors")
            }
            return expected.contentEquals(actual.array())
        }

        private fun differentKey(previous: Any?, current: Any?): Boolean {
            return (previous != null || current != null) && previous != current
        }
    }
}

/**
 * 两种日志来源在完整行尾部稳定 250 毫秒后发布动作选项，出现新字节时先撤销。
 */
internal class LogOptionsTail<K : Any>(private val nanoTime: () -> Long = System::nanoTime) {
    private var tail: K? = null
    private var since = 0L

    fun reset() {
        tail = null
    }

    fun beforeRead(key: K, session: GameLogSession): GameLogSession.Frame? {
        if (tail == null || tail == key) return null
        reset()
        return session.revokeStableDiskOptions()
    }

    fun settle(key: K, caughtUp: Boolean, session: GameLogSession): GameLogSession.Frame? {
        if (!caughtUp) {
            reset()
            return session.revokeStableDiskOptions()
        }
        if (session.pendingOptionsHeader().isEmpty) {
            reset()
            return null
        }
        val now = nanoTime()
        if (tail != key) {
            tail = key
            since = now
            return null
        }
        if (now - since < 250_000_000L) return null
        return session.publishStableDiskOptions().takeIf { it.events.isNotEmpty() }
    }
}
