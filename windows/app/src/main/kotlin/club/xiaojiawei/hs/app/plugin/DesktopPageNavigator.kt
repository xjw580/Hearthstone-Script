package club.xiaojiawei.hs.app.plugin

import club.xiaojiawei.hs.app.enums.ModeEnum
import club.xiaojiawei.hs.automation.ModeNavigation
import club.xiaojiawei.hs.common.geometry.GameLayoutLocator
import club.xiaojiawei.hs.common.geometry.PixelRect
import club.xiaojiawei.hs.common.geometry.ProjectedInput
import club.xiaojiawei.hs.common.geometry.VisualLayoutEnum
import club.xiaojiawei.hs.runtime.GamePageEnum
import club.xiaojiawei.hs.runtime.GamePageNavigator
import club.xiaojiawei.hs.runtime.ActionInputRejected
import club.xiaojiawei.hs.runtime.LobbyMatching
import club.xiaojiawei.hs.runtime.PageEntryPreparation
import club.xiaojiawei.hs.runtime.visual.PageControls
import club.xiaojiawei.hs.sdk.ConfirmationOptions
import club.xiaojiawei.hs.vision.PopupButtonLocator
import java.nio.file.Files
import java.time.Duration
import club.xiaojiawei.hs.runtime.PageNavigationStep as SharedPageNavigationStep

/**
 * 桌面页面与日志场景的对应关系。
 * @author 肖嘉威
 * @date 2026/10/28 21:58
 */
enum class DesktopPageEnum(internal val shared: GamePageEnum) {
    HUB(GamePageEnum.HUB),
    TOURNAMENT(GamePageEnum.TOURNAMENT),
    BACON(GamePageEnum.BACON),
    BACON_COLLECTION(GamePageEnum.BACON_COLLECTION),
    COLLECTION(GamePageEnum.COLLECTION),
    GAME_MODE(GamePageEnum.GAME_MODE),
    ADVENTURE(GamePageEnum.ADVENTURE),
    PRACTICE(GamePageEnum.PRACTICE),
    PRACTICE_DECK(GamePageEnum.PRACTICE_DECK),
    PRACTICE_OPPONENT(GamePageEnum.PRACTICE_OPPONENT),
    DRAFT(GamePageEnum.DRAFT),
    TAVERN_BRAWL(GamePageEnum.TAVERN_BRAWL),
    PACKOPENING(GamePageEnum.PACKOPENING),
    JOURNAL(GamePageEnum.JOURNAL),
    LUCKY_DRAW(GamePageEnum.LUCKY_DRAW),
    FRIENDLY(GamePageEnum.FRIENDLY),
    LETTUCE_MAP(GamePageEnum.LETTUCE_MAP),
    PVP_DUNGEON_RUN(GamePageEnum.PVP_DUNGEON_RUN);

    val mode: ModeEnum get() = ModeEnum.valueOf(shared.mode)
    val operation: ConfirmationOperationEnum get() = shared.operation
}

/**
 * 桌面输入使用的页面导航步骤。
 * @author 肖嘉威
 * @date 2026/10/28 21:58
 */
data class PageNavigationStep(
    val source: DesktopPageEnum,
    val destination: DesktopPageEnum,
    val controls: List<PageControlRef>
)

/**
 * 将 Windows 日志、视觉确认和控件输入交给共用导航器。
 * @author 肖嘉威
 * @date 2026/10/28 21:58
 */
internal class DesktopPageNavigator(
    input: DesktopRequestInput,
    screen: () -> RequestScreen,
    visuals: VisualConfirmationFactory,
    retryInterval: Duration,
    beforeEnter: (PageEntryPreparation) -> Unit,
    performInput: (() -> Unit) -> Unit,
    defaults: (ConfirmationOperationEnum) -> ConfirmationOptions,
) {
    val navigator = GamePageNavigator(
        prepareNavigation = { route -> input.prepareNavigation(route.map { it.desktop() }) },
        navigateStep = { step, checkCancelled -> input.navigate(step.desktop(), checkCancelled) },
        screen = { screen().shared() },
        prepareVisual = { operation, checkCancelled -> visuals.prepare(VisualTarget(operation), checkCancelled) },
        retryInterval = retryInterval,
        retryDelay = { ModeNavigation.retryDelay(it, retryInterval) },
        beforeEnter = beforeEnter,
        performInput = performInput,
        defaults = defaults,
    )

    private fun SharedPageNavigationStep.desktop() = PageNavigationStep(
        DesktopPageEnum.valueOf(source.name), DesktopPageEnum.valueOf(destination.name), controls,
    )
}

internal fun ConfirmationTemplates.popupButton(control: PageControlRef, frame: SharedFrame): ProjectedInput {
    val image = frame.image
    val locator = DesktopGameLayout.locator(image.width, image.height, VisualLayoutEnum.LARGE_SCREEN)
        ?: throw ActionInputRejected("无法加载弹窗布局：${control.id}")
    return popupButton(control, locator) { area, rgb ->
        image.getRGB(area.left, area.top, area.width, area.height, rgb, 0, area.width)
    } ?: throw ActionInputRejected("当前画面未定位到弹窗按钮：${control.id}")
}

internal fun ConfirmationTemplates.popupButton(
    control: PageControlRef, locator: GameLayoutLocator, pixels: (PixelRect, IntArray) -> Unit,
): ProjectedInput? {
    if (control != LobbyMatching.ERROR_CONTROL && control != PageControls.Connection.CONFIRM_DISCONNECTED) {
        throw ActionInputRejected("未知弹窗按钮：${control.id}")
    }
    val root = if (visualLayout == VisualLayoutEnum.PHONE) ConfirmationTemplates.shared.directory else directory
    return PopupButtonLocator.locate(
        locator, "${ResultTemplates.MATCHING_ERROR.storagePath}.json", PageControls.Connection.CONFIRM_DISCONNECTED.id,
        read = { name ->
            val path = root.resolve(name).normalize()
            require(path.startsWith(root.normalize())) { "弹窗按钮素材路径无效：$name" }
            Files.readAllBytes(path)
        },
        pixels = pixels,
    )
}
