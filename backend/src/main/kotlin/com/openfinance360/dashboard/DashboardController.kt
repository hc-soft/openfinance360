package com.openfinance360.dashboard

import com.openfinance360.common.args
import com.openfinance360.list.ListService
import com.openfinance360.security.Ws
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.time.LocalDate

/** Query parameters shared by every dashboard endpoint. Lists are comma-separated ids. */
class ScopeParams {
    var period: String? = null
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) var from: LocalDate? = null
    /** End date of the figures; today when absent or later. */
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) var to: LocalDate? = null
    var currency: String? = null
    var accounts: List<Long>? = null
    var positions: List<Long>? = null
    var holders: List<Long>? = null
    var classes: List<Long>? = null
    var families: List<Long>? = null
    var assets: List<Long>? = null
    var tags: List<Long>? = null

    fun scope() = Scope(
        currency, accounts.orEmpty().toSet(), positions.orEmpty().toSet(), holders.orEmpty().toSet(), classes.orEmpty().toSet(),
        families.orEmpty().toSet(), assets.orEmpty().toSet(), period, from, tags.orEmpty().toSet(), to,
    )
}

data class GlobalDashboard(
    val summary: Summary,
    val series: List<SeriesPoint>,
    val gainByClass: List<GroupSeries>,
    val positions: List<PositionLine>,
    val allocationByClass: List<Allocation>,
    val allocationByAccount: List<Allocation>,
    val allocationByCategory: List<CategoryAllocation>,
    /** Financial wealth + real estate − loans (properties and loans count only without filters). */
    val netWorth: NetWorth,
)

data class DetailedDashboard(val valueByFamily: List<GroupSeries>, val assets: List<AssetRow>)

data class CustomDashboard(val customDashboardId: Long, val name: String, val layout: JsonNode, val sortOrder: Int)
data class CustomDashboardRequest(val name: String, val layout: JsonNode? = null, val sortOrder: Int = 0)

@RestController
@RequestMapping("/api/v1/dashboard")
class DashboardController(
    private val dashboards: DashboardService,
    private val netWorth: NetWorthService,
    private val lists: ListService,
    private val jdbc: JdbcClient,
    private val mapper: ObjectMapper,
) {
    @GetMapping("/summary")
    fun summary(ws: Ws, @ModelAttribute p: ScopeParams) = dashboards.summary(ws, p.scope())

    @GetMapping("/series")
    fun series(ws: Ws, @ModelAttribute p: ScopeParams) = dashboards.series(ws, p.scope())

    @GetMapping("/gain-by-class")
    fun gainByClass(ws: Ws, @ModelAttribute p: ScopeParams) = dashboards.gainBy(ws, p.scope()) { it.assetClassCode }

    @GetMapping("/positions")
    fun positions(ws: Ws, @ModelAttribute p: ScopeParams) = dashboards.positionLines(ws, p.scope())

    /** Everything the global dashboard shows, in one call. */
    @GetMapping("/global")
    fun global(ws: Ws, @ModelAttribute p: ScopeParams): GlobalDashboard {
        val s = p.scope()
        val lines = dashboards.positionLines(ws, s)
        val summary = dashboards.summary(ws, s)
        val series = dashboards.series(ws, s)
        return GlobalDashboard(
            summary, series, dashboards.gainBy(ws, s) { it.assetClassCode }, lines,
            dashboards.allocation(lines) { it.assetClassCode to it.assetClassId },
            dashboards.allocation(lines) { it.accountName to it.accountId },
            dashboards.allocationByCategory(ws, lines),
            netWorth.netWorth(ws, s, summary, series, lines),
        )
    }

    @GetMapping("/detailed")
    fun detailed(ws: Ws, @ModelAttribute p: ScopeParams): DetailedDashboard {
        val s = p.scope()
        val families = lists.values(ws.workspaceId, "FAMILY").associate { it.listValueId to it.code }
        return DetailedDashboard(
            dashboards.valueBy(ws, s) { pos -> pos.familyId?.let { families[it] } ?: pos.assetCode },
            dashboards.assetRows(ws, s),
        )
    }

    // ------------------------------------------------------------ custom dashboards (per user)
    @GetMapping("/custom")
    fun custom(ws: Ws): List<CustomDashboard> = jdbc.sql(
        "select * from custom_dashboard where workspace_id = ? and user_id = ? order by sort_order, name",
    ).args(ws.workspaceId, ws.userId).query { rs, _ ->
        CustomDashboard(rs.getLong("custom_dashboard_id"), rs.getString("name"), mapper.readTree(rs.getString("layout")), rs.getInt("sort_order"))
    }.list()

    @PostMapping("/custom")
    @ResponseStatus(HttpStatus.CREATED)
    fun createCustom(ws: Ws, @RequestBody r: CustomDashboardRequest): CustomDashboard {
        val id = jdbc.sql(
            "insert into custom_dashboard (workspace_id, user_id, name, layout, sort_order, created_by, updated_by) values (?, ?, ?, ?::jsonb, ?, ?, ?) returning custom_dashboard_id",
        ).args(ws.workspaceId, ws.userId, r.name, mapper.writeValueAsString(r.layout ?: mapper.createArrayNode()), r.sortOrder, ws.actor, ws.actor)
            .query(Long::class.java).single()
        return custom(ws).first { it.customDashboardId == id }
    }

    @PutMapping("/custom/{id}")
    fun updateCustom(ws: Ws, @PathVariable id: Long, @RequestBody r: CustomDashboardRequest): CustomDashboard {
        val n = jdbc.sql(
            "update custom_dashboard set name = ?, layout = ?::jsonb, sort_order = ?, updated_at = now(), updated_by = ? where custom_dashboard_id = ? and workspace_id = ? and user_id = ?",
        ).args(r.name, mapper.writeValueAsString(r.layout ?: mapper.createArrayNode()), r.sortOrder, ws.actor, id, ws.workspaceId, ws.userId).update()
        if (n == 0) throw com.openfinance360.common.NotFoundException("Dashboard")
        return custom(ws).first { it.customDashboardId == id }
    }

    @DeleteMapping("/custom/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteCustom(ws: Ws, @PathVariable id: Long) {
        jdbc.sql("delete from custom_dashboard where custom_dashboard_id = ? and workspace_id = ? and user_id = ?").args(id, ws.workspaceId, ws.userId).update()
    }
}
