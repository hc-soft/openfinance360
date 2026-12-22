package com.openfinance360.workspace

import com.openfinance360.common.args
import com.openfinance360.common.NotFoundException
import com.openfinance360.common.orNotFound
import com.openfinance360.projection.AssetTypeCatalog
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal

data class Workspace(
    val workspaceId: Long,
    val name: String,
    val defaultCurrency: String,
    val defaultLocale: String,
    val timezone: String,
    val socialChargesRate: BigDecimal,
    val closedPositionThreshold: BigDecimal,
    val enabledPriceConnectors: List<String>,
    val trendMode: TrendMode,
)

data class WorkspaceSettings(
    val name: String,
    val defaultCurrency: String,
    val defaultLocale: String,
    val timezone: String,
    val socialChargesRate: BigDecimal,
    val closedPositionThreshold: BigDecimal,
    val enabledPriceConnectors: List<String>,
    /** Trend line of the charts; null keeps the current one. */
    val trendMode: TrendMode? = null,
)

@Service
class WorkspaceService(private val jdbc: JdbcClient) {
    fun all(): List<Workspace> = jdbc.sql("select * from workspace order by name").query(::map).list()

    fun get(id: Long): Workspace =
        jdbc.sql("select * from workspace where workspace_id = ?").param(id).query(::map).optional().orElse(null).orNotFound("Workspace")

    private fun map(rs: java.sql.ResultSet, @Suppress("UNUSED_PARAMETER") n: Int) = Workspace(
        rs.getLong("workspace_id"), rs.getString("name"), rs.getString("default_currency"), rs.getString("default_locale"),
        rs.getString("timezone"), rs.getBigDecimal("social_charges_rate"), rs.getBigDecimal("closed_position_threshold"),
        rs.getString("enabled_price_connectors").split(',').map { it.trim() }.filter { it.isNotEmpty() },
        TrendMode.valueOf(rs.getString("trend_mode")),
    )

    /** Creates a workspace with its own copy of the lists, the default currencies, the predefined asset types and an admin. */
    @Transactional
    fun create(name: String, adminUserId: Long?, actor: String, currency: String = "EUR", locale: String = "en"): Workspace {
        val id = jdbc.sql(
            "insert into workspace (name, default_currency, default_locale, created_by, updated_by) values (?, ?, ?, ?, ?) returning workspace_id",
        ).args(name, currency, locale, actor, actor).query(Long::class.java).single()
        jdbc.sql(
            """insert into list_value (workspace_id, list_type_id, code, sort_order, system, active, attributes, created_by, updated_by)
               select ?, list_type_id, code, sort_order, system, active, attributes, ?, ? from list_value where workspace_id is null""",
        ).args(id, actor, actor).update()
        jdbc.sql(
            """insert into list_value_label (workspace_id, list_value_id, locale, label, created_by, updated_by)
               select ?, w.list_value_id, l.locale, l.label, ?, ?
               from list_value t join list_value_label l on l.list_value_id = t.list_value_id
               join list_value w on w.workspace_id = ? and w.list_type_id = t.list_type_id and w.code = t.code
               where t.workspace_id is null""",
        ).args(id, actor, actor, id).update()
        // Tag values point at their dimension: map template parents to the workspace's copies.
        jdbc.sql(
            """update list_value w set parent_id = wp.list_value_id
               from list_value t join list_value tp on tp.list_value_id = t.parent_id
               join list_value wp on wp.workspace_id = ? and wp.list_type_id = tp.list_type_id and wp.code = tp.code
               where t.workspace_id is null and w.workspace_id = ? and w.list_type_id = t.list_type_id and w.code = t.code""",
        ).args(id, id).update()
        for ((code, symbol) in listOf("EUR" to "€", "GBP" to "£", "USD" to "$")) {
            jdbc.sql("insert into currency (workspace_id, code, symbol, created_by, updated_by) values (?, ?, ?, ?, ?)")
                .args(id, code, symbol, actor, actor).update()
        }
        jdbc.sql("insert into email_settings (workspace_id, created_by, updated_by) values (?, ?, ?)").args(id, actor, actor).update()
        AssetTypeCatalog.seed(jdbc, id, actor)
        if (adminUserId != null) addMember(id, adminUserId, Role.ADMIN, actor)
        return get(id)
    }

    @Transactional
    fun addMember(workspaceId: Long, userId: Long, role: Role, actor: String) {
        jdbc.sql(
            """insert into workspace_member (workspace_id, user_id, role, created_by, updated_by) values (?, ?, ?, ?, ?)
               on conflict (workspace_id, user_id) do update set role = excluded.role, active = true, updated_at = now(), updated_by = excluded.updated_by""",
        ).args(workspaceId, userId, role.name, actor, actor).update()
        ensureHolderForUser(workspaceId, userId, actor)
    }

    /** Every member has a holder record so that they can own accounts. */
    fun ensureHolderForUser(workspaceId: Long, userId: Long, actor: String): Long {
        jdbc.sql("select holder_id from holder where workspace_id = ? and user_id = ?").args(workspaceId, userId)
            .query(Long::class.java).optional().orElse(null)?.let { return it }
        return jdbc.sql(
            """insert into holder (workspace_id, name, user_id, created_by, updated_by)
               select ?, name, user_id, ?, ? from app_user where user_id = ? returning holder_id""",
        ).args(workspaceId, actor, actor, userId).query(Long::class.java).single()
    }

    fun update(id: Long, s: WorkspaceSettings, actor: String): Workspace {
        val n = jdbc.sql(
            """update workspace set name = ?, default_currency = ?, default_locale = ?, timezone = ?, social_charges_rate = ?,
               closed_position_threshold = ?, enabled_price_connectors = ?, trend_mode = coalesce(?, trend_mode), updated_at = now(), updated_by = ? where workspace_id = ?""",
        ).args(
            s.name, s.defaultCurrency, s.defaultLocale, s.timezone, s.socialChargesRate, s.closedPositionThreshold,
            s.enabledPriceConnectors.joinToString(","), s.trendMode?.name, actor, id,
        ).update()
        if (n == 0) throw NotFoundException("Workspace")
        return get(id)
    }

    fun delete(id: Long) {
        jdbc.sql("delete from workspace where workspace_id = ?").param(id).update()
    }

    fun count(): Int = jdbc.sql("select count(*) from workspace").query(Int::class.java).single()
}
