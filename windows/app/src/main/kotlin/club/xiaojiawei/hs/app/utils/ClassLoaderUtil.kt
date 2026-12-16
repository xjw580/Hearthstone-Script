package club.xiaojiawei.hs.app.utils

import java.io.File
import java.net.URL
import java.net.URLClassLoader


/**
 * @author 肖嘉威
 * @date 2024/9/6 22:08
 */
object ClassLoaderUtil {

    fun getClassLoader(
        path: File,
        parent: ClassLoader = Thread.currentThread().contextClassLoader,
    ): Result<MutableList<ClassLoader?>> {
        val classLoaderList: MutableList<ClassLoader?> = ArrayList<ClassLoader?>()
        return if (path.exists()) {
            // 兼容平铺 JAR，并扫描一级插件目录，不递归加载更深层的依赖或备份目录。
            val files = path.listFiles()?.sortedBy { it.name }?.flatMap {
                if (it.isDirectory) it.listFiles()?.sortedBy { child -> child.name }.orEmpty() else listOf(it)
            }
            if (files != null) {
                for (file in files) {
                    if (file.isFile && file.extension.equals("jar", ignoreCase = true)) {
                        classLoaderList.add(
                            URLClassLoader(
                                arrayOf<URL>(file.toURI().toURL()),
                                parent
                            )
                        )
                    }
                }
            }
            Result.success(classLoaderList)
        } else {
            Result.failure(Throwable("目录不存在"))
        }
    }

}
