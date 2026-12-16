package club.xiaojiawei.hs.app.catalog

import club.xiaojiawei.hs.app.consts.DATA_DIR
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.utils.ConfigUtil
import club.xiaojiawei.hs.extractor.CardArtExtractor
import club.xiaojiawei.hs.extractor.DatabaseVersionStatusEnum
import club.xiaojiawei.hs.extractor.ExportOptions
import club.xiaojiawei.hs.extractor.ExportReport
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.sqlite.SQLiteConfig
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import java.util.concurrent.CompletionStage
import java.util.concurrent.Executors

/**
 * 在后台建立客户端原画索引，按选中的卡牌读取原画。
 * @author 肖嘉威
 * @date 2026/10/26
 */
object CardArtworkService {
    private var source: Path? = null
    private var cachedExtractor: CardArtExtractor? = null

    @Synchronized
    private fun extractor(directory: Path): CardArtExtractor {
        val normalized = directory.toAbsolutePath().normalize()
        return cachedExtractor?.takeIf { source == normalized } ?: CardArtExtractor(
            normalized, indexDatabase = DATA_DIR.resolve("card_art_index.db"),
        ).also {
            source = normalized
            cachedExtractor = it
        }
    }

    private val executor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "card-artwork").apply { isDaemon = true }
    }
    private val progress = MutableStateFlow<String?>(null)
    internal val indexProgress = progress.asStateFlow()

    fun load(cardId: String): CompletionStage<ByteArray?> =
        CardDatabaseService.prepareArtwork().thenApplyAsync({ ready ->
            if (ready == null) throw IOException("请先配置炉石安装目录以读取卡牌原画")
            extractor(ready.directory).indexedPng(cardId)
        }, executor)

    fun searchIds(text: String): List<String> {
        val database = DATA_DIR.resolve("card_art_index.db")
        if (!Files.isRegularFile(database)) throw IOException("请先在开发者选项中更新卡牌原画索引")
        val pattern = "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        val config = SQLiteConfig().apply { setReadOnly(true) }
        return DriverManager.getConnection("jdbc:sqlite:${database.toAbsolutePath()}", config.toProperties()).use { connection ->
            connection.prepareStatement(
                "SELECT DISTINCT card_id FROM card_definitions WHERE card_id LIKE ? ESCAPE '\\' " +
                    "ORDER BY CASE WHEN card_id = ? COLLATE NOCASE THEN 0 ELSE 1 END, card_id LIMIT 100"
            ).use { statement ->
                statement.setString(1, pattern)
                statement.setString(2, text)
                statement.executeQuery().use { rows ->
                    buildList { while (rows.next()) add(rows.getString("card_id")) }
                }
            }
        }
    }

    internal data class PreparedIndex(val directory: Path, val cardCount: Int? = null, val updated: Boolean = false)

    internal fun prepare(directory: Path, refresh: Boolean): PreparedIndex {
        if (checkVersion(directory) == DatabaseVersionStatusEnum.MATCH) {
            if (!refresh) return PreparedIndex(directory)
        } else {
            invalidate()
        }
        val ready = updateIndex(directory)
        if (ready.updated) System.gc()
        return ready
    }

    private fun updateIndex(directory: Path): PreparedIndex {
        progress.value = "正在检查原画资源包…"
        try {
            val result = extractor(directory).updateIndex { progress.value = it }
            return PreparedIndex(directory, result.index.cards.size, result.updated)
        } finally {
            // 单卡预览只需数据库，不长期持有全量资源包快照。
            invalidate()
            progress.value = null
        }
    }

    /**
     * 只读校验原画索引与指定客户端的版本。
     */
    fun checkVersion(directory: Path): DatabaseVersionStatusEnum =
        CardArtExtractor.checkVersion(directory, DATA_DIR.resolve("card_art_index.db"))

    fun export(directory: Path, cardIds: List<String>?, overwrite: Boolean, progress: (String) -> Unit): CardArtworkExport {
        val task = extractor(Path.of(ConfigUtil.getString(ConfigEnum.GAME_PATH))).exportImagesAsync(
            directory, cardIds, ExportOptions(skipExisting = !overwrite), progress,
        )
        return object : CardArtworkExport {
            override val completion = task.completion
            override fun cancel() { task.cancel() }
        }
    }

    @Synchronized
    private fun invalidate() {
        source = null
        cachedExtractor = null
    }
}

/**
 * 页面持有导出任务，取消完成后才允许启动下一次导出。
 * @author 肖嘉威
 * @date 2026/10/26
 */
interface CardArtworkExport {
    val completion: CompletionStage<ExportReport>
    fun cancel()
}
