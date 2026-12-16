package club.xiaojiawei.hs.app.starter

import club.xiaojiawei.hs.app.status.Mode

/**
 * 关闭任务，状态重置
 * @author 肖嘉威
 * @date 2023/7/6 10:46
 */

class ClearStarter : AbstractStarter() {

    override fun execStart(task: StarterTask) {
        Mode.reset()
        task.next()
    }

}
