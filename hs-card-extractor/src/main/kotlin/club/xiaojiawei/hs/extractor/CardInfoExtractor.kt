/**
 * 从炉石客户端本地数据库提取卡牌资料及多语言文本。
 *
 * @author 肖嘉威
 * @date 2026/10/26
 */
package club.xiaojiawei.hs.extractor

import club.xiaojiawei.hs.extractor.unity.SerializedAsset
import club.xiaojiawei.hs.extractor.unity.UnityBundle
import club.xiaojiawei.hs.extractor.unity.asFields
import club.xiaojiawei.hs.extractor.unity.number
import club.xiaojiawei.hs.extractor.unity.text
import com.fasterxml.jackson.annotation.JsonIgnore
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import kotlin.collections.get
import kotlin.collections.iterator

data class CardRaceInfo(val id: Int, val race: String?, val name: String?)

/** 客户端静态卡牌定义；原样保留文本标记及动态占位符。 */
data class CardInfo(
    val cardId: String, val dbfId: Int, val locale: String,
    val name: String, val text: String, val flavorText: String, val artist: String,
    val cost: Int?, val attack: Int?, val health: Int?, val durability: Int?,
    val cardClassId: Int?, val cardClass: String?, val cardClassName: String?,
    val cardTypeId: Int?, val cardType: String?, val cardTypeName: String?,
    val rarityId: Int?, val rarity: String?, val rarityName: String?,
    /**
     * 客户端离线默认系列，取 CARD_SET_TIMING 中首条关联，不判定服务器事件状态。
     */
    val cardSetId: Int?, val collectible: Boolean, val races: List<CardRaceInfo>,
    val tags: Map<Int, Int>, val referenceTags: Set<Int>, val keywordTags: Set<Int>,
    val imagePath: String? = null,
    @get:JsonIgnore val relatedCardDbfIds: Set<Int> = emptySet(),
)

data class CardInfoIndex(val locale: String, val cards: Map<String, CardInfo>, val byDbfId: Map<Int, CardInfo>)
data class CardInfoExportReport(
    val cardCount: Int, val collectibleCount: Int, val locale: String, val outputDirectory: String,
    val cardsWithImages: Int = 0, val cardsWithoutImages: Int = cardCount,
    val writtenFiles: Int = 0, val skippedFiles: Int = 0
)

/** 仅读取 dbf.unity3d 及本地界面文本，不建立体积更大的原画索引。 */
class CardInfoExtractor(gameDirectory: Path, locale: String = "zhCN") {
    private val game = gameDirectory.toAbsolutePath().normalize()
    private val selectedLocale = DBF_LOCALES.firstOrNull { it.equals(locale, ignoreCase = true) }
        ?: throw IllegalArgumentException("Unsupported DBF locale $locale; expected ${DBF_LOCALES.joinToString()}")
    private val localeIndex = DBF_LOCALES.indexOf(selectedLocale)
    @Volatile private var cachedIndex: CardInfoIndex? = null

    @Synchronized
    fun index(progress: (String) -> Unit = {}): CardInfoIndex {
        cachedIndex?.let { return it }
        val path = game.resolve("Data/Win/dbf.unity3d")
        require(Files.isRegularFile(path)) { "Card database bundle does not exist: $path" }
        val bundle = UnityBundle.load(path)
        val wanted = setOf("CARD", "CARD_TAG", "CARD_RACE", "CARD_SET_TIMING")
        val tables = mutableMapOf<String, SerializedAsset.AssetObject>()
        for (asset in bundle.assets) for (obj in asset.objects.values) if (obj.classId == 114) {
            val name = obj.fields(setOf("m_Name"))["m_Name"] as? String ?: continue
            if (name in wanted || name == "RELATED_CARDS") {
                require(tables.put(name, obj) == null) { "Duplicate DBF table $name" }
            }
        }
        require(tables.keys.containsAll(wanted)) { "Missing DBF tables: ${wanted - tables.keys}" }
        data class TagData(val values: MutableMap<Int, Int> = linkedMapOf(),
                           val references: MutableSet<Int> = linkedSetOf(),
                           val keywords: MutableSet<Int> = linkedSetOf())
        val tagsByCard = mutableMapOf<Int, TagData>()
        val tagCount = tables.getValue("CARD_TAG").records { row ->
            val tags = tagsByCard.getOrPut(row.number("m_cardId").toInt()) { TagData() }
            val tag = row.number("m_tagId").toInt()
            val value = row.number("m_tagValue").toInt()
            val previous = tags.values.put(tag, value)
            require(previous == null || previous == value) { "Conflicting duplicate DBF tag $tag" }
            if (row.number("m_isReferenceTag") != 0L) tags.references.add(tag)
            if (row.number("m_isPowerKeywordTag") != 0L) tags.keywords.add(tag)
        }
        progress("Read $tagCount card tags")
        val raceFlags = linkedMapOf<Int, Int>()
        tables.getValue("CARD_RACE").records { row ->
            raceFlags[row.number("m_ID").toInt()] = row.number("m_isRaceTagId").toInt()
        }
        val cardSets = mutableMapOf<Int, Int>()
        tables.getValue("CARD_SET_TIMING").records { row ->
            cardSets.putIfAbsent(row.number("m_cardId").toInt(), row.number("m_cardSetId").toInt())
        }
        val relatedCards = mutableMapOf<Int, MutableSet<Int>>()
        tables["RELATED_CARDS"]?.records { row ->
            relatedCards.getOrPut(row.number("m_cardId").toInt()) { linkedSetOf() }
                .add(row.number("m_relatedCardDatabaseId").toInt())
        }
        val labels = loadLabels()
        fun label(prefix: String, symbol: String?): String? = symbol?.let { labels[prefix + it] ?: it }
        val cards = linkedMapOf<String, CardInfo>()
        val byDbfId = linkedMapOf<Int, CardInfo>()
        val count = tables.getValue("CARD").records { row ->
            val id = row.text("m_noteMiniGuid")
            val dbfId = row.number("m_ID").toInt()
            require(id.isNotEmpty()) { "Empty card ID for DBF $dbfId" }
            val data = tagsByCard[dbfId] ?: TagData()
            val tags = data.values.toMap()
            fun number(tag: Int): Int? = tags[tag]?.takeUnless { tag in data.references }
            val raceIds = linkedSetOf<Int>()
            number(200)?.takeIf { it != 0 }?.let(raceIds::add)
            for ((race, flag) in raceFlags) if (race != 0 && flag != 0 && number(flag) == 1) raceIds.add(race)
            val cardClass = CLASS_NAMES[number(199)]
            val type = TYPE_NAMES[number(202)]
            val rarity = RARITY_NAMES[number(203)]
            fun printedNumber(tag: Int, hasDefault: Boolean): Int? =
                number(tag) ?: if (hasDefault && tag !in tags) 0 else null

            val info = CardInfo(
                id, dbfId, selectedLocale, localized(row["m_name"]), localized(row["m_textInHand"]),
                localized(row["m_flavorText"]), row.text("m_artistName"),
                printedNumber(48, type in setOf("MINION", "WEAPON", "SPELL", "HERO_POWER")),
                printedNumber(47, type in setOf("MINION", "WEAPON")), number(45), number(187),
                number(199), cardClass, label("GLOBAL_CLASS_", cardClass),
                number(202), type, label("GLOBAL_CARDTYPE_", TYPE_LABEL_KEYS[type] ?: type),
                number(203), rarity, label("GLOBAL_RARITY_", rarity),
                cardSets[dbfId], number(321) == 1,
                raceIds.map { race -> CardRaceInfo(race, RACE_NAMES[race],
                    label("GLOBAL_RACE_", if (race == 20) "PET" else RACE_NAMES[race])) },
                tags, data.references.toSet(), data.keywords.toSet(), relatedCardDbfIds = relatedCards[dbfId].orEmpty()
            )
            require(cards.put(id, info) == null) { "Duplicate card ID $id" }
            require(byDbfId.put(dbfId, info) == null) { "Duplicate DBF ID $dbfId" }
        }
        progress("Read $count cards ($selectedLocale)")
        return CardInfoIndex(selectedLocale, cards.toMap(), byDbfId.toMap()).also { cachedIndex = it }
    }

    fun card(cardId: String): CardInfo? = index().cards[cardId]
    fun card(dbfId: Int): CardInfo? = index().byDbfId[dbfId]

    fun exportAll(outputDirectory: Path, progress: (String) -> Unit = {}): CardInfoExportReport =
        exportAll(outputDirectory, ExportOptions(), progress)

    fun exportAll(outputDirectory: Path, options: ExportOptions, progress: (String) -> Unit = {}): CardInfoExportReport =
        exportLinked(outputDirectory, emptyMap(), options, progress)

    internal fun exportLinked(outputDirectory: Path, imagePaths: Map<String, String>, options: ExportOptions,
                              progress: (String) -> Unit = {}): CardInfoExportReport {
        val output = validateOutput(outputDirectory)
        val index = index(progress)
        Files.createDirectories(output)
        val cards = index.cards.toSortedMap().values.map { card ->
            val imagePath = imagePaths[card.cardId]
            if (imagePath != null) {
                val relative = Path.of(imagePath)
                require(!relative.isAbsolute && output.resolve(relative).normalize().startsWith(output) &&
                    Files.isRegularFile(output.resolve(relative))) { "Missing or invalid exported image $imagePath" }
            }
            if (card.imagePath == imagePath) card else card.copy(imagePath = imagePath)
        }
        val withImages = cards.count { it.imagePath != null }
        val fingerprint = CardArtExtractor.digest(buildString {
            appendLine("card-information-schema-2:$selectedLocale")
            appendLine(ExportFiles.sourceStamp(game.resolve("Data/Win/dbf.unity3d")))
            appendLine(ExportFiles.sourceStamp(game.resolve("Strings/$selectedLocale/GLOBAL.txt")))
            for (card in cards) appendLine("${card.cardId}:${card.cardSetId}:${card.imagePath.orEmpty()}")
        })
        val cache = InformationExportCache(output, fingerprint)
        var written = 0
        var skipped = 0
        if (options.skipExisting && cache.reusable("cards-info.json")) {
            skipped++
            progress("Skipped existing cards-info.json")
        } else {
            ExportFiles.writeJson(output.resolve("cards-info.json"), mapOf("schemaVersion" to 2,
                "locale" to selectedLocale, "cardCount" to cards.size, "cardsWithImages" to withImages,
                "cardsWithoutImages" to cards.size - withImages, "cards" to cards), skipExisting = false)
            written++
        }
        cache.record("cards-info.json")
        if (options.skipExisting && cache.reusable("cards-info.csv")) {
            skipped++
            progress("Skipped existing cards-info.csv")
        } else {
            val csvTemporary = output.resolve("cards-info.csv.tmp")
            Files.newBufferedWriter(csvTemporary, UTF_8).use { writer ->
                writer.write("\uFEFF")
                writer.appendLine("cardId,dbfId,name,text,cost,attack,health,durability,cardClass,cardType,rarity,cardSetId,races,collectible,artist,flavorText,imagePath")
                for (card in cards) {
                    val values = listOf(card.cardId, card.dbfId, card.name, card.text, card.cost, card.attack,
                        card.health, card.durability, card.cardClassName, card.cardTypeName, card.rarityName,
                        card.cardSetId, card.races.joinToString("/") { it.name ?: it.id.toString() },
                        card.collectible, card.artist, card.flavorText, card.imagePath)
                    writer.appendLine(values.joinToString(",") { "\"${it?.toString().orEmpty().replace("\"", "\"\"")}\"" })
                }
            }
            Files.move(csvTemporary, output.resolve("cards-info.csv"), REPLACE_EXISTING)
            written++
        }
        cache.record("cards-info.csv")
        cache.save()
        return CardInfoExportReport(cards.size, cards.count { it.collectible }, selectedLocale, output.toString(),
            withImages, cards.size - withImages, written, skipped)
    }

    private fun validateOutput(path: Path): Path = path.toAbsolutePath().normalize().also { output ->
        require(!output.startsWith(game.resolve("Data")) && !output.startsWith(game.resolve("Hearthstone_Data")) &&
            !output.startsWith(game.resolve("Strings"))) { "Output must be outside the client's resource directories" }
    }

    private fun localized(value: Any?): String {
        val values = value.asFields()["m_locValues"] as? List<*> ?: error("Missing DBF localized values")
        require(localeIndex < values.size) { "DBF string is missing locale $selectedLocale" }
        return values[localeIndex] as? String ?: error("Invalid DBF localized string")
    }

    private fun loadLabels(): Map<String, String> {
        val path = game.resolve("Strings/$selectedLocale/GLOBAL.txt")
        if (!Files.isRegularFile(path)) return emptyMap()
        return Files.readAllLines(path, UTF_8).mapNotNull { line ->
            val columns = line.split('\t', limit = 3)
            if (columns.size >= 2) columns[0].removePrefix("\uFEFF") to columns[1] else null
        }.toMap()
    }

    companion object {
        // DbfLocValue 数组顺序与 Locale 枚举的数值顺序不同。
        private val DBF_LOCALES = listOf("enUS", "deDE", "esES", "esMX", "frFR", "itIT", "jaJP",
            "koKR", "plPL", "ptBR", "ruRU", "thTH", "zhCN", "zhTW")
        private val CLASS_NAMES = mapOf(0 to "INVALID", 1 to "DEATHKNIGHT", 2 to "DRUID", 3 to "HUNTER",
            4 to "MAGE", 5 to "PALADIN", 6 to "PRIEST", 7 to "ROGUE", 8 to "SHAMAN", 9 to "WARLOCK",
            10 to "WARRIOR", 11 to "DREAM", 12 to "NEUTRAL", 13 to "WHIZBANG", 14 to "DEMONHUNTER")
        private val TYPE_NAMES = mapOf(0 to "INVALID", 1 to "GAME", 2 to "PLAYER", 3 to "HERO", 4 to "MINION",
            5 to "SPELL", 6 to "ENCHANTMENT", 7 to "WEAPON", 8 to "ITEM", 9 to "TOKEN", 10 to "HERO_POWER",
            11 to "BLANK", 12 to "GAME_MODE_BUTTON", 22 to "MOVE_MINION_HOVER_TARGET", 23 to "LETTUCE_ABILITY",
            24 to "BATTLEGROUND_HERO_BUDDY", 39 to "LOCATION", 40 to "BATTLEGROUND_QUEST_REWARD",
            42 to "BATTLEGROUND_SPELL", 43 to "BATTLEGROUND_ANOMALY", 44 to "BATTLEGROUND_TRINKET", 45 to "PET")
        private val TYPE_LABEL_KEYS = mapOf("HERO_POWER" to "HEROPOWER", "BATTLEGROUND_HERO_BUDDY" to "BACONHEROBUDDY",
            "BATTLEGROUND_QUEST_REWARD" to "BACONQUESTREWARD", "BATTLEGROUND_ANOMALY" to "ANOMALY", "BATTLEGROUND_TRINKET" to "TRINKET")
        private val RARITY_NAMES = mapOf(0 to "INVALID", 1 to "COMMON", 2 to "FREE", 3 to "RARE", 4 to "EPIC", 5 to "LEGENDARY")
        private val RACE_NAMES = mapOf(1 to "BLOODELF", 2 to "DRAENEI", 3 to "DWARF", 4 to "GNOME", 5 to "GOBLIN",
            6 to "HUMAN", 7 to "NIGHTELF", 8 to "ORC", 9 to "TAUREN", 10 to "TROLL", 11 to "UNDEAD",
            12 to "WORGEN", 13 to "GOBLIN2", 14 to "MURLOC", 15 to "DEMON", 16 to "SCOURGE", 17 to "MECHANICAL",
            18 to "ELEMENTAL", 19 to "OGRE", 20 to "BEAST", 21 to "TOTEM", 22 to "NERUBIAN", 23 to "PIRATE",
            24 to "DRAGON", 25 to "BLANK", 26 to "ALL", 38 to "EGG", 43 to "QUILBOAR", 80 to "CENTAUR",
            81 to "FURBOLG", 83 to "HIGHELF", 84 to "TREANT", 85 to "OWLKIN", 88 to "HALFORC", 89 to "LOCK",
            92 to "NAGA", 93 to "OLDGOD", 94 to "PANDAREN", 95 to "GRONN", 96 to "CELESTIAL", 97 to "GNOLL",
            98 to "GOLEM", 99 to "HARPY", 100 to "VULPERA", 126 to "ABERRATION")
    }
}
