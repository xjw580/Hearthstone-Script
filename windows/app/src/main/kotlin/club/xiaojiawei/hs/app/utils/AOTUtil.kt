package club.xiaojiawei.hs.app.utils

import club.xiaojiawei.hs.app.MainApplication
import club.xiaojiawei.hs.app.consts.AOT_BATCH_NAME
import club.xiaojiawei.hs.app.consts.AOT_DIR
import club.xiaojiawei.hs.app.consts.AOT_PATH
import club.xiaojiawei.hs.app.consts.BuildInfo
import club.xiaojiawei.hs.app.consts.PROGRAM_NAME
import club.xiaojiawei.hs.app.enums.WindowEnum
import javafx.stage.Stage
import java.io.File
import kotlin.io.path.Path
import kotlin.io.path.exists

/**
 * @author 肖嘉威
 * @date 2025/11/25 9:29
 */
object AOTUtil {

    fun buildAOTAlert(successCallback: () -> Unit = {}): Result<Stage> {
        val aotBatch = Path(AOT_BATCH_NAME)
        return if (aotBatch.exists()) {
            Result.success(
                WindowUtil.createAlert(
                    "AOT缓存检测",
                    "是否创建AOT缓存，用于提高软件启动速度",
                    {
                        File(AOT_PATH).run {
                            FileUtil.deleteFile(this)
                            mkdirs()
                        }
                        val javaExecutable = File(System.getProperty("java.home"), "bin/java.exe").absolutePath
                        val startCMD =
                            "$aotBatch \"${SystemUtil.getCurrentJarFile().name}\" \"${AOT_DIR}\\${PROGRAM_NAME}_${BuildInfo.VERSION}\" \"${MainApplication::class.java.packageName}.MainKt\" \"$javaExecutable\""
                        CMDUtil.directExec(
                            "cmd", "/c", "start", "\"AOTWindow\"", "cmd.exe", "/k", startCMD
                        ).waitFor()
                        successCallback()
                    },
                    {},
                    WindowEnum.MAIN,
                    "是",
                    "否"
                )
            )
        } else {
            Result.failure(Exception("$aotBatch 不存在"))
        }
    }
}