package club.xiaojiawei.hs.app.catalog

import club.xiaojiawei.hs.app.consts.DATA_DIR
import club.xiaojiawei.hs.app.consts.GAME_PROGRAM_NAME
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.utils.ConfigUtil
import java.io.IOException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage

/**
 * 协调启动、查询和手动更新使用的两个卡牌数据库。
 * @author 肖嘉威
 * @date 2026/11/18 10:20
 */
internal object CardDatabaseService {
    private val catalog = DatabasePreparation(
        CardCatalog.default().path, "卡牌数据库", validateExisting = { CardCatalog.default().checkVersion() },
    ) { directory, _, progress ->
        LocalCardCatalogUpdater().update(directory, progress = progress)
    }
    private val artwork = DatabasePreparation(DATA_DIR.resolve("card_art_index.db"), "卡牌原画索引") { directory, refresh, _ ->
        CardArtworkService.prepare(directory, refresh)
    }

    fun catalog(refresh: Boolean = false, progress: (String) -> Unit = {}) =
        catalog.prepare(ConfigUtil.getString(ConfigEnum.GAME_PATH), refresh, progress)

    fun refreshArtwork() = prepareArtwork(refresh = true).thenApply { it?.cardCount }

    fun prepareArtwork(refresh: Boolean = false) =
        artwork.prepare(ConfigUtil.getString(ConfigEnum.GAME_PATH), refresh)
}

internal class DatabasePreparation<T>(
    private val database: Path,
    private val name: String,
    private val validateExisting: () -> Unit = {},
    private val update: (Path, Boolean, (String) -> Unit) -> T,
) {
    private var source: String? = null
    private var task: CompletableFuture<T?>? = null
    private var refreshing = false

    @Synchronized
    fun prepare(directory: String, refresh: Boolean = false, progress: (String) -> Unit = {}): CompletionStage<T?> {
        val previous = task
        if (previous != null && source == directory) {
            val reuse = when {
                !previous.isDone -> !refresh || refreshing
                refresh || previous.isCompletedExceptionally -> false
                else -> Files.isRegularFile(database)
            }
            if (reuse) return previous.minimalCompletionStage()
        }

        val next = (previous ?: CompletableFuture.completedFuture(null)).handleAsync { _, _ ->
            val game = try {
                directory.takeIf(String::isNotBlank)?.let(Path::of)
            } catch (_: InvalidPathException) {
                null
            }
            if (game != null && Files.isRegularFile(game.resolve(GAME_PROGRAM_NAME))) {
                update(game, refresh, progress)
            } else {
                if (!Files.isRegularFile(database)) throw IOException("请先配置炉石安装目录以生成$name")
                validateExisting()
                null
            }
        }
        task = next
        refreshing = refresh
        source = directory
        return next.minimalCompletionStage()
    }
}
