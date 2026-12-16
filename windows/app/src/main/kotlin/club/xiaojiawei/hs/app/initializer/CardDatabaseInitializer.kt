package club.xiaojiawei.hs.app.initializer

import club.xiaojiawei.hs.app.catalog.CardDatabaseService
import club.xiaojiawei.hs.app.config.log

/**
 * 启动插件所需的卡牌数据库检查。
 * @author 肖嘉威
 * @date 2026/11/18 10:20
 */
class CardDatabaseInitializer : AbstractInitializer() {
    override fun exec() {
        CardDatabaseService.catalog().whenCompleteAsync { result, failure ->
            when {
                failure != null -> log.warn(failure) { "卡牌数据库初始化失败：${failure.cause?.message ?: failure.message}" }
                result == null -> log.info { "缺少炉石安装目录，使用本地卡牌数据库" }
                result.updated -> System.gc()
            }
        }
    }
}
