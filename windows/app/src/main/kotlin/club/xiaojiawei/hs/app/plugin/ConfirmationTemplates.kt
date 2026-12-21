package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.vision.VisualRegionReporter
import club.xiaojiawei.hs.vision.collectPixelRegions
import club.xiaojiawei.hs.vision.ObjectFrameRecognition
import club.xiaojiawei.hs.app.service.DisplayVisualRegionService
import club.xiaojiawei.hs.automation.ActionVisualEvidence
import club.xiaojiawei.hs.automation.ModeNavigation
import club.xiaojiawei.hs.app.bean.GameRect
import club.xiaojiawei.hs.app.catalog.CardArtworkService
import club.xiaojiawei.hs.app.config.actionLogMarker
import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.consts.LARGE_SCREEN_DIR
import club.xiaojiawei.hs.app.consts.visualSourceRoot
import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.service.AutomationBlockedException
import club.xiaojiawei.hs.app.utils.*
import club.xiaojiawei.hs.common.geometry.CoordinateTransform
import club.xiaojiawei.hs.common.geometry.GameLayoutLocator
import club.xiaojiawei.hs.common.geometry.PixelRect
import club.xiaojiawei.hs.common.geometry.ProjectedInput
import club.xiaojiawei.hs.common.geometry.RelativeRect
import club.xiaojiawei.hs.common.geometry.VisualLayoutEnum
import club.xiaojiawei.hs.runtime.ActionInputRejected
import club.xiaojiawei.hs.runtime.GamePageEnum
import club.xiaojiawei.hs.vision.TemplateMatchResult
import club.xiaojiawei.hs.vision.calibration.TemplateRegionBinding
import club.xiaojiawei.hs.vision.capture.FramePixels
import club.xiaojiawei.hs.vision.features.cardArtworkFeaturePath
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.cfg.CoercionAction
import com.fasterxml.jackson.databind.cfg.CoercionInputShape
import com.fasterxml.jackson.databind.type.LogicalType
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.treeToValue
import java.awt.image.BufferedImage
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletionStage

/**
 * 动作确认模板的加载与匹配
 * @author 肖嘉威
 * @date 2026/10/28 16:59
 */
class ConfirmationTemplates(
    val directory: Path = LARGE_SCREEN_DIR,
    private val cacheCardFeatures: () -> Boolean = { ConfigEnum.CACHE_CARD_FEATURES.getBoolean() },
    private val loadArtwork: (String) -> CompletionStage<ByteArray?> = CardArtworkService::load,
    internal val visualLayout: VisualLayoutEnum = VisualLayoutEnum.LARGE_SCREEN,
) : AutoCloseable {
    data class Region(
        val rect: GameRect, val threshold: Double,
        val structureRegions: List<GameRect> = emptyList(), val source: Path? = null,
        val binding: TemplateRegionBinding? = null,
        val sourceAspect: Double? = null,
        val verificationRect: RelativeRect? = null,
        val projection: ObjectFrameRecognition.Projection? = null,
    ) {
        override fun toString(): String =
            "%.4f, %.4f, %.4f, %.4f　阈值 %.2f".format(rect.left, rect.right, rect.top, rect.bottom, threshold)
    }

    /**
     * 模板文件及其检测区域。
     */
    internal data class TemplateFile(val path: Path, val region: Region)

    /**
     * JSON 定义中的模板属性。
     */
    data class TemplateType(
        val ref: TemplateRef, val label: String, val frameShape: TargetBorderShapeEnum? = null,
    ) {
        val id: String get() = ref.id
        val storagePath: String get() = ref.storagePath
        val category: String get() = storagePath.substringBefore('/')
        val isObjectTemplate: Boolean get() = ref is ObjectTemplateRef
        val usesStructureRegions: Boolean get() = isObjectTemplate
        val requiresSearchRect: Boolean get() = isObjectTemplate && frameShape == null
        override fun toString(): String = label
    }

    fun definitions(): List<TemplateType> {
        val types = templateDirectories.flatMap(::definitionsIn)
        if (types.map { it.id }.distinct().size != types.size) throw IOException("模板 ID 重复")
        return types
    }

    internal fun definitionsIn(group: String): List<TemplateType> {
        val path = directory.resolve(group)
        if (Files.notExists(path)) return emptyList()
        return Files.list(path).use { files ->
            files.filter { it.fileName.toString().endsWith(".json") && !it.fileName.toString().endsWith(".draft.json") }
                .sorted().map { definition(it) }.toList()
        }
    }

    internal fun definition(path: Path): TemplateType {
        val document = loadDocument<TemplateDocument>(path)
        if (!document.id.matches(templateIdPattern) || document.label.isBlank())
            throw IOException("模板 ID 或名称无效：$path")
        if (path.fileName.toString() != "${document.id}.json") throw IOException("模板 ID 与文件名不一致：$path")
        val storagePath = directory.relativize(path).joinToString("/").removeSuffix(".json")
        val ref = when (document.kind) {
            TemplateKindEnum.RESULT -> ResultTemplateRef(document.id, storagePath)
            TemplateKindEnum.OBJECT -> ObjectTemplateRef(document.id, storagePath)
        }
        return TemplateType(ref, document.label, document.frameShape)
    }

    @Synchronized
    fun definition(ref: TemplateRef): TemplateType = templateTypes.getOrPut(ref) {
        definition(directory.resolve("${ref.storagePath}.json")).also {
            if (it.ref != ref) throw IOException("模板引用与定义不一致：${ref.id}")
        }
    }

    internal data class ObjectSearch(val rect: GameRect?, val binding: TemplateRegionBinding?)

    internal fun readSearch(type: TemplateType): ObjectSearch {
        val path = manifest(type)
        if (Files.notExists(path)) return ObjectSearch(null, null)
        return readSearch(readDocument(path))
    }

    internal fun readSearch(document: TemplateDocument): ObjectSearch {
        val rect = document.searchRect?.let {
            it.gameRect().also { rect -> validate(Region(rect, 0.0)) }
        }
        return ObjectSearch(rect, document.searchBinding?.let(::readBinding))
    }

    internal fun searchPixels(search: ObjectSearch, width: Int, height: Int): PixelRect? =
        TemplateRegionBinding.resolve(
            search.binding, search.binding?.let { DesktopGameLayout.locator(width, height, visualLayout) },
            search.rect?.relativeRect(), CoordinateTransform.viewport(width, height), PixelRect(0, 0, width, height),
        )

    private data class LoadedRegion(val definition: Region, val matcher: ImageTemplateMatcherOpenCV.Matcher)
    private data class Frames(
        val detector: BattlefieldDetector, val threshold: Double,
        val search: ObjectSearch,
        val projections: List<ObjectFrameRecognition.Projection>,
    )

    /**
     * 对象位置相对于完整截图，中心为原点，横纵分别按截图宽高归一化。
     */
    data class ObjectDetection(val rect: RelativeRect, val score: Double)

    internal val mapper = jacksonObjectMapper().apply {
        enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
        coercionConfigFor(LogicalType.Textual)
            .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
            .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
            .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail)
        coercionConfigFor(LogicalType.Float)
            .setCoercion(CoercionInputShape.String, CoercionAction.Fail)
            .setCoercion(CoercionInputShape.EmptyString, CoercionAction.Fail)
        coercionConfigFor(LogicalType.Boolean)
            .setCoercion(CoercionInputShape.String, CoercionAction.Fail)
            .setCoercion(CoercionInputShape.EmptyString, CoercionAction.Fail)
            .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
    }
    private val shapeTemplates by lazy { definitions().filter { it.frameShape != null }.associateBy { it.frameShape } }
    private val templateTypes = mutableMapOf<TemplateRef, TemplateType>()
    private val pages = mutableMapOf<TemplateType, List<LoadedRegion>>()
    private var matchedFrame: Any? = null
    private val frameMatches = mutableMapOf<Triple<TemplateType, Boolean, String?>, Boolean>()
    private val results = VisualConfirmationLog(ConfigEnum.LOG_RESULT_TEMPLATES)
    private val unavailableTemplates = mutableMapOf<Pair<String, String>, String>()
    private val objectResults = VisualConfirmationLog(ConfigEnum.LOG_OBJECT_FRAMES)
    private val artworks = mutableMapOf<String, CardArtworkFeatures>()
    private val frames = mutableMapOf<TemplateType, Frames>()
    internal var closed = false
        private set

    @Synchronized
    internal fun readTemplates(type: TemplateType): List<TemplateFile> {
        val manifest = manifest(type)
        return readDocument(manifest).regions.map { definition ->
            val region = readRegion(definition)
            val file = definition.template?.takeIf { it.isNotBlank() }
                ?: throw IncompleteTemplateException("模板缺少文件名：$manifest")
            TemplateFile(directory.resolve(file), region)
        }
    }

    @Synchronized
    internal fun prepare(target: VisualTarget) {
        check(!closed) { "模板库已关闭" }
        prepare(type(target))
    }

    @Synchronized
    internal fun matches(target: VisualTarget, image: BufferedImage): Boolean =
        matches(type(target), image, target.powerAnchor)

    @Synchronized
    internal fun matches(target: VisualTarget, image: FramePixels): Boolean =
        matches(type(target), image, target.powerAnchor)

    internal fun matches(target: VisualTarget, frame: SharedFrame): Boolean {
        val type = type(target)
        return matchFrame(type, frame, powerAnchor = target.powerAnchor)
    }

    internal fun matches(
        type: TemplateType, frame: SharedFrame, reporter: VisualRegionReporter? = DisplayVisualRegionService.reporter,
    ): Boolean = matchFrame(type, frame, reporter).also {
        reportMatch(type, it, frame.id)
    }

    private fun reportMatch(type: TemplateType, matched: Boolean, frameId: Long? = null) {
        results.report("${type.label}（${type.id}）", "模板匹配=$matched", frameId)
    }

    @Synchronized
    private fun matchFrame(
        type: TemplateType, frame: SharedFrame, reporter: VisualRegionReporter? = DisplayVisualRegionService.reporter,
        powerAnchor: String? = null,
    ): Boolean {
        check(!closed) { "模板库已关闭" }
        if (matchedFrame !== frame.image.identity) {
            frameMatches.clear()
            matchedFrame = frame.image.identity
        }
        return frameMatches.getOrPut(Triple(type, reporter != null, powerAnchor)) {
            reporter.collectPixelRegions(frame.image.width, frame.image.height) { record ->
                page(type).all { (region, matcher) ->
                    matchRegion(type, region, frame.image.width, frame.image.height, powerAnchor) {
                        matcher.detect(frame.image, it, region.threshold, record)
                    }.matched
                }
            }
        }
    }

    @Synchronized
    internal fun prepare(type: TemplateType) {
        check(!closed) { "模板库已关闭" }
        try {
            page(type)
        } catch (failure: IOException) {
            throw AutomationBlockedException(failure.message ?: "模板配置不可用", failure)
        }
    }

    @Synchronized
    internal fun formatInput(
        image: FramePixels, locator: GameLayoutLocator, control: PageControlRef, source: GamePageEnum?,
    ): ProjectedInput {
        check(!closed) { "模板库已关闭" }
        val regions = page(definition(ResultTemplates.CONSTRUCTED_FORMAT_PICKER))
        return DisplayVisualRegionService.reporter.collectPixelRegions(image.width, image.height) { record ->
            ModeNavigation.requireFormatInput(locator, control, source) { button, picker ->
                val (region, matcher) = regions.singleOrNull { it.definition.binding?.anchor == button.id }
                    ?: throw ActionInputRejected("规则选择徽章采样缺失或重复：${button.id}")
                val area = region.binding?.copy(node = picker.state)?.project(locator)
                    ?: return@requireFormatInput false
                matcher.detect(image, area, region.threshold, record).getOrThrow().matched
            }
        }
    }

    @Synchronized
    internal fun matches(type: TemplateType, image: BufferedImage, powerAnchor: String? = null): Boolean {
        check(!closed) { "模板库已关闭" }
        return DisplayVisualRegionService.reporter.collectPixelRegions(image.width, image.height) { record ->
            page(type).all { (region, matcher) ->
                matchRegion(type, region, image.width, image.height, powerAnchor) {
                    matcher.detect(image, it, region.threshold, record)
                }.matched
            }
        }.also { reportMatch(type, it) }
    }

    @Synchronized
    internal fun matches(type: TemplateType, image: FramePixels, powerAnchor: String? = null): Boolean {
        check(!closed) { "模板库已关闭" }
        return DisplayVisualRegionService.reporter.collectPixelRegions(image.width, image.height) { record ->
            page(type).all { (region, matcher) ->
                matchRegion(type, region, image.width, image.height, powerAnchor) {
                    matcher.detect(image, it, region.threshold, record)
                }.matched
            }
        }.also { reportMatch(type, it) }
    }

    /**
     * 使用已保存模板计算各区域的匹配结果，供图片检测预览显示。
     */
    @Synchronized
    internal fun previewMatches(type: TemplateType, image: BufferedImage):
            List<Pair<Region, TemplateMatchResult>> {
        check(!closed) { "模板库已关闭" }
        return page(type).map { (region, matcher) ->
            region to matchRegion(type, region, image.width, image.height) {
                matcher.detect(image, it, region.threshold)
            }
        }
    }

    internal inline fun matchRegion(
        type: TemplateType, region: Region, width: Int, height: Int, powerAnchor: String? = null,
        atPixels: (PixelRect) -> Result<TemplateMatchResult>,
    ): TemplateMatchResult {
        val binding = region.binding?.forHeroPower(powerAnchor)
        val sample = if (binding === region.binding) region else region.copy(binding = binding)
        val area = regionPixels(type, sample, width, height) ?: return TemplateMatchResult(false, -1.0, 0, 0, 0)
        return atPixels(area).getOrThrow()
    }

    internal fun regionPixels(type: TemplateType, region: Region, width: Int, height: Int): PixelRect? =
        TemplateRegionBinding.resolve(
            region.binding, region.binding?.let { DesktopGameLayout.locator(width, height, visualLayout) },
            region.rect.takeIf { it.isValid() }?.relativeRect(), CoordinateTransform.viewport(width, height),
            PixelRect(0, 0, width, height),
        )

    @Synchronized
    internal fun <T> withArtwork(cardId: String, action: (CardArtworkFeatures) -> T): T {
        check(!closed) { "模板库已关闭" }
        return action(artwork(cardId))
    }

    @Synchronized
    internal fun <T> withFrames(action: (BattlefieldDetector, Double) -> T): T {
        check(!closed) { "模板库已关闭" }
        val current = frameTemplates()
        return action(current.detector, current.threshold)
    }

    private fun artwork(cardId: String): CardArtworkFeatures = artworks.getOrPut(cardId) {
        val path = directory.resolve(cardArtworkFeaturePath(cardId))
        if (Files.exists(path)) {
            CardArtworkFeatures.load(path)
        } else {
            val image = loadArtwork(cardId).toCompletableFuture().get()
                ?: throw IOException("游戏资源中没有卡牌原画：$cardId")
            val features = CardArtworkFeatures.fromImage(image)
            try {
                if (cacheCardFeatures()) features.save(path)
                features
            } catch (failure: Throwable) {
                features.close()
                throw failure
            }
        }
    }

    private fun frameTemplates(type: TemplateType = definition(ObjectTemplates.MINION_FRAMES)): Frames {
        frames[type]?.let { return it }
        val path = directory.resolve("${type.storagePath}.json")
        val document = readDocument(path)
        val regions = document.regions.map(::readRegion)
        val search = readSearch(document)
        if (type.requiresSearchRect && search.rect == null && search.binding == null)
            throw IncompleteTemplateException("请配置搜索区域")
        if (regions.any { it.threshold != regions.first().threshold })
            throw IOException("对象边框样本阈值不一致：$path")
        val cache = directory.resolve("${type.storagePath.replace("/json/", "/bin/")}.bin")
        if (Files.notExists(cache)) throw IncompleteTemplateException("缺少${type.label}边框模板：$cache")
        val projections = if (type.requiresSearchRect) regions.map {
            it.projection ?: throw IncompleteTemplateException("缺少对象尺寸锚点：$path")
        } else emptyList()
        val detector = BattlefieldDetector.loadCache(
            cache, maskRegions = structureMasks(type, regions), visualLayout = visualLayout,
        )
        return Frames(detector, regions.first().threshold, search, projections).also { frames[type] = it }
    }

    /**
     * 将截图中的结构采样区域转换为各模板内部的匹配掩码。
     */
    internal fun structureMasks(type: TemplateType, regions: List<Region>): List<List<BattlefieldDetector.MaskRegion>>? {
        if (!type.usesStructureRegions) return null
        if (type.frameShape in setOf(TargetBorderShapeEnum.MINION, TargetBorderShapeEnum.TAUNT_MINION) && regions.all { it.structureRegions.isEmpty() }
        ) return null
        return regions.map { region ->
            if (type.requiresSearchRect && region.structureRegions.isEmpty())
                return@map listOf(BattlefieldDetector.MaskRegion(0.0, 1.0, 0.0, 1.0))
            if (region.structureRegions.isEmpty()) throw IncompleteTemplateException("请配置${type.label}模板的结构采样区域")
            val rect = region.rect
            region.structureRegions.map {
                val part = ObjectFrameRecognition.maskRegion(rect.relativeRect(), it.relativeRect(), region.sourceAspect)
                BattlefieldDetector.MaskRegion(part.left, part.right, part.top, part.bottom, part.angleDegrees)
            }
        }
    }

    /**
     * 加载本次检测所需形态的模板，缺少配置时在输入前报告。
     */
    @Synchronized
    internal fun prepareObjects(shapes: Set<TargetBorderShapeEnum>) {
        check(!closed) { "模板库已关闭" }
        shapes.forEach { shape ->
            val type = shapeTemplates[shape]
                ?: throw IOException("此对象不使用边框模板：${shape.label}")
            frameTemplates(type)
        }
    }

    /**
     * 检测指定形态的对象边框，并合并不同模板命中的同一对象。
     */
    @Synchronized
    fun detectObjects(
        frame: BattlefieldDetector.ArtworkFrame,
        shapes: Set<TargetBorderShapeEnum>
    ): List<ObjectFrameDetection> {
        check(!closed) { "模板库已关闭" }
        frame.checkOpen()
        val candidates = shapes.flatMap { shape ->
            val type = shapeTemplates[shape]
                ?: throw IOException("此对象不使用边框模板：${shape.label}")
            val current = frameTemplates(type)
            val result = current.detector.detect(frame, current.threshold)
            objectResults.report(type.label, "我方命中=${result.friendly.size}，对方命中=${result.enemy.size}")
            val rows = if (shape == TargetBorderShapeEnum.SHOP_SPELL) listOf(false to result.enemy)
            else listOf(true to result.friendly, false to result.enemy)
            rows.flatMap { (friendly, found) ->
                found.map { detection ->
                    ObjectFrameDetection(
                        frame.coordinates.normalize(detection.region),
                        shape, detection.score, friendly
                    )
                }
            }
        }
        val selected = mutableListOf<ObjectFrameDetection>()
        for (candidate in candidates.sortedByDescending { it.score }) {
            val rect = candidate.rect
            if (selected.none { other ->
                    if (candidate.friendly != other.friendly) false
                    else {
                        val overlapWidth =
                            (minOf(rect.right, other.rect.right) - maxOf(rect.left, other.rect.left)).coerceAtLeast(0.0)
                        val overlapHeight =
                            (minOf(rect.bottom, other.rect.bottom) - maxOf(rect.top, other.rect.top)).coerceAtLeast(0.0)
                        val overlap = overlapWidth * overlapHeight
                        val union = (rect.right - rect.left) * (rect.bottom - rect.top) +
                                (other.rect.right - other.rect.left) * (other.rect.bottom - other.rect.top) - overlap
                        overlap / union >= 0.45
                    }
                }) selected += candidate
        }
        return selected.sortedWith(compareBy<ObjectFrameDetection> { it.friendly }.thenBy { it.rect.left })
    }

    /**
     * 从完整截图检测对象，供编辑器与截图回放使用。
     */
    fun detectObjects(image: BufferedImage, shapes: Set<TargetBorderShapeEnum>): List<ObjectFrameDetection> =
        BattlefieldDetector.prepareArtworkFrame(image).use { detectObjects(it, shapes) }

    /**
     * 使用模板 ID 在保存的搜索区域内定位对象；无命中时返回空列表。
     */
    fun detectObjectTemplate(ref: ObjectTemplateRef, image: BufferedImage): List<ObjectDetection> =
        BattlefieldDetector.prepareObjectFrame(image).use { detectObjectTemplate(ref, it) }

    fun detectObjectTemplate(ref: ObjectTemplateRef, image: FramePixels): List<ObjectDetection> =
        BattlefieldDetector.prepareObjectFrame(image).use { detectObjectTemplate(ref, it) }

    @Synchronized
    fun detectObjectTemplate(ref: ObjectTemplateRef, frame: BattlefieldDetector.ArtworkFrame): List<ObjectDetection> {
        check(!closed) { "模板库已关闭" }
        val type = definition(ref)
        val loaded = frameTemplates(type)
        val found = locateObjects(loaded.detector, frame, loaded.search, loaded.threshold, loaded.projections)
        return found.also {
            objectResults.report("${type.label}（${type.id}）", "命中对象数=${it.size}")
        }
    }

    /**
     * 使用已准备的样本定位对象，供未保存模板的预览与运行时共用。
     */
    internal fun locateObjects(
        detector: BattlefieldDetector, frame: BattlefieldDetector.ArtworkFrame, search: ObjectSearch, threshold: Double,
        projections: List<ObjectFrameRecognition.Projection>,
    ): List<ObjectDetection> {
        val width = frame.image.cols()
        val height = frame.image.rows()
        val area = searchPixels(search, width, height) ?: return emptyList()
        val locator = DesktopGameLayout.locator(width, height, visualLayout) ?: return emptyList()
        return detector.detectProjected(frame, area, locator, projections, threshold).map {
            ObjectDetection(frame.coordinates.normalize(it.region), it.score)
        }
    }

    private fun page(type: TemplateType): List<LoadedRegion> =
        pages.getOrPut(type) {
            val loaded = mutableListOf<LoadedRegion>()
            try {
                readTemplates(type).forEach { (path, region) ->
                    if (Files.notExists(path)) throw IncompleteTemplateException("缺少视觉确认模板：$path")
                    val templates = ImageTemplateMatcherOpenCV.load(path).getOrThrow()
                    val matcher = ImageTemplateMatcherOpenCV.prepare(templates, region.verificationRect).getOrThrow()
                    loaded += LoadedRegion(region, matcher)
                }
                loaded
            } catch (failure: Throwable) {
                loaded.forEach { it.matcher.close() }
                throw failure
            }
        }

    internal fun readDocument(path: Path): TemplateDocument {
        if (Files.notExists(path)) throw IncompleteTemplateException("缺少视觉确认模板说明：$path")
        val document = loadDocument<TemplateDocument>(path)
        if (document.regions.isEmpty())
            throw IncompleteTemplateException("模板必须包含非空 regions：$path")
        return document
    }

    internal fun readRegion(document: TemplateRegionDocument): Region {
        val binding = readBinding(document)
        val values = document.rect.takeIf { binding == null }
        if (binding == null && values == null) throw IncompleteTemplateException("模板缺少区域坐标")
        val rect = values?.gameRect() ?: GameRect.INVALID
        val structures = document.structureRegions.map(TemplateStructureRegion::gameRect)
        val source = document.source?.let {
            if (it.isBlank()) throw IOException("模板样本来源必须为图片路径")
            visualSourceRoot(directory).resolve(it).normalize()
        }
        val threshold = document.threshold ?: throw IncompleteTemplateException("模板缺少数值字段：threshold")
        return Region(
            rect, threshold, structures, source, binding, document.sourceAspect, document.verificationRect,
            document.sizeAnchor?.let {
                ObjectFrameRecognition.Projection(
                    it, document.sourceLayout ?: throw IncompleteTemplateException("缺少对象采样布局"),
                    document.sourceAspect ?: throw IncompleteTemplateException("缺少对象采样宽高比"),
                )
            },
        ).also(::validate)
    }

    internal fun validate(region: Region) {
        val rect = region.rect
        if (region.binding == null) validateRect(rect, region.structureRegions, region.sourceAspect)
        if (!region.threshold.isFinite() || region.threshold !in 0.0..1.0) throw IOException("匹配阈值必须在 0～1 之间")
    }

    private fun validateRect(rect: GameRect, structures: List<GameRect>, sourceAspect: Double?) {
        if (listOf(rect.left, rect.right, rect.top, rect.bottom).any { !it.isFinite() || it !in -0.5..0.5 } ||
            rect.left >= rect.right || rect.top >= rect.bottom || !rect.angleDegrees.isFinite()
        ) throw IOException("检测区域无效")
        if (structures.isEmpty()) return
        val rotated = rect.angleDegrees != 0.0 || structures.any { it.angleDegrees != 0.0 }
        val width = if (rotated) sourceAspect?.takeIf { it.isFinite() && it > 0.0 }
            ?: throw IOException("旋转结构采样区域缺少原图宽高比") else 1.0
        val coordinates = CoordinateTransform(0.0, 0.0, width, 1.0)
        val parent = coordinates.rotatedRect(rect.relativeRect())
        structures.forEach { part ->
            if (listOf(part.left, part.right, part.top, part.bottom, part.angleDegrees).any { !it.isFinite() } ||
                !parent.contains(coordinates.rotatedRect(part.relativeRect()))
            ) throw IOException("结构采样区域必须位于模板范围内且具有正宽高")
        }
    }

    private fun readBinding(document: TemplateRegionDocument): TemplateRegionBinding? = document.anchor?.let { anchor ->
        require(document.coordinateSpace == null || document.coordinateSpace == "OBJECT") { "模板资源坐标类型无效" }
        TemplateRegionBinding(anchor, document.node, document.rect?.gameRect()?.relativeRect())
    }

    internal inline fun <reified T : Any> loadDocument(path: Path): T {
        val document = mapper.readTree(path.toFile()) ?: throw IOException("模板说明为空：$path")
        if (!document.isObject) throw IOException("模板说明必须为 JSON 对象：$path")
        return mapper.treeToValue<T>(document)
    }

    private fun type(target: VisualTarget): TemplateType {
        val actionTemplate = ActionVisualEvidence.resultTemplate(target.operation)
        if (actionTemplate != null) return definition(ResultTemplates.all.single { it.id == actionTemplate })
        return definition(
            when (target.operation) {
                ConfirmationOperationEnum.ENTER_TOURNAMENT -> ResultTemplates.ENTER_CONSTRUCTED
                ConfirmationOperationEnum.ENTER_HUB -> ResultTemplates.ENTER_HUB
                ConfirmationOperationEnum.ENTER_BACON -> ResultTemplates.ENTER_BATTLEGROUNDS
                ConfirmationOperationEnum.ENTER_COLLECTION -> ResultTemplates.ENTER_COLLECTION
                ConfirmationOperationEnum.START_MATCHING -> ResultTemplates.CONSTRUCTED_MATCHING
                ConfirmationOperationEnum.START_MATCHING_BACON -> ResultTemplates.BATTLEGROUNDS_MATCHING
                ConfirmationOperationEnum.ENTER_GAME_MODE -> ResultTemplates.ENTER_OTHER_MODES
                ConfirmationOperationEnum.ENTER_ADVENTURE -> ResultTemplates.ENTER_ADVENTURE
                ConfirmationOperationEnum.ENTER_PRACTICE -> ResultTemplates.ENTER_PRACTICE
                ConfirmationOperationEnum.ENTER_PRACTICE_DECK -> ResultTemplates.ENTER_PRACTICE_DECK
                ConfirmationOperationEnum.ENTER_PRACTICE_OPPONENT -> ResultTemplates.ENTER_PRACTICE_OPPONENT
                ConfirmationOperationEnum.ENTER_DRAFT -> ResultTemplates.ENTER_ARENA
                ConfirmationOperationEnum.ENTER_TAVERN_BRAWL -> ResultTemplates.ENTER_TAVERN_BRAWL
                ConfirmationOperationEnum.ENTER_PACKOPENING -> ResultTemplates.ENTER_PACK_OPENING
                ConfirmationOperationEnum.ENTER_JOURNAL -> ResultTemplates.ENTER_JOURNAL
                ConfirmationOperationEnum.ENTER_FRIENDLY -> ResultTemplates.ENTER_FRIENDLY
                ConfirmationOperationEnum.ENTER_LETTUCE_MAP -> ResultTemplates.ENTER_MERCENARIES_MAP
                ConfirmationOperationEnum.ENTER_PVP_DUNGEON_RUN -> ResultTemplates.ENTER_PVP_DUNGEON_RUN
                ConfirmationOperationEnum.ENTER_LUCKY_DRAW -> ResultTemplates.ENTER_LUCKY_DRAW
                else -> throw IOException("此操作不支持页面模板：${target.operation}")
            }
        )
    }

    internal fun manifest(type: TemplateType): Path = directory.resolve("${type.storagePath}.json")

    @Synchronized
    fun status(type: TemplateType): ConfigurationStatus = try {
        val path = manifest(type)
        if (Files.notExists(path) || loadDocument<TemplateDocument>(path).regions.isEmpty()) {
            ConfigurationStatus(ConfigurationStateEnum.UNCONFIGURED, "未配置")
        } else {
            if (type.isObjectTemplate) frameTemplates(type) else page(type)
            ConfigurationStatus(ConfigurationStateEnum.READY, "已配置")
        }
    } catch (failure: IncompleteTemplateException) {
        ConfigurationStatus(ConfigurationStateEnum.INCOMPLETE, failure.message.orEmpty())
    } catch (failure: IOException) {
        ConfigurationStatus(ConfigurationStateEnum.INVALID, failure.message.orEmpty())
    }

    internal fun readTemplates(ref: TemplateRef) = readTemplates(definition(ref))
    internal fun prepare(ref: ResultTemplateRef) = prepare(definition(ref))
    internal fun matches(
        ref: ResultTemplateRef, frame: SharedFrame, reporter: VisualRegionReporter? = DisplayVisualRegionService.reporter,
    ) = matches(definition(ref), frame, reporter)
    internal fun matches(ref: ResultTemplateRef, image: FramePixels) = matches(definition(ref), image)
    internal fun matches(ref: ResultTemplateRef, image: BufferedImage) = matches(definition(ref), image)
    fun status(ref: TemplateRef): ConfigurationStatus = try {
        val path = directory.resolve("${ref.storagePath}.json")
        status(if (Files.exists(path)) definition(path) else TemplateType(ref, ref.id))
    } catch (failure: IOException) {
        ConfigurationStatus(ConfigurationStateEnum.INVALID, failure.message.orEmpty())
    }

    @Synchronized
    internal fun <T : TemplateRef> configured(check: String, id: String, ref: T?): T? {
        val key = check to id
        val status = ref?.let(::status)
        if (status?.state == ConfigurationStateEnum.READY) {
            unavailableTemplates.remove(key)
            return ref
        }
        val reason = status?.detail ?: "缺少模板定义"
        if (unavailableTemplates.put(key, reason) != reason) {
            log.warn(marker = actionLogMarker) { "$check 跳过模板检测：$id，$reason" }
        }
        return null
    }

    @Synchronized
    internal fun invalidate(type: TemplateType) {
        frames.remove(type)?.detector?.close()
        pages.remove(type)?.forEach { it.matcher.close() }
        frameMatches.clear()
        templateTypes.remove(type.ref)
    }

    @Synchronized
    internal fun invalidateArtwork(cardId: String) {
        artworks.remove(cardId)?.close()
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        frames.values.forEach { it.detector.close() }
        frames.clear()
        templateTypes.clear()
        artworks.values.forEach(CardArtworkFeatures::close)
        artworks.clear()
        pages.values.flatten().forEach { it.matcher.close() }
        pages.clear()
        matchedFrame = null
        frameMatches.clear()
    }

    companion object {
        internal val templateIdPattern = Regex("[a-z][a-z0-9]*(?:_[a-z0-9]+)*")
        private val templateDirectories = listOf(
            "result-templates/json/pages", "result-templates/json/matching", "result-templates/json/actions",
            "result-templates/json/emotes", "object-frames/json", "result-templates/json/status"
        )
        val shared: ConfirmationTemplates by lazy { ConfirmationTemplates() }
    }
}
