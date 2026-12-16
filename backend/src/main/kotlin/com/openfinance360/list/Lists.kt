package com.openfinance360.list

import com.openfinance360.common.BadRequestException
import com.openfinance360.common.NotFoundException
import com.openfinance360.common.args
import com.openfinance360.common.longOrNull
import com.openfinance360.security.Ws
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.ObjectMapper

val LIST_TYPES = listOf("ACCOUNT_TYPE", "ASSET_CLASS", "OPERATION_TYPE", "FAMILY", "TAG_DIMENSION", "TAG", "EXPENSE_FAMILY")

data class ListValue(
    val listValueId: Long,
    val listType: String,
    val code: String,
    val sortOrder: Int,
    val system: Boolean,
    val active: Boolean,
    val attributes: Map<String, Any?>,
    /** locale -> label */
    val labels: Map<String, String>,
    /** TAG values: the dimension (TAG_DIMENSION value) they belong to. */
    val parentId: Long? = null,
)

data class ListValueRequest(
    @field:NotBlank @field:Pattern(regexp = "[A-Z0-9_]{1,60}") val code: String,
    val sortOrder: Int = 0,
    val active: Boolean = true,
    val attributes: Map<String, Any?> = emptyMap(),
    val labels: Map<String, String> = emptyMap(),
    /** Required for TAG values: their dimension. Cannot change afterwards. */
    val parentId: Long? = null,
)

data class Currency(val currencyId: Long, val code: String, val symbol: String, val decimals: Int, val active: Boolean)
data class CurrencyRequest(
    @field:Pattern(regexp = "[A-Z]{3}") val code: String, @field:NotBlank val symbol: String,
    val decimals: Int = 2, val active: Boolean = true,
)

@Service
class ListService(private val jdbc: JdbcClient, private val mapper: ObjectMapper) {
    fun values(workspaceId: Long, type: String? = null): List<ListValue> {
        val labels = jdbc.sql(
            "select list_value_id, locale, label from list_value_label where workspace_id = ?",
        ).param(workspaceId).query { rs, _ -> Triple(rs.getLong(1), rs.getString(2), rs.getString(3)) }.list()
            .groupBy({ it.first }, { it.second to it.third }).mapValues { it.value.toMap() }
        return jdbc.sql(
            """select v.*, t.code as type_code from list_value v join list_type t on t.list_type_id = v.list_type_id
               where v.workspace_id = ? and (?::text is null or t.code = ?) order by t.code, v.sort_order, v.code""",
        ).args(workspaceId, type, type).query { rs, _ ->
            @Suppress("UNCHECKED_CAST")
            ListValue(
                rs.getLong("list_value_id"), rs.getString("type_code"), rs.getString("code"), rs.getInt("sort_order"),
                rs.getBoolean("system"), rs.getBoolean("active"),
                mapper.readValue(rs.getString("attributes"), Map::class.java) as Map<String, Any?>,
                labels[rs.getLong("list_value_id")] ?: emptyMap(),
                rs.longOrNull("parent_id"),
            )
        }.list()
    }

    fun get(workspaceId: Long, id: Long): ListValue = values(workspaceId).firstOrNull { it.listValueId == id } ?: throw NotFoundException("List value")

    /** Id of a value by type and code; fails if it does not exist in the workspace. */
    fun idOf(workspaceId: Long, type: String, code: String): Long =
        jdbc.sql(
            """select v.list_value_id from list_value v join list_type t on t.list_type_id = v.list_type_id
               where v.workspace_id = ? and t.code = ? and v.code = ?""",
        ).args(workspaceId, type, code).query(Long::class.java).optional().orElseThrow { NotFoundException("$type $code") }

    /** Checks that a value belongs to the workspace and the expected list. Returns its code. */
    fun requireOf(workspaceId: Long, type: String, id: Long): String =
        jdbc.sql(
            """select v.code from list_value v join list_type t on t.list_type_id = v.list_type_id
               where v.workspace_id = ? and t.code = ? and v.list_value_id = ?""",
        ).args(workspaceId, type, id).query(String::class.java).optional()
            .orElseThrow { BadRequestException("invalid_list_value", "Invalid $type") }

    @Transactional
    fun create(ws: Ws, type: String, req: ListValueRequest): ListValue {
        if (type !in LIST_TYPES) throw NotFoundException("List")
        val parentId = if (type == "TAG") {
            val p = req.parentId ?: throw BadRequestException("dimension_required", "A tag belongs to a category")
            requireOf(ws.workspaceId, "TAG_DIMENSION", p)
            p
        } else null
        val id = jdbc.sql(
            """insert into list_value (workspace_id, list_type_id, code, sort_order, active, attributes, parent_id, created_by, updated_by)
               select ?, list_type_id, ?, ?, ?, ?::jsonb, ?, ?, ? from list_type where code = ? returning list_value_id""",
        ).args(ws.workspaceId, req.code, req.sortOrder, req.active, mapper.writeValueAsString(req.attributes), parentId, ws.actor, ws.actor, type)
            .query(Long::class.java).single()
        saveLabels(ws, id, req.labels)
        return get(ws.workspaceId, id)
    }

    @Transactional
    fun update(ws: Ws, id: Long, req: ListValueRequest): ListValue {
        val current = get(ws.workspaceId, id)
        // The code of a system value drives calculations and cannot change.
        val code = if (current.system) current.code else req.code
        // System values keep their attributes, except the user settings: unit-linked (asset classes) and
        // whether operations are categorised (account types).
        val attrs = if (current.system) current.attributes + req.attributes.filterKeys { it == "unit_linked" || it == "categories" } else req.attributes
        jdbc.sql(
            """update list_value set code = ?, sort_order = ?, active = ?, attributes = ?::jsonb, updated_at = now(), updated_by = ?
               where list_value_id = ? and workspace_id = ?""",
        ).args(code, req.sortOrder, req.active || current.system && current.listType == "OPERATION_TYPE", mapper.writeValueAsString(attrs), ws.actor, id, ws.workspaceId).update()
        saveLabels(ws, id, req.labels)
        return get(ws.workspaceId, id)
    }

    private fun saveLabels(ws: Ws, id: Long, labels: Map<String, String>) {
        for ((locale, label) in labels) {
            if (label.isBlank()) {
                jdbc.sql("delete from list_value_label where list_value_id = ? and locale = ?").args(id, locale).update()
                continue
            }
            jdbc.sql(
                """insert into list_value_label (workspace_id, list_value_id, locale, label, created_by, updated_by) values (?, ?, ?, ?, ?, ?)
                   on conflict (list_value_id, locale) do update set label = excluded.label, updated_at = now(), updated_by = excluded.updated_by""",
            ).args(ws.workspaceId, id, locale, label, ws.actor, ws.actor).update()
        }
    }

    fun delete(ws: Ws, id: Long) {
        val v = get(ws.workspaceId, id)
        if (v.system) throw BadRequestException("system_value", "System values cannot be deleted; deactivate them instead")
        jdbc.sql("delete from list_value where list_value_id = ? and workspace_id = ?").args(id, ws.workspaceId).update()
    }

    fun currencies(workspaceId: Long): List<Currency> =
        jdbc.sql("select * from currency where workspace_id = ? order by code").param(workspaceId).query { rs, _ ->
            Currency(rs.getLong("currency_id"), rs.getString("code"), rs.getString("symbol"), rs.getInt("decimals"), rs.getBoolean("active"))
        }.list()

    fun requireCurrency(workspaceId: Long, code: String) {
        if (currencies(workspaceId).none { it.code == code }) throw BadRequestException("invalid_currency", "Unknown currency $code")
    }

    fun saveCurrency(ws: Ws, id: Long?, req: CurrencyRequest): Currency {
        if (id == null) {
            jdbc.sql("insert into currency (workspace_id, code, symbol, decimals, active, created_by, updated_by) values (?, ?, ?, ?, ?, ?, ?)")
                .args(ws.workspaceId, req.code, req.symbol, req.decimals, req.active, ws.actor, ws.actor).update()
        } else {
            val n = jdbc.sql("update currency set symbol = ?, decimals = ?, active = ?, updated_at = now(), updated_by = ? where currency_id = ? and workspace_id = ?")
                .args(req.symbol, req.decimals, req.active, ws.actor, id, ws.workspaceId).update()
            if (n == 0) throw NotFoundException("Currency")
        }
        return currencies(ws.workspaceId).first { it.code == req.code || it.currencyId == id }
    }
}

@RestController
@RequestMapping("/api/v1/lists")
class ListController(private val lists: ListService) {
    @GetMapping
    fun all(ws: Ws) = lists.values(ws.workspaceId).groupBy { it.listType }

    @GetMapping("/{type}")
    fun byType(ws: Ws, @PathVariable type: String) = lists.values(ws.workspaceId, type.uppercase())

    @PostMapping("/{type}")
    @ResponseStatus(HttpStatus.CREATED)
    fun create(ws: Ws, @PathVariable type: String, @Valid @RequestBody req: ListValueRequest): ListValue {
        ws.requireAdmin()
        return lists.create(ws, type.uppercase(), req)
    }

    @PutMapping("/{type}/{id}")
    fun update(ws: Ws, @PathVariable type: String, @PathVariable id: Long, @Valid @RequestBody req: ListValueRequest): ListValue {
        ws.requireAdmin()
        return lists.update(ws, id, req)
    }

    @DeleteMapping("/{type}/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(ws: Ws, @PathVariable type: String, @PathVariable id: Long) {
        ws.requireAdmin()
        lists.delete(ws, id)
    }
}

@RestController
@RequestMapping("/api/v1/currencies")
class CurrencyController(private val lists: ListService) {
    @GetMapping
    fun all(ws: Ws) = lists.currencies(ws.workspaceId)

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun create(ws: Ws, @Valid @RequestBody req: CurrencyRequest): Currency { ws.requireAdmin(); return lists.saveCurrency(ws, null, req) }

    @PutMapping("/{id}")
    fun update(ws: Ws, @PathVariable id: Long, @Valid @RequestBody req: CurrencyRequest): Currency { ws.requireAdmin(); return lists.saveCurrency(ws, id, req) }
}
