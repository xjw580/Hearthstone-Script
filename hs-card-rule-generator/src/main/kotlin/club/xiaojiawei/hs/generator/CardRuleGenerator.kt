package club.xiaojiawei.hs.generator

import club.xiaojiawei.hs.sdk.CardDefinition
import club.xiaojiawei.hs.sdk.SpellTypeEnum
import club.xiaojiawei.hs.sdk.cards.RuleSet
import club.xiaojiawei.hs.sdk.cards.TavernStartingHero
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.databind.ObjectMapper
import org.sqlite.SQLiteConfig
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import java.sql.SQLException
import kotlin.system.exitProcess

/**
 * 从只读卡牌数据库生成插件规则和识别报告
 * @author 肖嘉威
 * @date 2026/11/5 22:15
 */
class CardRuleGenerator {
    companion object {
        fun isTargetedHeroPowerStatBuff(card: CardDefinition): Boolean =
            RuleDatabase.isTargetedHeroPowerStatBuff(card)

        fun isBattlegroundsMinionBuff(card: CardDefinition): Boolean =
            RuleDatabase.isBattlegroundsMinionBuff(card)
    }

    private val json = ObjectMapper().addMixIn(CardReport::class.java, CardReportJson::class.java)

    /**
     * 判断法术描述中可能直接产生的伤害或增益，不编译类或写入文件。
     * 增益包括正数属性修正和有利关键字；不包含治疗、护甲、抽牌及召唤物的效果。
     * 条件与抉择按全部分支合并，不能据此判断当前场面是否满足施放条件。
     */
    fun classifySpell(database: Path, cardId: String): SpellTypeEnum = ruleDatabase(database).classifySpell(cardId)

    /**
     * cardIds 为空时处理随从、普通法术、酒馆法术、饰品、武器、英雄技能和地标。
     * overwrite 为 true 时替换生成文件并移除多余分组，保留目录中的其他文件。
     * 未完整识别的卡牌保留基础属性并声明 unsupported。
     */
    fun generate(
        database: Path,
        output: Path,
        packageName: String = "example.strategy.cards",
        cardIds: Set<String> = emptySet(),
        overwrite: Boolean = false,
    ): GenerationReport {
        val generated = ruleDatabase(database).generateSources(packageName, cardIds, collectCatalogueIssues = true)
        output.toAbsolutePath().parent?.let(Files::createDirectories)
        if (overwrite) Files.createDirectories(output) else Files.createDirectory(output)
        generated.sources.forEach { (name, source) -> Files.writeString(output.resolve(name), source) }
        if (overwrite) {
            Files.list(output).use { files ->
                files.filter {
                    it.fileName.toString().matches(Regex("CardRules[1-9][0-9]*\\.kt")) &&
                            it.fileName.toString() !in generated.sources
                }.forEach(Files::delete)
            }
        }
        val writer = json.writerWithDefaultPrettyPrinter()
        Files.writeString(output.resolve("report.json"), writer.writeValueAsString(generated.report) + "\n")
        Files.writeString(
            output.resolve("catalogue-issues.json"),
            writer.writeValueAsString(generated.catalogueIssues) + "\n"
        )
        return generated.report
    }

    /**
     * 在内存中生成、编译并加载规则，不写入源码、类文件或识别报告。
     * 每次调用使用独立类加载器；保留 rules 或 entryClass 即可继续使用生成的类。
     */
    fun generateInMemory(
        database: Path,
        packageName: String = "example.strategy.cards",
        cardIds: Set<String> = emptySet(),
    ): InMemoryCardRules {
        val generated = ruleDatabase(database).generateSources(packageName, cardIds, collectCatalogueIssues = false)
        val entry = InMemoryRuleCompiler.compile(generated.sources, packageName)
        val rules = entry.getMethod("getRULES").invoke(entry.getField("INSTANCE").get(null)) as RuleSet
        return InMemoryCardRules(rules, entry, entry.getField("MINIMUM_API_REVISION").getInt(null), generated.report)
    }

    /**
     * 按卡号登记规则，首次查询时从数据库构造该卡的 SDK 规则并缓存。
     * 引用卡牌只参与支持性检查，其规则在被请求时独立加载。
     */
    fun lazyRules(database: Path): RuleSet = ruleDatabase(database).lazyRules()

    /**
     * 从卡库读取酒馆英雄开局属性及技能卡号，供单人大厅初始化首轮招募。
     */
    fun tavernStartingHero(database: Path, cardId: String): TavernStartingHero? =
        ruleDatabase(database).tavernStartingHero(cardId)

    private fun ruleDatabase(database: Path) = RuleDatabase(
        open = {
            if (!Files.isRegularFile(database)) throw IOException("数据库文件不存在：$database")
            val config = SQLiteConfig().apply { setReadOnly(true) }
            val connection = JdbcRuleConnection(
                DriverManager.getConnection("jdbc:sqlite:${database.toAbsolutePath()}", config.toProperties())
            )
            try {
                CardCatalogVersion.requireCompatible(connection)
                connection
            } catch (failure: Throwable) {
                connection.close()
                throw failure
            }
        },
    )

    private abstract class CardReportJson {
        @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
        abstract val catalogueIssues: List<String>
    }
}

/**
 * 内存生成的规则、入口类、最低 API 修订号和识别报告。
 */
data class InMemoryCardRules(
    val rules: RuleSet,
    val entryClass: Class<*>,
    val minimumApiRevision: Int,
    val report: GenerationReport,
)

private val DATABASE_PATH = Path.of(System.getProperty("user.dir"), "data", RuleDatabase.DEFAULT_FILE_NAME)
private val OUTPUT_DIRECTORY = Path.of(System.getProperty("user.dir"), "hs-card-rule-generator/target/cards")
private const val PACKAGE_NAME = "example.strategy.cards"
private val CARD_IDS = emptySet<String>()

fun main() {
    try {
        val destination = OUTPUT_DIRECTORY
        val report = CardRuleGenerator().generate(DATABASE_PATH, destination, PACKAGE_NAME, CARD_IDS, overwrite = true)
        println("共 ${report.total} 张，描述已解析 ${report.parsed} 张，规则已生成 ${report.generated} 张，待生成 ${report.unsupported} 张。")
        println("输出目录：${destination.toAbsolutePath()}")
    } catch (failure: IOException) {
        System.err.println("error: " + failure.message)
        exitProcess(1)
    } catch (failure: SQLException) {
        System.err.println("读取卡牌数据库失败：${failure.message}")
        exitProcess(1)
    }
}
