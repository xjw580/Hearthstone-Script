package club.xiaojiawei.hs.extractor

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors

/**
 * 复用数据库中未变更资源包的解析结果，只扫描新增或修改的包。
 * 更新完成后一次提交，缺少纹理的卡牌也保留定义，供后续资源更新重新匹配。
 * @author 肖嘉威
 * @date 2026/10/26
 */
internal class CardArtIndexRepository(
    private val game: Path,
    private val locale: String,
    private val store: CardArtIndexStore
) {
    private var snapshot: StoredCardArtIndex? = null
    private var resolved: CardArtIndex? = null

    fun index(
        version: String,
        definitionFiles: List<Path>,
        primaryFiles: List<Path>,
        otherFiles: List<Path>,
        readDefinitions: (Path) -> Map<String, String>,
        readTextures: (Path) -> List<TextureInfo>,
        progress: (String) -> Unit,
    ): CardArtIndexUpdate {
        require(primaryFiles.isNotEmpty()) { "No local card texture bundles found" }
        val root = game.toAbsolutePath().normalize().toString()
        val previous = (snapshot ?: store.load())?.takeIf { it.locale == locale }
        val recorded = previous?.bundles.orEmpty().associateBy { it.path }
        val sources = definitionFiles + primaryFiles + otherFiles
        val definitionPaths = definitionFiles.toSet()
        val directory = game.resolve("Data/Win")
        val pending = mutableListOf<Int>()
        val bundles = sources.mapIndexedTo(ArrayList(sources.size)) { index, path ->
            val relative = directory.relativize(path).toString().replace('\\', '/')
            val attributes = Files.readAttributes(path, BasicFileAttributes::class.java)
            val old = recorded[relative]
            if (old != null && old.size == attributes.size() && old.modifiedTime == attributes.lastModifiedTime().toString()) old
            else {
                pending.add(index)
                IndexedResourceBundle(relative, attributes.size(), attributes.lastModifiedTime().toString())
            }
        }
        val changed = pending.isNotEmpty() || previous?.gameVersion != version || recorded.size != sources.size
        if (!changed) resolved?.let { return CardArtIndexUpdate(it, false) }
        scanBundles(pending, bundles, progress) { index, bundle ->
            val path = sources[index]
            if (path in definitionPaths) bundle.copy(definitions = readDefinitions(path))
            else bundle.copy(textures = readTextures(path))
        }
        val next = StoredCardArtIndex(root, locale, version, bundles)
        val result = resolve(next, primaryFiles.map { it.fileName.toString() }.toSet())
        if (changed) store.save(next)
        snapshot = next
        resolved = result
        progress(if (pending.isEmpty()) "已从数据库加载 ${result.cards.size} 张原画索引" else "原画索引已保存，更新 ${pending.size} 个资源包")
        return CardArtIndexUpdate(result, changed)
    }

    private fun scanBundles(
        pending: List<Int>,
        bundles: MutableList<IndexedResourceBundle>,
        progress: (String) -> Unit,
        parse: (Int, IndexedResourceBundle) -> IndexedResourceBundle,
    ) {
        if (pending.isEmpty()) return
        // 每个工作线程同时持有一个包的压缩数据和解压数据。
        val workers = minOf(pending.size, Runtime.getRuntime().availableProcessors(), 4)
        Executors.newFixedThreadPool(workers).use { pool ->
            val completed = ExecutorCompletionService<IndexedValue<IndexedResourceBundle>>(pool)
            val remaining = pending.iterator()
            fun submitNext() {
                val index = remaining.next()
                val bundle = bundles[index]
                completed.submit { IndexedValue(index, parse(index, bundle)) }
            }
            try {
                repeat(workers) { submitNext() }
                repeat(pending.size) { count ->
                    val (index, bundle) = completed.take().get()
                    // 相同卡牌和同尺寸纹理的取舍依赖源文件顺序。
                    bundles[index] = bundle
                    progress("正在建立原画索引（${count + 1}/${pending.size}）")
                    if (remaining.hasNext()) submitNext()
                }
            } catch (error: ExecutionException) {
                throw error.cause ?: error
            } finally {
                pool.shutdownNow()
            }
        }
    }

    private fun resolve(index: StoredCardArtIndex, primaryPaths: Set<String>): CardArtIndex {
        val definitions = linkedMapOf<String, String>()
        index.bundles.forEach { definitions.putAll(it.definitions) }
        require(definitions.isNotEmpty()) { "No local card portrait definitions found" }
        val textures = linkedMapOf<String, TextureInfo>()
        fun choose(texture: TextureInfo) {
            val previous = textures[texture.guid]
            if (previous == null || texture.width.toLong() * texture.height > previous.width.toLong() * previous.height)
                textures[texture.guid] = texture
        }
        index.bundles.filter { it.path in primaryPaths }.forEach { it.textures.forEach(::choose) }
        val remaining = definitions.values.toSet() - textures.keys
        index.bundles.filter { it.path !in primaryPaths }.forEach { bundle ->
            bundle.textures.filter { it.guid in remaining }.forEach(::choose)
        }
        val cards = linkedMapOf<String, CardArt>()
        val missing = linkedMapOf<String, String>()
        definitions.toSortedMap().forEach { (id, guid) ->
            val texture = textures[guid]
            if (texture == null) missing[id] = guid else cards[id] = CardArt(id, texture)
        }
        return CardArtIndex(cards, missing, textures, definitions.size)
    }
}
