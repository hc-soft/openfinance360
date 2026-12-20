package com.openfinance360.projection

import com.openfinance360.account.PositionService
import com.openfinance360.asset.AssetService
import com.openfinance360.common.BadRequestException
import com.openfinance360.common.NotFoundException
import com.openfinance360.common.args
import com.openfinance360.common.date
import com.openfinance360.common.longOrNull
import com.openfinance360.operation.monthsOf
import com.openfinance360.security.Ws
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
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
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.math.BigDecimal
import java.time.LocalDate

/**
 * [amount] paid in on a support at each payment ([frequency]: every month, quarter, half-year or year) during [year];
 * replaces the support's DCA plans (recurring deposits and buys) that year. [yearlyAmount] is what a full year pays in.
 */
data class DcaYear(
    val dcaYearId: Long, val assetId: Long, val assetName: String, val assetCode: String, val year: Int, val amount: BigDecimal,
    val frequency: String, val comment: String?,
) {
    val yearlyAmount: BigDecimal get() = amount.multiply(BigDecimal(12 / monthsOf(frequency)))
}

/** Sets [amount] per payment on every year from [fromYear] to [toYear] (one year when [toYear] is empty), replacing the values already set. */
data class DcaYearRequest(
    val assetId: Long, val fromYear: Int, val toYear: Int? = null, val amount: BigDecimal, val frequency: String = "MONTHLY",
    val comment: String? = null,
)

/** One-off income (positive) or expense (negative), into or out of [positionId], else spread over the wealth pro rata. */
data class ProjectionEvent(val eventId: Long, val label: String, val eventDate: LocalDate, val amount: BigDecimal, val positionId: Long?, val comment: String?)
data class ProjectionEventRequest(@field:NotBlank val label: String, val eventDate: LocalDate, val amount: BigDecimal, val positionId: Long? = null, val comment: String? = null)

data class ProjectionPlan(val dcaYears: List<DcaYear>, val events: List<ProjectionEvent>)

@Service
class ProjectionPlanService(private val jdbc: JdbcClient, private val assets: AssetService, private val positions: PositionService) {
    fun plan(workspaceId: Long): ProjectionPlan {
        val dca = jdbc.sql(
            """select d.*, a.name as asset_name, a.code as asset_code from projection_dca_year d join asset a on a.asset_id = d.asset_id
               where d.workspace_id = ? order by a.name, d.year""",
        ).param(workspaceId).query { rs, _ ->
            DcaYear(
                rs.getLong("projection_dca_year_id"), rs.getLong("asset_id"), rs.getString("asset_name"), rs.getString("asset_code"), rs.getInt("year"),
                rs.getBigDecimal("amount"), rs.getString("frequency"), rs.getString("comment"),
            )
        }.list()
        val events = jdbc.sql("select * from projection_event where workspace_id = ? order by event_date, label").param(workspaceId).query { rs, _ ->
            ProjectionEvent(
                rs.getLong("projection_event_id"), rs.getString("label"), rs.date("event_date"), rs.getBigDecimal("amount"), rs.longOrNull("position_id"),
                rs.getString("comment"),
            )
        }.list()
        return ProjectionPlan(dca, events)
    }

    @Transactional
    fun saveDca(ws: Ws, req: DcaYearRequest): ProjectionPlan {
        ws.requireNotReader()
        assets.get(ws.workspaceId, req.assetId)
        val to = req.toYear ?: req.fromYear
        if (req.fromYear !in 2000..2200 || to !in req.fromYear..2200 || to - req.fromYear > 60) {
            throw BadRequestException("invalid_years", "Years must be between 2000 and 2200, at most 60 years")
        }
        if (req.amount.signum() < 0) throw BadRequestException("invalid_amount", "The amount cannot be negative")
        if (req.frequency !in DcaSimulation.FREQUENCIES) throw BadRequestException("invalid_frequency", "Unknown frequency")
        for (y in req.fromYear..to) {
            jdbc.sql(
                """insert into projection_dca_year (workspace_id, asset_id, year, amount, frequency, comment, created_by, updated_by)
                   values (?, ?, ?, ?, ?, ?, ?, ?)
                   on conflict (asset_id, year) do update set amount = excluded.amount, frequency = excluded.frequency,
                     comment = excluded.comment, updated_at = now(), updated_by = excluded.updated_by""",
            ).args(ws.workspaceId, req.assetId, y, req.amount, req.frequency, req.comment?.ifBlank { null }, ws.actor, ws.actor).update()
        }
        return plan(ws.workspaceId)
    }

    @Transactional
    fun deleteDca(ws: Ws, id: Long) {
        ws.requireNotReader()
        val n = jdbc.sql("delete from projection_dca_year where projection_dca_year_id = ? and workspace_id = ?").args(id, ws.workspaceId).update()
        if (n == 0) throw NotFoundException("DCA year")
    }

    @Transactional
    fun saveEvent(ws: Ws, id: Long?, req: ProjectionEventRequest): ProjectionPlan {
        ws.requireNotReader()
        if (req.amount.signum() == 0) throw BadRequestException("invalid_amount", "The amount cannot be zero")
        req.positionId?.let { positions.find(ws.workspaceId, it) }
        if (id == null) {
            jdbc.sql(
                "insert into projection_event (workspace_id, label, event_date, amount, position_id, comment, created_by, updated_by) values (?, ?, ?, ?, ?, ?, ?, ?)",
            ).args(ws.workspaceId, req.label.trim(), req.eventDate, req.amount, req.positionId, req.comment?.ifBlank { null }, ws.actor, ws.actor).update()
        } else {
            val n = jdbc.sql(
                """update projection_event set label = ?, event_date = ?, amount = ?, position_id = ?, comment = ?, updated_at = now(), updated_by = ?
                   where projection_event_id = ? and workspace_id = ?""",
            ).args(req.label.trim(), req.eventDate, req.amount, req.positionId, req.comment?.ifBlank { null }, ws.actor, id, ws.workspaceId).update()
            if (n == 0) throw NotFoundException("Event")
        }
        return plan(ws.workspaceId)
    }

    @Transactional
    fun deleteEvent(ws: Ws, id: Long) {
        ws.requireNotReader()
        val n = jdbc.sql("delete from projection_event where projection_event_id = ? and workspace_id = ?").args(id, ws.workspaceId).update()
        if (n == 0) throw NotFoundException("Event")
    }
}

@RestController
class ProjectionPlanController(private val service: ProjectionPlanService) {
    @GetMapping("/api/v1/projection-plan")
    fun plan(ws: Ws) = service.plan(ws.workspaceId)

    @PostMapping("/api/v1/projection-plan/dca")
    fun saveDca(ws: Ws, @RequestBody req: DcaYearRequest) = service.saveDca(ws, req)

    @DeleteMapping("/api/v1/projection-plan/dca/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteDca(ws: Ws, @PathVariable id: Long) = service.deleteDca(ws, id)

    @PostMapping("/api/v1/projection-plan/events")
    @ResponseStatus(HttpStatus.CREATED)
    fun addEvent(ws: Ws, @Valid @RequestBody req: ProjectionEventRequest) = service.saveEvent(ws, null, req)

    @PutMapping("/api/v1/projection-plan/events/{id}")
    fun updateEvent(ws: Ws, @PathVariable id: Long, @Valid @RequestBody req: ProjectionEventRequest) = service.saveEvent(ws, id, req)

    @DeleteMapping("/api/v1/projection-plan/events/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteEvent(ws: Ws, @PathVariable id: Long) = service.deleteEvent(ws, id)
}
