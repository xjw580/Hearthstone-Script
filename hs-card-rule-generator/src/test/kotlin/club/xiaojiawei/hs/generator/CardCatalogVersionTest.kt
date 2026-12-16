package club.xiaojiawei.hs.generator

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.io.IOException
import java.sql.DriverManager

/**
 * 通过 SQLite 校验双端共用的卡库版本读取。
 * @author 肖嘉威
 * @date 2026/12/11 20:00
 */
class CardCatalogVersionTest {
    @Test
    fun acceptsCurrentStructureAndReadsFullClientVersion() = withDatabase(
        "CREATE TABLE card_catalog_version (database_version INTEGER, client_version TEXT)",
        "INSERT INTO card_catalog_version VALUES (${CardCatalogVersion.DATABASE_VERSION}, '37.2.2.258741')",
    ) { connection ->
        assertEquals("37.2.2.258741", CardCatalogVersion.requireCompatible(connection).clientVersion)
    }

    @Test
    fun rejectsOlderAndNewerStructureVersions() {
        val current = CardCatalogVersion.DATABASE_VERSION
        for (version in listOf(current - 1, current + 1)) {
            assertIncompatible(
                "CREATE TABLE card_catalog_version (database_version INTEGER, client_version TEXT)",
                "INSERT INTO card_catalog_version VALUES ($version, '37.2.2.258741')",
            )
        }
    }

    @Test
    fun rejectsMissingTableOrMissingVersionColumn() {
        assertIncompatible()
        assertIncompatible("CREATE TABLE card_catalog_version (client_version TEXT)")
        assertIncompatible("CREATE TABLE card_catalog_version (database_version INTEGER)")
    }

    @Test
    fun rejectsEmptyDuplicateNullOrNonIntegerStructureRows() {
        val schema = "CREATE TABLE card_catalog_version (database_version, client_version TEXT)"
        val current = CardCatalogVersion.DATABASE_VERSION
        val valid = "INSERT INTO card_catalog_version VALUES ($current, '37.2.2.258741')"
        assertIncompatible(schema)
        assertIncompatible(schema, valid, valid)
        assertIncompatible(schema, "INSERT INTO card_catalog_version VALUES (NULL, '37.2.2.258741')")
        assertIncompatible(schema, "INSERT INTO card_catalog_version VALUES ('$current', '37.2.2.258741')")
    }

    @Test
    fun keepsClientVersionValiditySeparateFromStructureValidation() = withDatabase(
        "CREATE TABLE card_catalog_version (database_version INTEGER, client_version TEXT)",
        "INSERT INTO card_catalog_version VALUES (${CardCatalogVersion.DATABASE_VERSION}, NULL)",
    ) { connection ->
        assertNull(CardCatalogVersion.requireCompatible(connection).clientVersion)
    }

    private fun assertIncompatible(vararg sql: String) = withDatabase(*sql) { connection ->
        assertNull(CardCatalogVersion.read(connection))
        assertThrows(IOException::class.java) { CardCatalogVersion.requireCompatible(connection) }
        Unit
    }

    private fun withDatabase(vararg sql: String, test: (JdbcRuleConnection) -> Unit) {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { connection ->
            connection.createStatement().use { statement -> sql.forEach { statement.execute(it) } }
            test(JdbcRuleConnection(connection))
        }
    }
}
