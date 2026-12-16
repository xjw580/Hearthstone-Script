package club.xiaojiawei.hs.app.config

import club.xiaojiawei.hs.host.logging.AppLogCategoryEnum
import io.github.oshai.kotlinlogging.KMarkerFactory
import io.github.oshai.kotlinlogging.KotlinLogging

/**
 * @author 肖嘉威
 * @date 2024/9/8 18:11
 */

val log = KotlinLogging.logger {}

internal val actionLogMarker = KMarkerFactory.getMarker(AppLogCategoryEnum.ACTION.name)

internal val pluginLogMarker = KMarkerFactory.getMarker(AppLogCategoryEnum.PLUGIN.name)

