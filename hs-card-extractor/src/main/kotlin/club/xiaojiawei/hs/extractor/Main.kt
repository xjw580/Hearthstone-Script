/**
 * 卡牌资料与原画提取命令入口。
 *
 * @author 肖嘉威
 * @date 2026/10/26
 */
package club.xiaojiawei.hs.extractor

import java.nio.file.Files
import java.nio.file.Path
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    if (args.isEmpty() || "--help" in args) {
        println("Usage: club.xiaojiawei.hs.extractor.MainKt --game-dir DIR --output DIR [--info] [--card CARD_ID] [--locale zhCN] [--workers N] [--queue-capacity N] [--skip-existing | --overwrite]")
        println("Default: bounded producer/consumer export of images and linked information; reuse valid outputs.")
        return
    }
    try {
        val options = mutableMapOf<String, String>()
        var overwrite = false
        var info = false
        var skipExisting = false
        var i = 0
        while (i < args.size) {
            val key = args[i++]
            if (key == "--overwrite") { overwrite = true; continue }
            if (key == "--info") { info = true; continue }
            if (key == "--skip-existing") { skipExisting = true; continue }
            require(key in setOf("--game-dir", "--output", "--card", "--locale", "--workers", "--queue-capacity")) { "Unknown option $key" }
            require(i < args.size) { "Missing value for $key" }
            options[key] = args[i++]
        }
        val game = Path.of(requireNotNull(options["--game-dir"]) { "--game-dir is required" })
        require(!(overwrite && skipExisting)) { "--skip-existing and --overwrite cannot be combined" }
        fun integerOption(key: String, fallback: Int): Int = options[key]?.let {
            it.toIntOrNull() ?: throw IllegalArgumentException("$key requires an integer")
        } ?: fallback
        val exportOptions = ExportOptions(skipExisting = !overwrite,
            consumerCount = integerOption("--workers", 2), queueCapacity = integerOption("--queue-capacity", 2))
        val output = Path.of(requireNotNull(options["--output"]) { "--output is required" }).toAbsolutePath().normalize()
        val normalizedGame = game.toAbsolutePath().normalize()
        require(!output.startsWith(normalizedGame.resolve("Data")) && !output.startsWith(normalizedGame.resolve("Hearthstone_Data")) &&
            !output.startsWith(normalizedGame.resolve("Strings"))) {
            "Output must be outside the client's resource directories"
        }
        val cardId = options["--card"]
        if (info) {
            val extractor = CardInfoExtractor(game, options["--locale"] ?: "zhCN")
            if (cardId == null) println(extractor.exportAll(output, exportOptions, ::println))
            else {
                extractor.index(::println)
                val card = requireNotNull(extractor.card(cardId)) { "No local information for card $cardId" }
                Files.createDirectories(output)
                val path = output.resolve("${CardArtExtractor.safeName(cardId)}.json")
                val written = ExportFiles.writeJson(path, card, exportOptions.skipExisting)
                if (!written) println("Skipped existing ${path.fileName}")
                println("Exported information for $cardId: $path")
            }
            return
        }
        val extractor = CardArtExtractor(game, options["--locale"] ?: "zhcn")
        if (cardId == null) {
            println(extractor.exportAll(output, exportOptions, ::println))
        } else {
            val card = extractor.exportCard(cardId, output, exportOptions, ::println)
            println("Exported $cardId information and image: ${card.imagePath ?: "image unavailable"}; directory: $output")
        }
    } catch (exc: Exception) {
        System.err.println("Error: ${exc.message}")
        exitProcess(1)
    }
}
