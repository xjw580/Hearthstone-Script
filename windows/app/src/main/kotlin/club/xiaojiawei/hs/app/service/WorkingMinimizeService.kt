package club.xiaojiawei.hs.app.service

import club.xiaojiawei.hs.app.enums.ConfigEnum
import club.xiaojiawei.hs.app.enums.WindowEnum
import club.xiaojiawei.hs.app.listener.WorkRuleListener
import club.xiaojiawei.hs.app.utils.ConfigUtil
import club.xiaojiawei.hs.app.utils.WindowUtil
import club.xiaojiawei.hs.common.util.isFalse
import club.xiaojiawei.hs.common.util.isTrue
import javafx.beans.value.ChangeListener

/**
 * @author 肖嘉威
 * @date 2025/4/1 15:08
 */
object WorkingMinimizeService : Service<Boolean>() {
    private val changeListener: ChangeListener<Boolean> by lazy {
        ChangeListener { _, _, working ->
            working
                .isTrue {
                    WindowUtil.hideAllStage()
                }.isFalse {
                    WindowUtil.showStage(WindowEnum.MAIN)
                }
        }
    }

    override fun execStart(): Boolean {
        WorkRuleListener.workingProperty.addListener(changeListener)
        return true
    }

    override fun execStop(): Boolean {
        WorkRuleListener.workingProperty.removeListener(changeListener)
        return true
    }

    override fun getStatus(value: Boolean?): Boolean = (value ?: ConfigUtil.getBoolean(ConfigEnum.WORKING_MINIMIZE))
}
