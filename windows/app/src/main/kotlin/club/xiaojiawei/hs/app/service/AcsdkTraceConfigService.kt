package club.xiaojiawei.hs.app.service

import club.xiaojiawei.hs.app.injection.AcsdkTraceConfigWriter

/**
 * ACSDK Hook 运行配置服务
 * @author 肖嘉威
 * @date 2026/12/20 23:31
 */
object AcsdkTraceConfigService : Service<Boolean>() {
    override fun execStart(): Boolean {
        AcsdkTraceConfigWriter.write()
        return true
    }

    override fun execStop(): Boolean = true

    override fun execValueChanged(
        oldValue: Boolean,
        newValue: Boolean,
    ) {
        AcsdkTraceConfigWriter.write()
    }

    override fun getStatus(value: Boolean?): Boolean = true
}
