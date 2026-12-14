package com.openfinance360.projection

import com.openfinance360.account.PositionService
import com.openfinance360.asset.AssetService
import com.openfinance360.asset.PriceJob
import com.openfinance360.asset.PriceService
import com.openfinance360.calc.OpType
import com.openfinance360.calc.ValuationMode
import com.openfinance360.common.BadRequestException
import com.openfinance360.common.NotFoundException
import com.openfinance360.common.args
import com.openfinance360.common.date
import com.openfinance360.common.dateOrNull
import com.openfinance360.dashboard.DashboardService
import com.openfinance360.dashboard.Scope
import com.openfinance360.history.HistoryService
import com.openfinance360.operation.RecurringService
import com.openfinance360.security.Ws
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.math.RoundingMode
import java.sql.ResultSet
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.pow

/** Prudent / central / optimistic values; rates as fractions (0.05 = 5 %). */
data class ScenarioRates(val prudent: BigDecimal?, val central: BigDecimal?, val optimistic: BigDecimal?) {
    fun toTriple() = Triple3(prudent?.toDouble(), central?.toDouble(), optimistic?.toDouble())

    companion object {
        fun of(t: Triple3) = ScenarioRates(t.prudent?.let(::dec6), t.central?.let(::dec6), t.optimistic?.let(::dec6))
        private fun dec6(d: Double) = BigDecimal(d).setScale(6, RoundingMode.HALF_EVEN)
    }
}

data class ProjectionRate(val projectionRateId: Long, val assetId: Long, val annualRate: BigDecimal, val effectiveDate: LocalDate, val endDate: LocalDate?, val comment: String?)
data class ProjectionRateRequest(val annualRate: BigDecimal, val effectiveDate: LocalDate, val endDate: LocalDate? = null, val comment: String? = null)

/** The projection assumptions of an asset: its own values (null = default) and the defaults of its class. */
data class AssetProjection(
    val assetId: Long,
    val kind: ProjectionKind,
    val growth: ScenarioRates,
    val yield: ScenarioRates,
    val defaultGrowth: ScenarioRates,
    val defaultYield: ScenarioRates,
    val comment: String?,
    val rates: List<ProjectionRate>,
)

data class AssetProjectionRequest(
    val growth: ScenarioRates = ScenarioRates(null, null, null),
    val yield: ScenarioRates = ScenarioRates(null, null, null),
    val comment: String? = null,
)

/** Annualised price change over the available history (up to 30 years). */
data class HistoricalReturn(val from: LocalDate, val to: LocalDate, val years: BigDecimal, val annualReturn: BigDecimal, val source: String)

data class ProjectionPoint(val date: LocalDate, val total: BigDecimal, val contributions: BigDecimal, val byClass: Map<String, BigDecimal>)
data class ScenarioResult(val scenario: Scenario, val points: List<ProjectionPoint>)

data class PositionProjection(
    val positionId: Long, val accountName: String, val assetId: Long, val assetName: String, val assetCode: String, val assetClassId: Long,
    val kind: ProjectionKind, val value: BigDecimal,
    /** Value per scenario at each horizon (same order as [ProjectionResult.horizons]). */
    val atHorizons: Map<Scenario, List<BigDecimal>>,
    /** Rate (RATE) or yearly price change (MARKET) used now, per scenario. */
    val growth: ScenarioRates,
    val yield: ScenarioRates,
    val customised: Boolean,
)

data class ProjectedFlowLine(val positionId: Long?, val fromPositionId: Long?, val amount: BigDecimal, val months: Int, val next: LocalDate, val source: String)

data class ProjectionResult(
    val asOf: LocalDate,
    val currency: String,
    val years: Int,
    val horizons: List<Int>,
    val startValue: BigDecimal,
    val scenarios: List<ScenarioResult>,
    val positions: List<PositionProjection>,
    val flows: List<ProjectedFlowLine>,
    val otherCurrencies: List<String>,
)

data class ProjectionParams(
    val years: Int = 15,
    val recurring: Boolean = true,
    val monthlyAmount: BigDecimal? = null,
    val monthlyPositionId: Long? = null,
)

@Service
class ProjectionService(
    private val jdbc: JdbcClient,
    private val assets: AssetService,
    private val positions: PositionService,
    private val dashboards: DashboardService,
    private val recurring: RecurringService,
    private val history: HistoryService,
    private val prices: PriceService,
    private val priceJob: PriceJob,
) {
    // ---------------------------------------------------------------- assumptions
    private fun kindOf(mode: ValuationMode) = if (mode == ValuationMode.BALANCE) ProjectionKind.RATE else ProjectionKind.MARKET

    private data class Stored(val growth: ScenarioRates, val yield: ScenarioRates, val comment: String?)

    private fun stored(workspaceId: Long, assetIds: Collection<Long>? = null): Map<Long, Stored> =
        jdbc.sql("select * from asset_projection where workspace_id = ?").param(workspaceId).query { rs, _ ->
            rs.getLong("asset_id") to Stored(
                ScenarioRates(rs.getBigDecimal("growth_prudent"), rs.getBigDecimal("growth_central"), rs.getBigDecimal("growth_optimistic")),
                ScenarioRates(rs.getBigDecimal("yield_prudent"), rs.getBigDecimal("yield_central"), rs.getBigDecimal("yield_optimistic")),
                rs.getString("comment"),
            )
        }.list().filter { assetIds == null || it.first in assetIds }.toMap()

    private fun mapRate(rs: ResultSet, @Suppress("UNUSED_PARAMETER") n: Int) = ProjectionRate(
        rs.getLong("asset_projection_rate_id"), rs.getLong("asset_id"), rs.getBigDecimal("annual_rate"), rs.date("effective_date"),
        rs.dateOrNull("end_date"), rs.getString("comment"),
    )

    private fun rates(workspaceId: Long): Map<Long, List<ProjectionRate>> =
        jdbc.sql("select * from asset_projection_rate where workspace_id = ? order by effective_date").param(workspaceId).query(::mapRate).list().groupBy { it.assetId }

    fun get(workspaceId: Long, assetId: Long): AssetProjection {
        val asset = assets.get(workspaceId, assetId)
        val s = stored(workspaceId, listOf(assetId))[assetId]
        val d = ProjectionDefaults.of(asset.assetClassCode)
        return AssetProjection(
            assetId, kindOf(asset.valuationMode), s?.growth ?: ScenarioRates(null, null, null), s?.yield ?: ScenarioRates(null, null, null),
            ScenarioRates.of(d.growth), ScenarioRates.of(d.yield), s?.comment, rates(workspaceId)[assetId].orEmpty(),
        )
    }

    private fun checkRate(r: BigDecimal?) {
        if (r != null && (r < BigDecimal("-0.9") || r > BigDecimal.ONE)) throw BadRequestException("invalid_rate", "Rates must be between -90 % and 100 %")
    }

    @Transactional
    fun save(ws: Ws, assetId: Long, req: AssetProjectionRequest): AssetProjection {
        ws.requireNotReader()
        assets.get(ws.workspaceId, assetId)
        listOf(req.growth, req.yield).forEach { listOf(it.prudent, it.central, it.optimistic).forEach(::checkRate) }
        jdbc.sql(
            """insert into asset_projection (workspace_id, asset_id, growth_prudent, growth_central, growth_optimistic,
                 yield_prudent, yield_central, yield_optimistic, comment, created_by, updated_by)
               values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
               on conflict (asset_id) do update set growth_prudent = excluded.growth_prudent, growth_central = excluded.growth_central,
                 growth_optimistic = excluded.growth_optimistic, yield_prudent = excluded.yield_prudent, yield_central = excluded.yield_central,
                 yield_optimistic = excluded.yield_optimistic, comment = excluded.comment, updated_at = now(), updated_by = excluded.updated_by""",
        ).args(
            ws.workspaceId, assetId, req.growth.prudent, req.growth.central, req.growth.optimistic,
            req.yield.prudent, req.yield.central, req.yield.optimistic, req.comment?.ifBlank { null }, ws.actor, ws.actor,
        ).update()
        return get(ws.workspaceId, assetId)
    }

    @Transactional
    fun saveRate(ws: Ws, assetId: Long, rateId: Long?, req: ProjectionRateRequest): AssetProjection {
        ws.requireNotReader()
        assets.get(ws.workspaceId, assetId)
        checkRate(req.annualRate)
        if (req.endDate != null && req.endDate.isBefore(req.effectiveDate)) throw BadRequestException("invalid_dates", "End date before effective date")
        val clash = rates(ws.workspaceId)[assetId].orEmpty().any { it.effectiveDate == req.effectiveDate && it.projectionRateId != rateId }
        if (clash) throw BadRequestException("duplicate_rate", "A rate already starts on that date")
        if (rateId == null) {
            jdbc.sql(
                """insert into asset_projection_rate (workspace_id, asset_id, annual_rate, effective_date, end_date, comment, created_by, updated_by)
                   values (?, ?, ?, ?, ?, ?, ?, ?)""",
            ).args(ws.workspaceId, assetId, req.annualRate, req.effectiveDate, req.endDate, req.comment?.ifBlank { null }, ws.actor, ws.actor).update()
        } else {
            val n = jdbc.sql(
                """update asset_projection_rate set annual_rate = ?, effective_date = ?, end_date = ?, comment = ?, updated_at = now(), updated_by = ?
                   where asset_projection_rate_id = ? and asset_id = ? and workspace_id = ?""",
            ).args(req.annualRate, req.effectiveDate, req.endDate, req.comment?.ifBlank { null }, ws.actor, rateId, assetId, ws.workspaceId).update()
            if (n == 0) throw NotFoundException("Rate")
        }
        return get(ws.workspaceId, assetId)
    }

    fun deleteRate(ws: Ws, assetId: Long, rateId: Long) {
        ws.requireNotReader()
        val n = jdbc.sql("delete from asset_projection_rate where asset_projection_rate_id = ? and asset_id = ? and workspace_id = ?")
            .args(rateId, assetId, ws.workspaceId).update()
        if (n == 0) throw NotFoundException("Rate")
    }

    /**
     * Annualised price change of the asset over up to 30 years: from its price source when it has one
     * (Yahoo: the fund's whole life if younger), else from the prices stored in the application.
     */
    fun historicalReturn(ws: Ws, assetId: Long): HistoricalReturn {
        val asset = assets.get(ws.workspaceId, assetId)
        val today = history.today(ws.workspaceId)
        val from = today.minusYears(30)
        val connector = priceJob.connector(asset.priceSource)
        val (series, source) = if (connector != null && asset.priceKey != null) {
            runCatching { connector.fetchHistory(asset.priceKey, from, today).map { it.date to it.close } to connector.name }
                .getOrElse { throw BadRequestException("fetch_failed", "Price source error: ${it.message}") }
        } else {
            prices.series(assetId).filterKeys { !it.isBefore(from) }.toList() to "STORED"
        }
        return annualised(series.filter { it.second.signum() > 0 }.sortedBy { it.first }, source)
            ?: throw BadRequestException("history_too_short", "At least one year of prices is needed")
    }

    // ---------------------------------------------------------------- projection
    fun project(ws: Ws, scope: Scope, p: ProjectionParams): ProjectionResult {
        val years = p.years.coerceIn(1, 40)
        val today = history.today(ws.workspaceId)
        val currency = dashboards.currency(ws, scope)
        val lines = dashboards.positionLines(ws, scope)
        val byId = positions.visible(ws).associateBy { it.positionId }
        val selected = lines.mapNotNull { l -> byId[l.positionId]?.let { it to l } }
        val ids = selected.map { it.first.positionId }.toSet()
        val own = stored(ws.workspaceId)
        val assetRates = rates(ws.workspaceId)

        val inputs = selected.map { (pos, line) ->
            val d = ProjectionDefaults.of(pos.assetClassCode)
            val s = own[pos.assetId]
            val kind = kindOf(pos.valuationMode)
            val steps = if (kind == ProjectionKind.RATE) {
                positions.rates(ws.workspaceId, pos.positionId).map { RateStep(it.effectiveDate, it.endDate, it.annualRate.toDouble()) } +
                    assetRates[pos.assetId].orEmpty().map { RateStep(it.effectiveDate, it.endDate, it.annualRate.toDouble()) }
            } else emptyList()
            ProjectedPosition(
                pos.positionId, pos.assetClassId.toString(), kind, line.value.toDouble(),
                accrued = if (kind == ProjectionKind.RATE) line.accruedInterestNet.toDouble() else 0.0,
                steps = steps,
                growth = (s?.growth?.toTriple() ?: Triple3.NONE).orElse(d.growth),
                yield = (s?.yield?.toTriple() ?: Triple3.NONE).orElse(d.yield),
                chargesRate = pos.socialChargesRate.toDouble(),
                incomeDestinationId = pos.incomeDestinationPositionId?.takeIf { it in ids },
            )
        }
        val flows = flows(ws, p, ids, today)
        val engineFlows = flows.map { ProjectedFlow(it.positionId, it.fromPositionId, it.amount.toDouble(), it.months, it.next) }
        val runs = Scenario.entries.associateWith { ProjectionEngine.run(today, years, it, inputs, engineFlows) }
        val horizons = listOf(5, 10, 15, 20, 25, 30, 40).filter { it <= years }.ifEmpty { listOf(years) }

        val start = inputs.sumOf { it.value + it.accrued }
        return ProjectionResult(
            asOf = today,
            currency = currency,
            years = years,
            horizons = horizons,
            startValue = money(start),
            scenarios = runs.map { (s, pts) ->
                ScenarioResult(s, pts.map { ProjectionPoint(it.date, money(it.total), money(it.contributions), it.byGroup.mapValues { (_, v) -> money(v) }) })
            },
            positions = selected.zip(inputs).map { (pl, input) ->
                val (pos, line) = pl
                val nowRate = if (input.kind == ProjectionKind.RATE) ProjectionEngine.rateOn(today, input.steps) else null
                PositionProjection(
                    pos.positionId, pos.accountName, pos.assetId, pos.assetName, pos.assetCode, pos.assetClassId, input.kind, line.value,
                    runs.mapValues { (_, pts) -> horizons.map { h -> money(pts[h].byPosition.getValue(pos.positionId)) } },
                    if (nowRate != null) ScenarioRates.of(Triple3(nowRate, nowRate, nowRate)) else ScenarioRates.of(input.growth),
                    ScenarioRates.of(input.yield),
                    own.containsKey(pos.assetId) || assetRates.containsKey(pos.assetId),
                )
            }.sortedByDescending { it.value },
            flows = flows,
            otherCurrencies = dashboards.selected(ws, scope).map { it.currency }.filter { it != currency }.distinct().sorted(),
        )
    }

    /** Future flows: the active recurring templates of the selected positions, plus an optional monthly amount. */
    private fun flows(ws: Ws, p: ProjectionParams, ids: Set<Long>, today: LocalDate): List<ProjectedFlowLine> {
        val out = mutableListOf<ProjectedFlowLine>()
        if (p.recurring) {
            for (t in recurring.list(ws).filter { it.active }) {
                val months = when (t.frequency) { "MONTHLY" -> 1; "YEARLY" -> 12; else -> 3 }
                val a = t.amount.abs()
                val flow = when (t.operationTypeCode) {
                    OpType.DEPOSIT, OpType.BUY -> ProjectedFlowLine(t.positionId, null, a, months, t.nextDate, "RECURRING")
                    OpType.WITHDRAWAL, OpType.SELL -> ProjectedFlowLine(null, t.positionId, a, months, t.nextDate, "RECURRING")
                    // Confirming a recurring transfer pays into the template's position, out of its destination.
                    OpType.TRANSFER -> ProjectedFlowLine(t.positionId, t.destinationPositionId, a, months, t.nextDate, "RECURRING")
                    // Interest and dividends come from the rates and yields; fees and taxes are left out.
                    else -> null
                } ?: continue
                if (flow.positionId in ids || flow.fromPositionId in ids) out += flow.copy(next = rollForward(flow.next, months, today))
            }
        }
        val monthly = p.monthlyAmount?.takeIf { it.signum() > 0 }
        if (monthly != null) {
            val target = p.monthlyPositionId ?: throw BadRequestException("position_required", "Choose where the monthly amount goes")
            if (target !in ids) throw BadRequestException("invalid_position", "This position is not in the selection")
            out += ProjectedFlowLine(target, null, monthly, 1, today.plusMonths(1), "MONTHLY")
        }
        return out
    }

    /** An occurrence already due is counted from the next month. */
    private fun rollForward(next: LocalDate, months: Int, today: LocalDate): LocalDate {
        var d = next
        while (!d.isAfter(today)) d = d.plusMonths(months.toLong())
        return d
    }

    companion object {
        fun money(d: Double): BigDecimal = BigDecimal(d).setScale(0, RoundingMode.HALF_EVEN)

        fun annualised(series: List<Pair<LocalDate, BigDecimal>>, source: String): HistoricalReturn? {
            if (series.size < 2) return null
            val (d0, p0) = series.first()
            val (d1, p1) = series.last()
            val years = ChronoUnit.DAYS.between(d0, d1) / 365.25
            if (years < 1) return null
            val r = (p1.toDouble() / p0.toDouble()).pow(1 / years) - 1
            return HistoricalReturn(d0, d1, BigDecimal(years).setScale(1, RoundingMode.HALF_EVEN), BigDecimal(r).setScale(6, RoundingMode.HALF_EVEN), source)
        }
    }
}
