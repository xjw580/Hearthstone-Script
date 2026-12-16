/**
 * 从炉石客户端资源建立原画索引并按需解码卡牌原画。
 *
 * @author 肖嘉威
 * @date 2026/10/26
 */
package club.xiaojiawei.hs.extractor

import club.xiaojiawei.hs.extractor.unity.TextureDecoder
import club.xiaojiawei.hs.extractor.unity.UnityBundle
import club.xiaojiawei.hs.extractor.unity.asFields
import club.xiaojiawei.hs.extractor.unity.checkedInt
import club.xiaojiawei.hs.extractor.unity.number
import club.xiaojiawei.hs.extractor.unity.text
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock
import javax.imageio.ImageIO
import kotlin.collections.iterator
import kotlin.io.path.name

data class TextureInfo(
    val guid: String, val name: String, val bundle: String, val assetFile: String,
    val pathId: Long, val width: Int, val height: Int, val format: Int
)
data class CardArt(val cardId: String, val texture: TextureInfo)
data class CardArtIndex(
    val cards: Map<String, CardArt>, val missingCards: Map<String, String>,
    val textures: Map<String, TextureInfo>, val definitionCount: Int
)
data class CardArtIndexUpdate(val index: CardArtIndex, val updated: Boolean)
data class ExportReport(
    val textureCount: Int, val cardCount: Int, val missingCardCount: Int, val outputDirectory: String,
    val information: CardInfoExportReport? = null, val writtenTextures: Int = 0, val skippedTextures: Int = 0
)

/** 本地文件接口；exportAsync 通过后台生产消费线程逐张输出关联后的卡牌资料。 */
class CardArtExtractor(gameDirectory: Path, private val locale: String = "zhcn", indexDatabase: Path? = null) {
    private val game = gameDirectory.toAbsolutePath().normalize()
    private val bundles = game.resolve("Data/Win")
    private val exportLock = ReentrantLock()
    @Volatile private var cachedIndex: CardArtIndex? = null
    private val store = indexDatabase?.let(::CardArtIndexStore)
    private val repository = store?.let { CardArtIndexRepository(game, locale.lowercase(Locale.ROOT), it) }
    private val versionReader = HearthstoneVersionReader(game)
    private val cardInfoExtractor by lazy {
        CardInfoExtractor(game, if (locale.equals("global", ignoreCase = true)) "enUS" else locale)
    }

    init {
        require(Files.isDirectory(bundles)) { "Bundle directory does not exist: $bundles" }
        require(Regex("[a-zA-Z]{4}|global").matches(locale)) { "Invalid Hearthstone locale $locale" }
    }

    /** 更新持久化索引，并报告本次是否写入数据库。 */
    @Synchronized
    fun updateIndex(progress: (String) -> Unit = {}): CardArtIndexUpdate {
        val indexRepository = requireNotNull(repository) { "更新原画索引需要指定索引数据库" }
        return indexRepository.index(
            versionReader.read(), definitionFiles(), files("cardtexture*-texture-*.unity3d"),
            files("*-texture-*.unity3d").filter { !it.name.startsWith("cardtexture") },
            { readDefinitionBundle(it) }, { textureMetadata(it) }, progress,
        )
    }

    /** 配置数据库时按版本和资源包指纹增量更新索引；不缓存纹理像素。 */
    @Synchronized
    fun index(progress: (String) -> Unit = {}): CardArtIndex {
        if (repository != null) return updateIndex(progress).index
        cachedIndex?.let { return it }
        val definitions = readDefinitions(progress)
        val textures = linkedMapOf<String, TextureInfo>()
        val textureBundles = files("cardtexture*-texture-*.unity3d")
        require(textureBundles.isNotEmpty()) { "No local card texture bundles found" }
        textureBundles.forEachIndexed { index, path ->
            for (info in textureMetadata(path)) {
                val previous = textures[info.guid]
                if (previous == null || info.width.toLong() * info.height > previous.width.toLong() * previous.height)
                    textures[info.guid] = info
            }
            if ((index + 1) % 20 == 0 || index == textureBundles.lastIndex)
                progress("Indexed textures ${index + 1}/${textureBundles.size}: ${textures.size}")
        }
        // 基础及高级资源包也可能包含普通卡牌原画，例如火球术。
        val unresolved = definitions.values.toMutableSet().apply { removeAll(textures.keys) }
        if (unresolved.isNotEmpty()) {
            val wanted = unresolved.toSet()
            val otherBundles = files("*-texture-*.unity3d").filter { !it.name.startsWith("cardtexture") }
            for ((at, path) in otherBundles.withIndex()) {
                for (info in textureMetadata(path, wanted)) {
                    val previous = textures[info.guid]
                    if (previous == null || info.width.toLong() * info.height > previous.width.toLong() * previous.height)
                        textures[info.guid] = info
                    unresolved.remove(info.guid)
                }
                if ((at + 1) % 50 == 0 || at == otherBundles.lastIndex || unresolved.isEmpty())
                    progress("Fallback textures ${at + 1}/${otherBundles.size}: ${unresolved.size} portrait GUIDs unresolved")
            }
        }
        val cards = linkedMapOf<String, CardArt>()
        val missing = linkedMapOf<String, String>()
        for ((id, guid) in definitions.toSortedMap()) {
            val texture = textures[guid]
            if (texture == null) missing[id] = guid else cards[id] = CardArt(id, texture)
        }
        return CardArtIndex(cards.toMap(), missing.toMap(), textures.toMap(), definitions.size).also { cachedIndex = it }
    }

    /** 返回 null 表示未知卡牌 ID，或本地资源包没有该卡牌定义引用的纹理。 */
    fun image(cardId: String): BufferedImage? = index().cards[cardId]?.let { readTexture(it.texture) }

    fun png(cardId: String): ByteArray? = image(cardId)?.let(::encodePng)

    /**
     * 从已准备好的索引数据库查询单张原画，不触发资源包扫描。
     */
    fun indexedPng(cardId: String): ByteArray? =
        requireNotNull(store) { "读取原画需要指定索引数据库" }.findTexture(cardId)?.let { encodePng(readTexture(it)) }

    private fun encodePng(image: BufferedImage): ByteArray =
        ByteArrayOutputStream().use { output ->
            check(ImageIO.write(image, "png", output)) { "PNG encoder unavailable" }
            output.toByteArray()
        }

    /** 读取静态卡牌资料，不扫描原画资源包。 */
    fun cardInfo(cardId: String): CardInfo? = cardInfoExtractor.card(cardId)
    fun cardInfo(dbfId: Int): CardInfo? = cardInfoExtractor.card(dbfId)

    fun readTexture(texture: TextureInfo): BufferedImage {
        val path = bundles.resolve(texture.bundle).normalize()
        require(path.parent == bundles) { "Texture bundle must be inside $bundles" }
        return decode(texture, load(path))
    }

    /** 一次导出原画及关联的卡牌资料；overwrite 参数用于控制是否重写已有文件。 */
    fun exportAll(outputDirectory: Path, overwrite: Boolean = false, progress: (String) -> Unit = {}): ExportReport =
        exportAll(outputDirectory, ExportOptions(skipExisting = !overwrite), progress)

    fun exportAll(outputDirectory: Path, options: ExportOptions, progress: (String) -> Unit = {}): ExportReport {
        return runExport(outputDirectory, options, {}, progress, ExportCancellation())
    }

    /** 立即返回任务；生产端扫描期间即可陆续收到已完成的卡牌结果。 */
    fun exportAsync(outputDirectory: Path, options: ExportOptions = ExportOptions(),
                    onCard: (CardExportResult) -> Unit, progress: (String) -> Unit = {}): ExportTask {
        val cancellation = ExportCancellation()
        return ExportTask(cancellation).start { runExport(outputDirectory, options, onCard, progress, cancellation) }
    }

    /** 导出选中的原画；cardIds 为 null 时导出全部。以卡牌 ID 命名，不附带资料文件。 */
    fun exportImagesAsync(outputDirectory: Path, cardIds: Collection<String>? = null,
                          options: ExportOptions = ExportOptions(),
                          progress: (String) -> Unit = {}): ExportTask {
        val selected = cardIds?.distinct()
        val cancellation = ExportCancellation()
        return ExportTask(cancellation).start {
            val output = validateOutput(outputDirectory)
            progress("正在建立原画索引…")
            val index = index { cancellation.check() }
            cancellation.check()
            val ids = selected ?: (index.cards.keys + index.missingCards.keys).toList()
            Files.createDirectories(output)
            var written = 0
            var skipped = 0
            var missing = 0
            var completed = 0
            // 同一资源包只读取一次；按包释放内存，避免全量导出长期持有像素数据。
            for ((bundleName, group) in ids.groupBy { index.cards[it]?.texture?.bundle }) {
                cancellation.check()
                val bundle by lazy { load(bundles.resolve(requireNotNull(bundleName))) }
                for (id in group) {
                    cancellation.check()
                    val texture = index.cards[id]?.texture
                    if (texture == null) missing++ else {
                        val file = output.resolve("${safeName(id)}.png")
                        if (options.skipExisting && validPng(file, texture)) skipped++ else {
                            val temporary = Files.createTempFile(output, ".card-art-", ".tmp")
                            try {
                                check(ImageIO.write(decode(texture, bundle), "png", temporary.toFile())) { "PNG 编码器不可用" }
                                cancellation.check()
                                Files.move(temporary, file, REPLACE_EXISTING)
                                written++
                            } finally { Files.deleteIfExists(temporary) }
                        }
                    }
                    completed++
                    if (completed % 20 == 0 || completed == ids.size)
                        progress("已处理 $completed/${ids.size} 张，写入 $written，跳过 $skipped，缺少原画 $missing")
                }
            }
            ExportReport(written + skipped, ids.size - missing, missing, output.toString(),
                writtenTextures = written, skippedTextures = skipped)
        }
    }

    private sealed interface ExportBatch {
        data class Textures(val bundle: UnityBundle, val textures: List<TextureInfo>) : ExportBatch
        data class Missing(val cards: List<CardInfo>) : ExportBatch
    }

    private fun runExport(outputDirectory: Path, options: ExportOptions, onCard: (CardExportResult) -> Unit,
                          progress: (String) -> Unit, cancellation: ExportCancellation): ExportReport {
        check(exportLock.tryLock()) { "An export is already running on this extractor" }
        try { return produceAndConsume(outputDirectory, options, onCard, progress, cancellation) }
        finally { exportLock.unlock() }
    }

    private fun produceAndConsume(outputDirectory: Path, options: ExportOptions, onCard: (CardExportResult) -> Unit,
                                  progress: (String) -> Unit, cancellation: ExportCancellation): ExportReport {
        val output = validateOutput(outputDirectory)
        val progressLock = Any()
        val callbackLock = Any()
        val delivered = mutableSetOf<String>()
        fun notifyProgress(message: String) = synchronized(progressLock) { cancellation.check(); progress(message) }
        val informationIndex = cardInfoExtractor.index(::notifyProgress)
        cancellation.check()
        val definitions = readDefinitions(::notifyProgress, cancellation::check)
        val cardsByGuid = definitions.entries.groupBy({ it.value }, { it.key })
        val names = mutableSetOf<String>()
        for (id in definitions.keys) require(names.add(safeName(id).lowercase(Locale.ROOT))) { "Card filename collision for $id" }
        val target = output.resolve("textures")
        val cardsFolder = output.resolve("cards")
        Files.createDirectories(target)
        Files.createDirectories(cardsFolder)
        val written = AtomicInteger()
        val skipped = AtomicInteger()
        val textures = linkedMapOf<String, TextureInfo>() // 仅由生产端持有，保持清单顺序稳定。
        val latest = ConcurrentHashMap<String, TextureInfo>()
        val textureLocks = ConcurrentHashMap<String, Any>()
        fun lock(guid: String) = textureLocks.computeIfAbsent(guid) { Any() }
        fun choose(texture: TextureInfo): Boolean = synchronized(lock(texture.guid)) {
            val previous = textures[texture.guid]
            if (previous == null || texture.width.toLong() * texture.height > previous.width.toLong() * previous.height) {
                textures[texture.guid] = texture
                latest[texture.guid] = texture
                true
            } else false
        }
        fun emitCard(card: CardInfo, status: ImageExportStatusEnum, checkpoint: () -> Unit) = synchronized(callbackLock) {
            checkpoint()
            if (delivered.add(card.cardId)) onCard(CardExportResult(card, status))
        }
        BoundedExportPipeline<ExportBatch>(options.consumerCount, options.queueCapacity, cancellation).run(produce = { enqueue, checkpoint ->
            val primary = files("cardtexture*-texture-*.unity3d")
            require(primary.isNotEmpty()) { "No local card texture bundles found" }
            primary.forEachIndexed { at, path ->
                checkpoint()
                val bundle = load(path)
                val selected = textureMetadata(path, bundle = bundle).filter(::choose)
                checkpoint()
                if (selected.isNotEmpty()) enqueue(ExportBatch.Textures(bundle, selected))
                notifyProgress("Queued texture bundle ${at + 1}/${primary.size}")
            }
            val wanted = definitions.values.toSet() - textures.keys
            if (wanted.isNotEmpty()) {
                val fallback = files("*-texture-*.unity3d").filter { !it.name.startsWith("cardtexture") }
                val extra = linkedMapOf<String, TextureInfo>()
                fallback.forEachIndexed { at, path ->
                    checkpoint()
                    for (texture in textureMetadata(path, wanted)) {
                        val previous = extra[texture.guid]
                        if (previous == null || texture.width.toLong() * texture.height > previous.width.toLong() * previous.height)
                            extra[texture.guid] = texture
                    }
                    if ((at + 1) % 50 == 0 || at == fallback.lastIndex)
                        notifyProgress("Fallback textures ${at + 1}/${fallback.size}")
                }
                for ((name, items) in extra.values.groupBy { it.bundle }) {
                    checkpoint()
                    val selected = items.filter(::choose)
                    if (selected.isNotEmpty()) enqueue(ExportBatch.Textures(load(bundles.resolve(name)), selected))
                }
            }
            informationIndex.cards.values.filter { definitions[it.cardId] !in textures }.chunked(256).forEach {
                checkpoint()
                enqueue(ExportBatch.Missing(it))
            }
            notifyProgress("Producer complete")
        }, consume = { batch, checkpoint ->
            when (batch) {
                is ExportBatch.Missing -> for (card in batch.cards) emitCard(card.copy(imagePath = null), ImageExportStatusEnum.MISSING, checkpoint)
                is ExportBatch.Textures -> {
                    for (texture in batch.textures) {
                        checkpoint()
                        val ready = mutableListOf<CardInfo>()
                        var status = ImageExportStatusEnum.SKIPPED
                        synchronized(lock(texture.guid)) {
                            if (latest[texture.guid] == texture) {
                                val file = target.resolve("${texture.guid}.png")
                                if (options.skipExisting && validPng(file, texture)) skipped.incrementAndGet()
                                else {
                                    val temporary = file.resolveSibling("${file.fileName}.tmp")
                                    check(ImageIO.write(decode(texture, batch.bundle), "png", temporary.toFile())) { "PNG encoder unavailable" }
                                    Files.move(temporary, file, REPLACE_EXISTING)
                                    written.incrementAndGet()
                                    status = ImageExportStatusEnum.WRITTEN
                                }
                                for (id in cardsByGuid[texture.guid].orEmpty()) {
                                    checkpoint()
                                    val relative = "cards/${safeName(id)}.png"
                                    linkImage(file, output.resolve(relative))
                                    informationIndex.cards[id]?.let { ready.add(it.copy(imagePath = relative)) }
                                }
                            }
                        }
                        for (card in ready) emitCard(card, status, checkpoint)
                    }
                    notifyProgress("Consumed bundle: ${written.get()} textures written, ${skipped.get()} skipped")
                }
            }
        })
        cancellation.check()
        check(delivered.size == informationIndex.cards.size) { "Not all card results were delivered" }
        val cards = linkedMapOf<String, CardArt>()
        val missing = linkedMapOf<String, String>()
        for ((id, guid) in definitions.toSortedMap()) {
            val texture = textures[guid]
            if (texture == null) missing[id] = guid else cards[id] = CardArt(id, texture)
        }
        val index = CardArtIndex(cards.toMap(), missing.toMap(), textures.toMap(), definitions.size)
        cachedIndex = index
        val imagePaths = index.cards.mapValues { (id, _) -> "cards/${safeName(id)}.png" }
        val information = cardInfoExtractor.exportLinked(output, imagePaths, options, ::notifyProgress)
        cancellation.check()
        val report = ExportReport(index.textures.size, index.cards.size, index.missingCards.size, output.toString(),
            information, written.get(), skipped.get())
        // 持久化内容数量而非本次写入数量，使内容未变化的清单也能复用。
        val summary = mapOf("textureCount" to report.textureCount, "cardCount" to report.cardCount,
            "missingCardCount" to report.missingCardCount, "outputDirectory" to report.outputDirectory,
            "informationCardCount" to information.cardCount, "cardsWithImages" to information.cardsWithImages,
            "cardsWithoutImages" to information.cardsWithoutImages)
        val manifest = mapOf("summary" to summary, "informationJson" to "cards-info.json",
            "informationCsv" to "cards-info.csv", "cards" to index.cards.mapValues { (id, card) ->
            mapOf("cardId" to id, "image" to "cards/${safeName(id)}.png", "texture" to card.texture)
        }, "textures" to index.textures, "missingCards" to index.missingCards)
        ExportFiles.writeJson(output.resolve("manifest.json"), manifest, options.skipExisting)
        cancellation.check()
        return report
    }

    private fun linkImage(source: Path, destination: Path) {
        if (Files.exists(destination) && Files.isSameFile(destination, source)) return
        val temporary = destination.resolveSibling("${destination.fileName}.tmp")
        Files.deleteIfExists(temporary)
        try { Files.createLink(temporary, source) }
        catch (_: UnsupportedOperationException) { Files.copy(source, temporary) }
        catch (_: IOException) { Files.copy(source, temporary) }
        Files.move(temporary, destination, REPLACE_EXISTING)
    }

    /** 同时导出一张卡牌的资料与原画；缺少原画时 imagePath 为 null。 */
    fun exportCard(cardId: String, outputDirectory: Path, options: ExportOptions = ExportOptions(),
                   progress: (String) -> Unit = {}): CardInfo {
        check(exportLock.tryLock()) { "An export is already running on this extractor" }
        try { return exportSingleCard(cardId, outputDirectory, options, progress) }
        finally { exportLock.unlock() }
    }

    private fun exportSingleCard(cardId: String, outputDirectory: Path, options: ExportOptions,
                                 progress: (String) -> Unit): CardInfo {
        val output = validateOutput(outputDirectory)
        cardInfoExtractor.index(progress)
        val info = requireNotNull(cardInfo(cardId)) { "No local information for card $cardId" }
        val texture = index(progress).cards[cardId]?.texture
        Files.createDirectories(output)
        var imagePath: String? = null
        if (texture != null) {
            imagePath = "${safeName(cardId)}.png"
            val path = output.resolve(imagePath)
            if (options.skipExisting && validPng(path, texture)) progress("Skipped existing $imagePath")
            else {
                val temporary = path.resolveSibling("${path.fileName}.tmp")
                check(ImageIO.write(readTexture(texture), "png", temporary.toFile())) { "PNG encoder unavailable" }
                Files.move(temporary, path, REPLACE_EXISTING)
            }
        }
        val result = info.copy(imagePath = imagePath)
        val path = output.resolve("${safeName(cardId)}.json")
        if (!ExportFiles.writeJson(path, result, options.skipExisting)) progress("Skipped existing ${path.fileName}")
        return result
    }

    private fun validateOutput(path: Path): Path = path.toAbsolutePath().normalize().also { output ->
        require(listOf("Data", "Hearthstone_Data", "Strings").none { output.startsWith(game.resolve(it)) }) {
            "Output must be outside the client's resource directories"
        }
    }

    private fun decode(texture: TextureInfo, bundle: UnityBundle): BufferedImage {
        val asset = bundle.assets.firstOrNull { it.name == texture.assetFile } ?: error("Missing asset ${texture.assetFile}")
        val obj = requireNotNull(asset.objects[texture.pathId]) { "Missing texture ${texture.pathId}" }
        require(obj.classId == 28) { "Object is not Texture2D" }
        return TextureDecoder.decode(obj.fields(), bundle)
    }

    internal fun definitionFiles(): List<Path> =
        (files("essential*-prefab-*.unity3d") + files("carddef*.unity3d"))
            .sortedWith(compareBy<Path> { isLocalized(it) }.thenBy { it.name.startsWith("carddef") }.thenBy { it.name })

    private fun readDefinitions(progress: (String) -> Unit, checkpoint: () -> Unit = {}): Map<String, String> {
        val definitions = linkedMapOf<String, String>()
        val paths = definitionFiles()
        paths.forEachIndexed { index, path ->
            definitions.putAll(readDefinitionBundle(path, checkpoint))
            if ((index + 1) % 25 == 0 || index == paths.lastIndex)
                progress("Definitions ${index + 1}/${paths.size}: ${definitions.size} card IDs")
        }
        require(definitions.isNotEmpty()) { "No local card portrait definitions found" }
        return definitions
    }

    private fun readDefinitionBundle(path: Path, checkpoint: () -> Unit = {}): Map<String, String> {
        checkpoint()
        val definitions = linkedMapOf<String, String>()
        val bundle = load(path)
        for (asset in bundle.assets) for (obj in asset.objects.values) if (obj.classId == 114) {
            checkpoint()
            val fields = obj.fields(setOf("m_GameObject", "m_PortraitTexturePath"))
            val reference = fields["m_PortraitTexturePath"] as? String ?: continue
            if (reference.isEmpty()) continue
            val guid = reference.substringAfterLast(':').lowercase(Locale.ROOT)
            require(Regex("[0-9a-f]{32}").matches(guid)) { "Invalid portrait reference $reference" }
            val pointer = fields["m_GameObject"].asFields()
            require(pointer.number("m_FileID") == 0L) { "External CardDef GameObject in ${path.name}" }
            val gameObject = requireNotNull(asset.objects[pointer.number("m_PathID")])
            val cardId = gameObject.fields(setOf("m_Name")).text("m_Name")
            require(cardId.isNotEmpty()) { "Empty CardDef ID in ${path.name}" }
            definitions[cardId] = guid
        }
        return definitions
    }

    private fun textureMetadata(path: Path, wanted: Set<String>? = null, bundle: UnityBundle = load(path)): List<TextureInfo> {
        return buildList {
            for (asset in bundle.assets) {
                val guids = linkedMapOf<Long, String>()
                for (container in asset.objects.values.filter { it.classId == 142 }) {
                    val entries = container.fields(setOf("m_Container"))["m_Container"] as? List<*> ?: continue
                    for (item in entries) {
                        val pair = item.asFields()
                        val guid = pair.text("first").lowercase(Locale.ROOT)
                        val pointer = pair["second"].asFields()["asset"].asFields()
                        if (Regex("[0-9a-f]{32}").matches(guid) && pointer.number("m_FileID") == 0L)
                            guids[pointer.number("m_PathID")] = guid
                    }
                }
                for (obj in asset.objects.values.filter { it.classId == 28 }) {
                    val guid = guids[obj.pathId] ?: digest("${path.name}:${asset.name}:${obj.pathId}")
                    if (wanted != null && guid !in wanted) continue
                    val fields = obj.fields(setOf("m_Name", "m_Width", "m_Height", "m_TextureFormat"))
                    add(TextureInfo(guid, fields.text("m_Name"), path.name, asset.name, obj.pathId,
                        fields.number("m_Width").checkedInt(), fields.number("m_Height").checkedInt(),
                        fields.number("m_TextureFormat").toInt()))
                }
            }
        }
    }

    private fun files(pattern: String): List<Path> = Files.newDirectoryStream(bundles, pattern).use { stream ->
        stream.filter { "_global" in it.name.lowercase(Locale.ROOT) || isLocalized(it) }.sortedBy { it.name }
    }
    private fun isLocalized(path: Path) = "_${locale.lowercase(Locale.ROOT)}" in path.name.lowercase(Locale.ROOT)
    private fun load(path: Path): UnityBundle = try { UnityBundle.load(path) }
        catch (exc: Exception) { throw IllegalArgumentException("Cannot parse bundle $path: ${exc.message}", exc) }

    private fun validPng(path: Path, texture: TextureInfo): Boolean = try {
        if (!Files.isRegularFile(path)) false else Files.newInputStream(path).buffered().use { stream ->
            stream.mark(8)
            val signature = stream.readNBytes(8)
            stream.reset()
            signature.contentEquals(byteArrayOf(0x89.toByte(), 80, 78, 71, 13, 10, 26, 10)) &&
                (ImageIO.read(stream)?.let { it.width == texture.width && it.height == texture.height } ?: false)
        }
    } catch (_: IOException) { false }

    companion object {
        /**
         * 只读比较原画索引的结构版本和客户端版本；资源包变化由索引更新时检查。
         */
        fun checkVersion(gameDirectory: Path, indexDatabase: Path): DatabaseVersionStatusEnum =
            CardArtIndexStore(indexDatabase).checkVersion(gameDirectory)

        internal fun digest(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        internal fun safeName(value: String): String {
            val cleaned = value.replace(Regex("[^A-Za-z0-9_.-]"), "_").trim('.', ' ').take(100)
            val reserved = Regex("CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9]", RegexOption.IGNORE_CASE)
                .matches(cleaned.substringBefore('.'))
            return if (cleaned == value && cleaned.isNotEmpty() && !reserved) cleaned
                else "${cleaned.ifEmpty { "unnamed" }}_${digest(value).take(12)}"
        }
    }
}
