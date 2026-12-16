package club.xiaojiawei.hs.runtime.loader

import club.xiaojiawei.hs.sdk.ApiVersion

/**
 * 插件列表中 SDK 版本的显示状态。
 * @author 肖嘉威
 * @date 2026/11/30 00:09
 */
enum class PluginSdkStatusEnum {
    UNKNOWN, ERROR, WARNING, SUCCESS;

    companion object {
        fun of(api: ApiVersion?): PluginSdkStatusEnum = when {
            api == null -> UNKNOWN
            api.major < ApiVersion.CURRENT.major -> ERROR
            api.major == ApiVersion.CURRENT.major && api.revision < ApiVersion.BASELINE_API_REVISION -> ERROR
            api.major == ApiVersion.CURRENT.major && api.revision < ApiVersion.CURRENT.revision -> WARNING
            else -> SUCCESS
        }
    }
}
