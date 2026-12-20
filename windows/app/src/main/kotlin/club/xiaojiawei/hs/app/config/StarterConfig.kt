package club.xiaojiawei.hs.app.config

import club.xiaojiawei.hs.app.builder.buildStarter
import club.xiaojiawei.hs.app.starter.AbstractStarter

/**
 * Starter的责任链配置
 * @author 肖嘉威
 * @date 2023/7/5 14:48
 */
object StarterConfig {

    val starter: AbstractStarter = buildStarter {
        registerTask()
        clear()
        prepare()
        platform()
        injectPlatform()
        loginPlatform()
        game()
        injectGame()
        injectedAfter()
        logListener()
        exceptionListen()
    }

}
