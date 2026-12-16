package club.xiaojiawei.hs.app.demo

import club.xiaojiawei.hs.app.bean.GameRect
import club.xiaojiawei.hs.app.utils.BattlefieldDetector
import club.xiaojiawei.hs.app.utils.GameUtil
import org.opencv.core.*
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale

/**
 * 战场随从计数与卡牌识别示例
 * @author 肖嘉威
 * @date 2026/10/27 22:48
 */
object BattlefieldDetectionDemo {
    private val directory = Path.of("battle-demo")

    /**
     * 待识别截图目录，读取目录下的 PNG、JPG、JPEG。
     */
    private val images = directory.resolve("images")

    /**
     * 指定卡牌原画；未提供时只执行随从计数。
     */
    private val artFile = directory.resolve("target.png")

    /**
     * 用于截取随从边框的完整截图。
     */
    private val frameImage = images.resolve("battle.png")

    /**
     * 标注图输出目录。
     */
    private val output = directory.resolve("output")

    /**
     * 边框样本区域，使用 GameRect 的归一化坐标。
     */
    private val FRAME_RECTS = listOf(
        GameRect(-0.04660727, 0.04660727, -0.20092593, -0.03425926),
        GameRect(0.00685401, 0.10006854, -0.03240741, 0.13425926),
    )

    /**
     * 批量读取截图，打印计数、目标卡牌识别结果及处理耗时。
     */
    @JvmStatic
    fun main(args: Array<String>) {
        run(useOpenCl = false)
    }

    /**
     * 使用所选模板匹配后端执行检测。
     */
    internal fun run(useOpenCl: Boolean) {
        if (!Files.isDirectory(images)) {
            println("截图目录不存在：$images")
            return
        }
        val files = Files.list(images).use { paths ->
            paths.filter {
                Files.isRegularFile(it) && it.fileName.toString().substringAfterLast('.')
                    .lowercase(Locale.ROOT) in setOf("png", "jpg", "jpeg")
            }.sorted().toList()
        }
        if (files.isEmpty()) {
            println("截图目录中没有图片：$images")
            return
        }
        val artPath = artFile.takeIf(Files::isRegularFile)
        if (artPath == null) println("未提供原画，仅执行计数：$artFile")
        BattlefieldDetector.fromImages(frameImage, FRAME_RECTS, artPath, useOpenCl).use { detector ->
            Files.createDirectories(output)
            for (path in files) {
                try {
                    val image = BattlefieldDetector.readNormalized(path)
                    val marked = Mat()
                    try {
                        val targetRect = GameUtil.getMyPlayCardRect(0, 4, image.cols(), image.rows())
                        val result = detector.detect(path, targetRect)
                        val enemy = result.enemy
                        val friendly = result.friendly
                        val countMs = result.countMs
                        val card = result.card
                        val cardMs = result.cardMs
                        println("${path.fileName}：敌方=${enemy.size}，我方=${friendly.size}，计数=%.3f ms".format(countMs))
                        if (card != null) {
                            println(
                                "  指定位置目标卡牌=${if (card.matched) "确认" else "未确认"}，匹配点=${card.matches}，内点=${card.inliers}，识别=%.3f ms".format(
                                    cardMs
                                )
                            )
                        }
                        Imgproc.cvtColor(image, marked, Imgproc.COLOR_GRAY2BGR)
                        for ((detections, color) in listOf(
                            enemy to Scalar(0.0, 0.0, 255.0),
                            friendly to Scalar(0.0, 255.0, 0.0)
                        )) {
                            detections.forEachIndexed { index, detection ->
                                Imgproc.rectangle(marked, detection.rect, color, 2)
                                Imgproc.putText(
                                    marked, "${index + 1}:%.2f".format(detection.score),
                                    Point(detection.rect.x.toDouble(), detection.rect.y - 4.0),
                                    Imgproc.FONT_HERSHEY_SIMPLEX, 0.5, color, 1
                                )
                            }
                        }
                        Imgproc.rectangle(
                            marked, BattlefieldDetector.resolveRect(image, targetRect), Scalar(255.0, 200.0, 0.0), 2
                        )
                        val encoded = MatOfByte()
                        try {
                            if (!Imgcodecs.imencode(".png", marked, encoded)) throw IOException("标注图编码失败")
                            Files.write(output.resolve("${path.fileName}.png"), encoded.toArray())
                        } finally {
                            encoded.release()
                        }
                    } finally {
                        marked.release()
                        image.release()
                    }
                } catch (e: IOException) {
                    println("${path.fileName}：${e.message}")
                } catch (e: CvException) {
                    println("${path.fileName}：${e.message}")
                }
            }
        }
    }
}
