package club.xiaojiawei.hs.app.interfaces

import club.xiaojiawei.hs.runtime.PageEntryPreparation
import club.xiaojiawei.hs.app.plugin.RequestScreen
import club.xiaojiawei.hs.app.service.AutomationTask

/**
 * @author 肖嘉威
 * @date 2024/9/7 13:50
 */

interface ModeStrategy<T> {

    fun wantEnter(task: AutomationTask)

    fun afterLeave() {}

    fun entering(state: RequestScreen, t: T? = null)

    fun beforeEnter(preparation: PageEntryPreparation) {
        preparation.awaitConfirmation()
    }

}
