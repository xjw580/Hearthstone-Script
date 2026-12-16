package club.xiaojiawei.hs.app.controller.javafx.settings

import club.xiaojiawei.hs.app.controller.javafx.settings.view.CardCatalogSettingsView

import club.xiaojiawei.func.FilterAction
import club.xiaojiawei.hs.app.catalog.CardArtworkExport
import club.xiaojiawei.hs.app.catalog.CardArtworkService
import club.xiaojiawei.hs.app.catalog.CardDatabaseService
import club.xiaojiawei.hs.app.catalog.CardCatalog
import club.xiaojiawei.hs.app.catalog.CatalogCard
import club.xiaojiawei.hs.app.catalog.cardSetName
import club.xiaojiawei.hs.app.interfaces.StageHook
import club.xiaojiawei.kt.dsl.config
import club.xiaojiawei.kt.ext.runUILater
import javafx.fxml.FXML
import javafx.fxml.Initializable
import javafx.scene.image.Image
import javafx.stage.DirectoryChooser
import javafx.stage.Window
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.future.await
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.net.URL
import java.nio.file.Path
import java.util.*
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletionException
import java.util.concurrent.CompletionStage

/**
 * 卡牌资料查询及本地原画预览。查询和选牌各自标识请求，过期结果不更新页面。
 * @author 肖嘉威
 * @date 2026/10/26
 */
class CardCatalogSettingsController(
    private val lookup: suspend (String, CardCatalog.FieldEnum, Int, Int) -> List<CatalogCard> = { pattern, field, limit, offset ->
        CardDatabaseService.catalog().await()
        withContext(Dispatchers.IO) { CardCatalog.default().searchPattern(pattern, field, limit, offset) }
    },
    private val artwork: (String) -> CompletionStage<ByteArray?> = CardArtworkService::load,
    private val exportArtwork: (Path, List<String>?, Boolean, (String) -> Unit) -> CardArtworkExport = CardArtworkService::export,
    private val chooseDirectory: (Window?) -> Path? = { owner ->
        DirectoryChooser().apply { title = "选择原画导出目录" }.showDialog(owner)?.toPath()
    },
) : CardCatalogSettingsView(), Initializable, StageHook {
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var exportTask: CardArtworkExport? = null

    private data class Query(val pattern: String, val field: CardCatalog.FieldEnum, val limit: Int, val offset: Int)

    private var currentQuery: Query? = null
    private var queryGeneration = 0L
    private var artworkGeneration = 0L
    private var artworkJob: Job? = null
    private var shown = false

    override fun initialize(url: URL?, bundle: ResourceBundle?) {
        queryField.config {
            items(SearchScopeEnum.entries)
            converter {
                it?.value
            }
        }
        queryField.selectionModel.selectFirst()
        cards.bindColumnSettingButton(columnSettings)
        cards.selectionModel.selectedItemProperty().addListener { _, _, card -> showCard(card); updateExportButtons() }
        query.onFilterAction = FilterAction { search() }
        listOf(limit, offset).forEach { it.setOnAction { search() } }
        artworkImage.fitWidthProperty().bind(artworkPane.widthProperty())
        updateExportButtons()
    }

    @FXML
    private fun exportSelectedArtwork() = startExport(cards.selectionModel.selectedItems.map { it.cardId })

    @FXML
    private fun exportAllArtwork() = startExport(null)

    private fun updateExportButtons() {
        val busy = exportTask != null
        exportSelected.isDisable = busy || cards.selectionModel.selectedItems.isEmpty()
        exportAll.isDisable = busy
        overwriteArtwork.isDisable = busy
        cancelExport.isDisable = !busy
    }

    private fun startExport(ids: List<String>?) {
        val directory = chooseDirectory(cards.scene?.window) ?: return
        try {
            val task = exportArtwork(directory, ids, overwriteArtwork.isSelected) {}
            exportTask = task
            updateExportButtons()
            task.completion.whenComplete { _, error ->
                runUILater {
                    exportTask = null
                    updateExportButtons()
                    var failure = error
                    while (failure is CompletionException) failure = failure.cause
                    if (failure == null) {
                        notificationManager.showError("导出成功", 1)
                    } else {
                        if (failure is CancellationException) {
                            notificationManager.showWarn("取消导出", 1)
                        } else {
                            notificationManager.showError("导出失败：${failure.message}", 3)
                        }
                    }
                }
            }
        } catch (failure: Exception) {
            notificationManager.showError("导出失败：${failure.message}", 3)
        }
    }

    @FXML
    private fun cancelArtworkExport() {
        exportTask?.cancel()
        cancelExport.isDisable = true
    }

    private fun search() {
        if (!shown) return
        val count = limit.text.toIntOrNull()
        val start = offset.text.toIntOrNull()
        if (count == null || count <= 0 || start == null || start < 0) {
            queryGeneration++
            previousPage.isDisable = true
            nextPage.isDisable = true
            notificationManager.showWarn("查询条数必须为正整数，偏移量必须为非负整数", 3)
            return
        }
        val text = query.text.trim()
        load(
            Query(
                if (fuzzySearch.isSelected) "%$text%" else text,
                if (queryField.value == SearchScopeEnum.ID) CardCatalog.FieldEnum.ID else CardCatalog.FieldEnum.NAME,
                count,
                start
            )
        )
    }

    @FXML
    private fun previous() {
        val request = currentQuery ?: return
        load(request.copy(offset = (request.offset - request.limit).coerceAtLeast(0)))
    }

    @FXML
    private fun next() {
        val request = currentQuery ?: return
        load(request.copy(offset = Math.addExact(request.offset, request.limit)))
    }

    private fun load(request: Query) {
        if (!shown) return
        currentQuery = request
        offset.text = request.offset.toString()
        val generation = ++queryGeneration
        previousPage.isDisable = true
        nextPage.isDisable = true
        cards.selectionModel.clearSelection()
        showCard(null)
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val result = runCatching { lookup(request.pattern, request.field, request.limit, request.offset) }
            currentCoroutineContext().ensureActive()
            runUILater {
                if (!shown || generation != queryGeneration) return@runUILater
                result.onSuccess { found ->
                    cards.setCards(found, request.offset)
                    previousPage.isDisable = request.offset == 0
                    nextPage.isDisable = found.size < request.limit
                }.onFailure { failure ->
                    cards.setCards(emptyList(), request.offset)
                    notificationManager.showError("查询失败：${failure.cause?.message ?: failure.message}", 3)
                }
            }
        }
    }

    private fun showCard(card: CatalogCard?) {
        val generation = ++artworkGeneration
        artworkJob?.cancel()
        artworkImage.image = null
        cardDetails.text = card?.let {
            "卡牌名：${it.name}\n卡牌ID：${it.cardId}\n数据库ID：${it.dbfId ?: "未知"}\n" +
                    "类型：${it.type ?: "未知"}    扩展包：${it.cardSetName}\n" +
                    "费用：${it.cost ?: "未知"}    攻击：${it.attack ?: "未知"}    生命：${it.health ?: "未知"}\n\n${it.text}"
        }.orEmpty()
        artworkStatus.text = if (card == null) "选择一张卡牌查看原画" else "正在加载原画…"
        if (card == null || !shown) return
        artworkJob = scope.launch {
            val progress = launch {
                CardArtworkService.indexProgress.collect { message ->
                    runUILater {
                        if (shown && generation == artworkGeneration && isActive) {
                            artworkStatus.text = message ?: "正在加载原画…"
                        }
                    }
                }
            }
            val result = try {
                runCatching { artwork(card.cardId).await() }
            } finally {
                progress.cancel()
            }
            currentCoroutineContext().ensureActive()
            runUILater {
                if (!shown || generation != artworkGeneration) return@runUILater
                result.onSuccess { bytes ->
                    if (bytes == null) {
                        artworkStatus.text = "本地资源中没有这张卡牌的原画"
                    } else {
                        val image = Image(ByteArrayInputStream(bytes))
                        if (image.isError) {
                            artworkStatus.text = "原画解码失败：${image.exception?.message}"
                        } else {
                            artworkImage.image = image
                            artworkStatus.text = "本地原画"
                        }
                    }
                }.onFailure { failure ->
                    artworkStatus.text = "原画加载失败：${failure.cause?.message ?: failure.message}"
                }
            }
        }
    }

    override fun onShown() {
        if (!scope.isActive) scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        shown = true
        search()
    }

    override fun onHidden() {
        if (exportTask != null) cancelArtworkExport()
        shown = false
        queryGeneration++
        artworkGeneration++
        scope.cancel()
    }

    override fun onHiding() = onHidden()
}
