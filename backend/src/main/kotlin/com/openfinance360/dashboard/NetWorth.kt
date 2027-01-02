package com.openfinance360.dashboard

import com.openfinance360.history.HistoryService
import com.openfinance360.projection.RealEstateService
import com.openfinance360.projection.Valuation
import com.openfinance360.security.Ws
import com.openfinance360.workspace.WorkspaceService
import org.springframework.stereotype.Service
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.LocalDate

/** A property (share held of its value) or a loan (share borne of the capital still due) in the net worth. */
data class NetWorthItem(val id: Long, val name: String, val kind: String, val value: BigDecimal)

/** Net worth on one date of the dashboard series: [financial] excludes the positions replaced by a property. */
data class NetWorthPoint(val date: LocalDate, val financial: BigDecimal, val realEstate: BigDecimal, val debt: BigDecimal)

/**
 * Total net worth: financial wealth (positions) + real estate (share held of each property's value) − debt (share
 * borne of the capital still due on every loan). Properties and loans belong to no account or holder, so they are
 * only [included] when the dashboard is not filtered (and shows the workspace currency).
 * A position replaced by a property (property.position_id) is counted once, as real estate.
 */
data class NetWorth(
    /** The workspace has properties or loans. */
    val available: Boolean,
    val included: Boolean,
    val financial: BigDecimal,
    val realEstate: BigDecimal,
    val debt: BigDecimal,
    val gross: BigDecimal,
    val net: BigDecimal,
    val properties: List<NetWorthItem>,
    val loans: List<NetWorthItem>,
    val replacedPositionIds: List<Long>,
    /** Allocation of the gross wealth by asset class, properties under the key PROPERTIES. */
    val allocationByClass: List<Allocation>,
    /** Same dates as the dashboard value series. */
    val series: List<NetWorthPoint>,
)

@Service
class NetWorthService(
    private val dashboards: DashboardService,
    private val realEstate: RealEstateService,
    private val history: HistoryService,
    private val figures: Figures,
    private val workspaces: WorkspaceService,
) {
    private val mc = MathContext.DECIMAL64
    private fun money(d: Double) = BigDecimal(d).setScale(2, RoundingMode.HALF_EVEN)

    /** Share held of every property and share borne of every loan, on any past date. */
    internal inner class HoldingsHistory(
        private val held: RealEstateService.Holdings,
        today: LocalDate,
        lineValues: Map<Long, BigDecimal>,
    ) {
        // The purchase price counts as the first valuation until the next one entered.
        private val valuations = held.properties.associate { p ->
            val entered = realEstate.valuations(p, today, lineValues)
            val purchase = if (p.acquisitionDate != null && p.acquisitionPrice != null && entered.none { !it.date.isAfter(p.acquisitionDate) })
                listOf(Valuation(p.acquisitionDate, p.acquisitionPrice.toDouble())) else emptyList()
            p.id to (purchase + entered).distinct()
        }

        private fun propertyOn(p: RealEstateService.PropertyRow, d: LocalDate) = historicalValue(d, p.acquisitionDate, valuations.getValue(p.id)) * p.share
        private fun loanOn(l: RealEstateService.LoanRow, d: LocalDate) = l.balanceOn(d).toDouble() * l.share

        fun realEstateOn(d: LocalDate) = held.properties.sumOf { propertyOn(it, d) }
        fun debtOn(d: LocalDate) = held.loans.sumOf { loanOn(it, d) }
        fun properties(d: LocalDate) = held.properties.map { NetWorthItem(it.id, it.name, it.usage.name, money(propertyOn(it, d))) }
        fun loans(d: LocalDate) = held.loans.map { NetWorthItem(it.id, it.name, it.kind.name, money(loanOn(it, d))) }
    }

    /** Real estate and loans apply to the whole workspace: any filter on accounts, holders, classes… leaves them out. */
    fun applies(ws: Ws, s: Scope) =
        s.accountIds.isEmpty() && s.positionIds.isEmpty() && s.holderIds.isEmpty() && s.classIds.isEmpty() && s.familyIds.isEmpty() &&
            s.assetIds.isEmpty() && s.tagIds.isEmpty() && dashboards.currency(ws, s) == workspaces.get(ws.workspaceId).defaultCurrency

    fun netWorth(ws: Ws, s: Scope, summary: Summary, series: List<SeriesPoint>, lines: List<PositionLine>): NetWorth {
        val held = realEstate.holdings(ws.workspaceId)
        val available = held.properties.isNotEmpty() || held.loans.isNotEmpty()
        val financialOnly = NetWorth(
            available, false, summary.value, BigDecimal.ZERO, BigDecimal.ZERO, summary.value, summary.value, emptyList(), emptyList(), emptyList(),
            dashboards.allocation(lines) { it.assetClassCode to it.assetClassId },
            series.map { NetWorthPoint(it.date, it.value, BigDecimal.ZERO, BigDecimal.ZERO) },
        )
        if (!available || !applies(ws, s)) return financialOnly.copy(included = !available && applies(ws, s))

        val today = history.today(ws.workspaceId)
        val onDate = HoldingsHistory(held, today, lines.associate { it.positionId to it.value })
        val end = dashboards.end(ws, s)

        // Positions standing for a property: their value moves from financial to real estate.
        val visible = lines.map { it.positionId }.toSet()
        val replaced = held.properties.mapNotNull { it.positionId }.filter { it in visible }.distinct()
        val replacedByDate = if (replaced.isEmpty()) emptyMap()
        else figures.totals(ws.workspaceId, replaced, series.firstOrNull()?.date?.minusDays(1), null).associate { it.date to it.value }
        var lastReplaced = BigDecimal.ZERO
        val points = series.map { p ->
            replacedByDate[p.date]?.let { lastReplaced = it }
            NetWorthPoint(p.date, p.value - lastReplaced, money(onDate.realEstateOn(p.date)), money(onDate.debtOn(p.date)))
        }

        val financialLines = lines.filter { it.positionId !in replaced }
        val financial = summary.value - lines.filter { it.positionId in replaced }.fold(BigDecimal.ZERO) { a, l -> a + l.value }
        // A property bought after the end date is not listed.
        val properties = onDate.properties(end).filter { end == today || it.value.signum() != 0 }.sortedByDescending { it.value }
        val loans = onDate.loans(end).filter { it.value.signum() > 0 }.sortedByDescending { it.value }
        val re = properties.fold(BigDecimal.ZERO) { a, i -> a + i.value }
        val debt = loans.fold(BigDecimal.ZERO) { a, i -> a + i.value }
        val gross = financial + re

        val byClass = dashboards.allocation(financialLines) { it.assetClassCode to it.assetClassId }.map { it.copy(weight = null) } +
            listOfNotNull(if (re.signum() > 0) Allocation("PROPERTIES", null, re, null) else null)
        val total = byClass.fold(BigDecimal.ZERO) { a, i -> a + i.value }
        val allocation = byClass.map { it.copy(weight = if (total.signum() > 0) it.value.divide(total, mc) else null) }.sortedByDescending { it.value }

        return NetWorth(true, true, financial, re, debt, gross, gross - debt, properties, loans, replaced, allocation, points)
    }

    companion object {
        /**
         * Value of a whole property on a past or present date: the latest valuation on or before it, else the earliest one
         * (a property without an acquisition date is taken as held over the whole history); nothing before its acquisition.
         */
        fun historicalValue(date: LocalDate, acquisitionDate: LocalDate?, valuations: List<Valuation>): Double {
            if (acquisitionDate != null && date.isBefore(acquisitionDate)) return 0.0
            val anchor = valuations.filter { !it.date.isAfter(date) }.maxByOrNull { it.date } ?: valuations.minByOrNull { it.date }
            return anchor?.value ?: 0.0
        }
    }
}
