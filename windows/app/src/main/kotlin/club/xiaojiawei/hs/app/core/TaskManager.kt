package club.xiaojiawei.hs.app.core

import club.xiaojiawei.hs.app.config.log
import club.xiaojiawei.hs.app.interfaces.closer.Closable

/**
 * @author 肖嘉威
 * @date 2024/10/18 22:23
 */
object TaskManager {

    private val taskList: MutableSet<Closable> = mutableSetOf()

    @Synchronized
    fun addTask(task: Closable) {
        taskList.add(task)
    }

    @Synchronized
    fun removeTask(task: Closable) {
        taskList.remove(task)
    }

    fun closeAllTasks() {
        val tasks = synchronized(this) { taskList.toList() }
        tasks.forEach {
            try {
                it.stopAll()
            } catch (failure: Exception) {
                log.warn(failure) { "结束任务失败：${it.javaClass.simpleName}" }
            }
        }
    }

}
