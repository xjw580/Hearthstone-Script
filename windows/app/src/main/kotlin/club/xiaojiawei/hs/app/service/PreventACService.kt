package club.xiaojiawei.hs.app.service

import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.utils.ConfigExUtil
import club.xiaojiawei.hs.app.utils.ConfigUtil

/**
 * @author 肖嘉威
 * @date 2025/4/2 23:12
 */
object PreventACService : Service<Boolean>() {
    override fun execStart(): Boolean = true

    override fun execStop(): Boolean = true

    override fun execValueChanged(
        oldValue: Boolean,
        newValue: Boolean,
    ) {
        ConfigExUtil.storePreventAntiCheat(newValue)
    }

    override fun getStatus(value: Boolean?): Boolean = (value ?: ConfigUtil.getBoolean(ConfigEnum.PREVENT_AC))
}
