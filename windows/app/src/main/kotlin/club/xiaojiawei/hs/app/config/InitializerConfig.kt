package club.xiaojiawei.hs.app.config

import club.xiaojiawei.hs.app.initializer.AbstractInitializer
import club.xiaojiawei.hs.app.initializer.BaseInitializer
import club.xiaojiawei.hs.app.initializer.CardDatabaseInitializer
import club.xiaojiawei.hs.app.initializer.DriverInitializer
import club.xiaojiawei.hs.app.initializer.GameLogInitializer
import club.xiaojiawei.hs.app.initializer.GamePathInitializer
import club.xiaojiawei.hs.app.initializer.PluginInitializer
import club.xiaojiawei.hs.app.initializer.ServiceInitializer
import club.xiaojiawei.hs.app.status.ScriptStatus

/**
 * Starter的责任链配置
 * @author 肖嘉威
 * @date 2023/7/5 14:48
 */
object InitializerConfig {

    val initializer: AbstractInitializer = BaseInitializer()

    init {
        initializer
            .setNextInitializer(GamePathInitializer())
            .let { if (ScriptStatus.aotMode) it else it.setNextInitializer(CardDatabaseInitializer()) }
            .setNextInitializer(GameLogInitializer())
            .setNextInitializer(PluginInitializer())
            .setNextInitializer(DriverInitializer())
            .setNextInitializer(ServiceInitializer())
    }

}
