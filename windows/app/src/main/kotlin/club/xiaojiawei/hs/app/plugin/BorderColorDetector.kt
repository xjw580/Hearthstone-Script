package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.app.service.DisplayVisualRegionService
import club.xiaojiawei.hs.automation.ActionSources
import club.xiaojiawei.hs.common.geometry.PixelRect
import club.xiaojiawei.hs.common.geometry.VisualLayoutEnum
import club.xiaojiawei.hs.runtime.ConfirmationOperationEnum
import club.xiaojiawei.hs.sdk.InteractionState
import club.xiaojiawei.hs.sdk.TargetabilityEnum
import club.xiaojiawei.hs.vision.capture.FramePixels
import club.xiaojiawei.hs.vision.BorderCoverage
import java.awt.image.BufferedImage

/**
 * 在已定位对象的局部边框区域检测交互颜色
 * @author 肖嘉威
 * @date 2026/10/28 21:35
 */
object BorderColorDetector {
    fun signals(
        image: FramePixels, profile: BorderProfile, target: VisualTarget, rules: BorderRules,
    ): Set<BorderSignalEnum> {
        val type = target.operation.choiceBorder ?: return emptySet()
        val locator = DesktopGameLayout.locator(image.width, image.height, VisualLayoutEnum.LARGE_SCREEN)
            ?: return emptySet()
        val choice = locator.firstChoice(
            target.candidateCount ?: return emptySet(), target.firstModel ?: return emptySet(), target.sourceCardId,
            subOptions = target.operation == ConfirmationOperationEnum.CHOOSE_ONE_READY,
            parentBoardSlot = target.parentBoardSlot,
        ) ?: return emptySet()
        val band = rules.sampleBand(type, choice, locator.viewport.bounds) ?: return emptySet()
        return signalsAtPixels(image, band, profile.colors)
    }

    fun signalsAtPixels(
        image: FramePixels, band: PixelRect, colors: Map<BorderSignalEnum, BorderColor>,
    ): Set<BorderSignalEnum> = BorderCoverage.signals(coverage(image, band, colors), colors)

    fun coverage(
        image: FramePixels, band: PixelRect, colors: Map<BorderSignalEnum, BorderColor>,
    ): Map<BorderSignalEnum, Double> = image.retain().use { held ->
        val pixels = listOf(band)
        val bytes = held.buffer()
        val coverage = measure(held.width, held.height, pixels, colors) { x, y ->
            bytes.getInt(y * held.rowPitch + x * 4)
        }
        DisplayVisualRegionService.reporter?.replace(held.width, held.height, pixels)
        coverage
    }

    fun coverage(
        image: BufferedImage,
        regions: List<PixelRect>,
        colors: Map<BorderSignalEnum, BorderColor>,
    ): Map<BorderSignalEnum, Double> = measure(image.width, image.height, regions, colors, image::getRGB)

    private fun measure(
        imageWidth: Int, imageHeight: Int, regions: List<PixelRect>,
        colors: Map<BorderSignalEnum, BorderColor>, pixel: (Int, Int) -> Int,
    ): Map<BorderSignalEnum, Double> {
        val imageBounds = PixelRect(0, 0, imageWidth, imageHeight)
        regions.forEach {
            require(imageBounds.contains(it)) { "边框采样区域超出画面或没有有效像素" }
        }
        return BorderCoverage.measure(regions, colors, pixel)
    }

    fun source(signals: Set<BorderSignalEnum>, profile: BorderProfile): InteractionState = ActionSources.readiness(
        BorderSignalEnum.READY in signals, BorderSignalEnum.CONDITION in signals, BorderSignalEnum.CONDITION in profile.colors,
    )

    fun target(signals: Set<BorderSignalEnum>): TargetabilityEnum =
        ActionSources.targetability(BorderSignalEnum.ALLOWED in signals, BorderSignalEnum.FORBIDDEN in signals)
}
