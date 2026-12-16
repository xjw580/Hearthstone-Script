package club.xiaojiawei.hs.app.utils

import club.xiaojiawei.hs.api.EntitySnapshot
import club.xiaojiawei.hs.api.GameSnapshot
import java.util.Locale

/** Read-only field queries. Inspecting a card never invokes a plugin or a game operation. */
object GameSnapshotInspector {
    fun fields(entity: EntitySnapshot): Map<String, String> = linkedMapOf(
        "id" to entity.id.toString(),
        "cardId" to (entity.cardId.takeIf { it.isNotBlank() } ?: "未知"),
        "name" to entity.name,
    ) + entity.tags.toSortedMap()

    fun entity(snapshot: GameSnapshot?, expression: String): EntitySnapshot? =
        expression.trim().substringBefore('.').toIntOrNull()?.let { snapshot?.entities?.get(it) }

    fun query(snapshot: GameSnapshot?, expression: String): String {
        if (snapshot == null) return "暂无日志观测"
        val entity = entity(snapshot, expression) ?: return "没有此实体"
        val field = expression.trim().substringAfter('.', "")
        val values = fields(entity)
        if (field.isEmpty()) return "${entity.id} · ${entity.name} · ${values.getValue("cardId") }"
        return values[field] ?: values.entries.singleOrNull { it.key.equals(field, ignoreCase = true) }?.value ?: "未观测到此字段"
    }

    fun details(entity: EntitySnapshot?, filter: String): String {
        entity ?: return "输入实体 ID 查看原始字段；例如 39 或 39.COST。"
        val text = filter.lowercase(Locale.ROOT)
        return fields(entity).entries.filter { it.key.lowercase(Locale.ROOT).contains(text) || it.value.lowercase(Locale.ROOT).contains(text) }
            .joinToString("\n") { "${it.key}: ${it.value}" }
    }
}
