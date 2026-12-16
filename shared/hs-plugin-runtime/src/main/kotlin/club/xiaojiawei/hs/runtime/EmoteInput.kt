package club.xiaojiawei.hs.runtime

import club.xiaojiawei.hs.api.EmoteEnum
import club.xiaojiawei.hs.runtime.visual.PageControls

/**
 * 表情菜单的入口和各表情控件。
 * @author 肖嘉威
 * @date 2026/11/26 16:07
 */
object EmoteInput {
    const val RESULT_TEMPLATE = "send_emote_bubble"

    fun controls(emote: EmoteEnum): List<PageControlRef> = listOf(
        EntityAnchors.myHero,
        when (emote) {
            EmoteEnum.THANKS -> PageControls.Emote.THANKS
            EmoteEnum.PRAISE -> PageControls.Emote.PRAISE
            EmoteEnum.GREET -> PageControls.Emote.GREET
            EmoteEnum.THREATEN -> PageControls.Emote.THREATEN
            EmoteEnum.ERROR -> PageControls.Emote.ERROR
            EmoteEnum.WONDER -> PageControls.Emote.WONDER
        },
    )
}
