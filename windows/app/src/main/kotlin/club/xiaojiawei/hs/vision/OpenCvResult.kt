package club.xiaojiawei.hs.vision

import nu.pattern.OpenCV
import org.opencv.core.CvException
import java.io.IOException

/**
 * OpenCV 执行失败的结果转换
 * @author 肖嘉威
 * @date 2026/11/10 10:43
 */
internal inline fun <T> cvResult(action: () -> T): Result<T> = try {
    OpenCV.loadLocally()
    Result.success(action())
} catch (failure: IOException) {
    Result.failure(failure)
} catch (failure: CvException) {
    Result.failure(failure)
} catch (failure: UnsatisfiedLinkError) {
    Result.failure(failure)
}
