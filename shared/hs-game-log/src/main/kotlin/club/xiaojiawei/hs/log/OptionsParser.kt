package club.xiaojiawei.hs.log

import club.xiaojiawei.hs.log.ProtocolEvent.*
import java.util.regex.Pattern

/**
 * Options 数据包在协议边界结束，或在可信对象树的每一行均匹配后结束。
 * @author 肖嘉威
 * @date 2026/10/24
 */
internal class OptionsParser {
    private var header: LogRecord? = null
    private var packetId = 0L
    private val options = mutableListOf<MutableOption>()
    private var current: MutableOption? = null
    private var sub: MutableSub? = null
    private var entries = 0
    private var invalid = false
    private var manifest: OptionsManifest? = null
    // 磁盘尾部稳定后可以暂定发布；保留整个包，以接收迟到的后续行。
    private var diskPublished = false

    fun pending() = header != null
    fun awaitingDecisionBoundary() = pending() && !diskPublished

    /** 文件稳定只是磁盘输入策略，不构成协议完整性证明，也不补造隐藏关键词。 */
    fun publishStableDiskTail(events: MutableList<ProtocolEvent>) {
        val record = header ?: return
        if (diskPublished || invalid || manifest != null || options.isEmpty()) return
        events += OptionsOffered(record, packetId, publishedOptions())
        diskPublished = true
    }

    /** 任何追加都会撤销暂定结果；原始行仍保留，后续 detail 可继续归入此包。 */
    fun revokeStableDiskTail(events: MutableList<ProtocolEvent>) {
        val record = header ?: return
        if (!diskPublished) return
        diskPublished = false
        events += OptionsStarted(record, packetId)
    }
    fun header() = header
    fun invalidate() { invalid = true }

    fun accept(record: LogRecord, text: String, events: MutableList<ProtocolEvent>, diagnostics: MutableList<ParseDiagnostic>) {
        val start = HEADER.matcher(text)
        if (start.matches()) {
            flush(events, diagnostics)
            packetId = start.group(1).toLong()
            header = record
            events += OptionsStarted(record, packetId)
            return
        }
        try {
            requireNotNull(header) { "option detail without packet header" }
            revokeStableDiskTail(events)
            require(++entries <= LIMIT) { "options packet exceeds entry limit" }
            val option = OPTION.matcher(text)
            val detail = DETAIL.matcher(text)
            when {
                option.matches() -> {
                    val row = MutableOption(index(option.group(1), options.size), option.group(2),
                        reference(option.group(3)), option.group(4), option.group(5))
                    current = row
                    options += row
                    sub = null
                }
                detail.matches() -> {
                    val parent = requireNotNull(current) { "target/sub-option without parent option" }
                    val entity = reference(detail.group(3))
                    if (detail.group(1) == "subOption") {
                        val row = MutableSub(index(detail.group(2), parent.subs.size), entity, detail.group(4), detail.group(5))
                        sub = row
                        parent.subs += row
                    } else {
                        val targets = sub?.targets ?: parent.targets
                        targets += OptionTarget(index(detail.group(2), targets.size), entity, detail.group(4), detail.group(5))
                    }
                }
                else -> throw IllegalArgumentException("unrecognized options packet line")
            }
            checkManifest(events, diagnostics)
        } catch (failure: IllegalArgumentException) {
            invalid = true
            throw failure
        }
    }

    fun confirm(expectedHeader: LogRecord, evidence: OptionsManifest, events: MutableList<ProtocolEvent>, diagnostics: MutableList<ParseDiagnostic>) {
        if (header == null || header != expectedHeader) return
        if (manifest != null && manifest != evidence) {
            rejectManifest("conflicting object trees for the same header", events, diagnostics)
            return
        }
        manifest = evidence
        checkManifest(events, diagnostics)
    }

    private fun checkManifest(events: MutableList<ProtocolEvent>, diagnostics: MutableList<ParseDiagnostic>) {
        val evidence = manifest ?: return
        if (invalid) return
        val expected = rows(evidence.options)
        val observed = rows(options.map { it.freeze() })
        if (evidence.packetId != packetId || observed.size > expected.size || observed != expected.subList(0, observed.size)) {
            rejectManifest("client object tree differs from emitted options rows", events, diagnostics)
            return
        }
        if (observed.size == expected.size) flush(events, diagnostics)
    }

    private fun rejectManifest(reason: String, events: MutableList<ProtocolEvent>, diagnostics: MutableList<ParseDiagnostic>) {
        invalid = true
        events += OptionsInvalidated(requireNotNull(header), reason)
        diagnostics += ParseDiagnostic(header, ParseDiagnostic.SeverityEnum.WARNING, "OPTIONS_MANIFEST_MISMATCH", reason)
    }

    fun flush(events: MutableList<ProtocolEvent>, diagnostics: MutableList<ParseDiagnostic>) {
        val record = header ?: return
        val evidence = manifest
        if (evidence != null && !invalid && entries != rows(evidence.options).size) {
            rejectManifest("options dump ended before the complete client object tree was emitted", events, diagnostics)
        }
        if (!diskPublished || invalid) events += if (invalid) OptionsInvalidated(record, "malformed options packet")
            else OptionsOffered(record, packetId, publishedOptions())
        reset()
    }

    /** 只有所有日志行匹配后才将隐藏关键词附加到已保留的原始实体文本上。 */
    private fun publishedOptions(): List<Option> {
        val observed = options.map { it.freeze() }
        val trusted = manifest ?: return observed
        return java.util.List.copyOf(observed.map { option ->
            val evidence = trusted.options[option.index]
            val subs = option.subOptions.map { item ->
                SubOption(item.index, item.entity, item.error, item.errorParam, item.targets,
                    evidence.subOptions[item.index].powerKeyword)
            }
            Option(option.index, option.type, option.entity, option.error, option.errorParam,
                option.targets, subs, evidence.powerKeyword)
        })
    }

    fun reset() {
        header = null
        options.clear()
        current = null
        sub = null
        entries = 0
        invalid = false
        manifest = null
        diskPublished = false
    }

    private data class Row(val kind: Int, val option: Int, val sub: Int, val index: Int, val type: String?,
        val entity: Int?, val error: String?, val param: String?)

    private class MutableOption(val index: Int, val type: String, val entity: EntityReference?, val error: String, val param: String) {
        val targets = mutableListOf<OptionTarget>()
        val subs = mutableListOf<MutableSub>()
        fun freeze() = Option(index, type, entity, error, param, targets, subs.map { it.freeze() })
    }

    private class MutableSub(val index: Int, val entity: EntityReference?, val error: String, val param: String) {
        val targets = mutableListOf<OptionTarget>()
        fun freeze() = SubOption(index, entity, error, param, targets)
    }

    companion object {
        private val HEADER = Pattern.compile("id=(\\d+)")
        private val OPTION = Pattern.compile("option (\\d+) type=(\\S+) mainEntity=(.*?) error=(\\S+) errorParam=(.*)")
        private val DETAIL = Pattern.compile("(target|subOption) (\\d+) entity=(.*?) error=(\\S+) errorParam=(.*)")
        private const val LIMIT = 16_384
        private fun entity(ref: EntityReference?) = if (ref == null) 0 else ref.entityId
        private fun rows(options: List<Option>): List<Row> = buildList {
            for (option in options) {
                add(Row(0, option.index, -1, option.index, option.type, entity(option.entity), option.error, option.errorParam))
                for (target in option.targets) add(Row(1, option.index, -1, target.index, "", entity(target.entity), target.error, target.errorParam))
                for (sub in option.subOptions) {
                    add(Row(2, option.index, sub.index, sub.index, "", entity(sub.entity), sub.error, sub.errorParam))
                    for (target in sub.targets) add(Row(3, option.index, sub.index, target.index, "", entity(target.entity), target.error, target.errorParam))
                }
            }
        }
        private fun index(raw: String, expected: Int): Int {
            val value = raw.toInt()
            require(value == expected) { "options packet indices are missing, duplicated or out of order" }
            return value
        }
        private fun reference(raw: String) = if (raw.isBlank()) null else PowerLogParser.reference(raw)
    }
}
