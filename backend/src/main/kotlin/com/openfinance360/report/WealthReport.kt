package com.openfinance360.report

import com.openfinance360.account.AccountService
import com.openfinance360.account.Position
import com.openfinance360.asset.CategoryService
import com.openfinance360.calc.OpType
import com.openfinance360.calc.ValuationMode
import com.openfinance360.common.BadRequestException
import com.openfinance360.dashboard.DashboardService
import com.openfinance360.dashboard.DayTotal
import com.openfinance360.dashboard.Figures
import com.openfinance360.dashboard.NetWorthItem
import com.openfinance360.dashboard.NetWorthService
import com.openfinance360.dashboard.Scope
import com.openfinance360.dashboard.ScopeParams
import com.openfinance360.history.HistoryService
import com.openfinance360.operation.Operation
import com.openfinance360.operation.OperationService
import com.openfinance360.projection.RealEstateService
import com.openfinance360.security.Ws
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.stereotype.Service
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.math.BigDecimal
import java.time.LocalDate

/** As on the dashboard: financial wealth, + real estate, − loans. */
enum class ReportView { FINANCIAL, GROSS, NET }

/**
 * One amount at both dates. [flows] is the money put in (or taken out) between them and [gain] the rest of the change,
 * split into [income] (interest and dividends, estimated accrued interest included), [fees] (fees and taxes, negative)
 * and [capital] (gains and losses in value).
 * [pct] is gain ÷ average balance over the days after the first date; null for current accounts and cards.
 */
data class ReportFigures(
    val fromValue: BigDecimal,
    val toValue: BigDecimal,
    val change: BigDecimal,
    val flows: BigDecimal,
    val gain: BigDecimal,
    val income: BigDecimal,
    val fees: BigDecimal,
    val capital: BigDecimal,
    val pct: BigDecimal?,
)

data class ReportLine(
    val positionId: Long, val accountId: Long, val accountName: String, val assetName: String, val figures: ReportFigures,
)

/** An account, an asset class or a category value (null [id]: positions without a value of the category). */
data class ReportSection(val id: Long?, val name: String?, val figures: ReportFigures, val lines: List<ReportLine>)

/** A property or a loan at both dates (a loan: the capital still due, as a positive amount). */
data class ReportItem(val id: Long, val name: String, val kind: String, val fromValue: BigDecimal, val toValue: BigDecimal)

data class Report(
    val from: LocalDate,
    val to: LocalDate,
    val currency: String,
    val view: ReportView,
    val sections: List<ReportSection>,
    /** Deferred debit cards, apart: their balance is what is still to be debited (negative). */
    val cards: ReportSection?,
    /** Accounts and cards together; its return leaves current accounts and cards out. */
    val financial: ReportFigures,
    /** Empty in the financial view, and when a filter is set: they belong to no account. */
    val properties: List<ReportItem>,
    /** Net view only. */
    val loans: List<ReportItem>,
    val totalFrom: BigDecimal,
    val totalTo: BigDecimal,
    /** The workspace has properties or loans, and whether the filters let them count. */
    val realEstateAvailable: Boolean,
    val realEstateIncluded: Boolean,
    val otherCurrencies: List<String>,
    val pendingRecompute: Int,
)

@Service
class ReportService(
    private val dashboards: DashboardService,
    private val netWorth: NetWorthService,
    private val realEstate: RealEstateService,
    private val accounts: AccountService,
    private val categories: CategoryService,
    private val operations: OperationService,
    private val figures: Figures,
    private val history: HistoryService,
) {
    /** [group]: `account`, `class`, or `category:<id of the dimension>`. Values are those at the end of each date. */
    fun report(ws: Ws, s: Scope, from: LocalDate, to: LocalDate, view: ReportView, group: String): Report {
        val today = history.today(ws.workspaceId)
        val end = minOf(to, today)
        if (!from.isBefore(end)) throw BadRequestException("invalid_period", "The first date must be before the second one, and in the past")

        val selected = dashboards.selected(ws, s)
        val currency = dashboards.currency(ws, s)
        val inCurrency = selected.filter { it.currency == currency }
        val before = figures.latest(ws.workspaceId, inCurrency.map { it.positionId }, from)
        val after = figures.latest(ws.workspaceId, inCurrency.map { it.positionId }, end)

        val held = realEstate.holdings(ws.workspaceId)
        val available = held.properties.isNotEmpty() || held.loans.isNotEmpty()
        val included = netWorth.applies(ws, s)
        val withRealEstate = view != ReportView.FINANCIAL && available && included
        // A position replaced by a property counts once, as real estate.
        val replaced = if (withRealEstate) held.properties.mapNotNull { it.positionId }.toSet() else emptySet()
        val positions = inCurrency.filter { it.positionId !in replaced }

        val types = accounts.list(ws).associate { it.accountId to it.accountTypeCode }
        fun earns(p: Position) = types[p.accountId] !in NO_RETURN
        // Interest and dividends, fees and taxes of each position over the period.
        val split = positions.associate { p ->
            val ops = operations.ofPosition(ws.workspaceId, p.positionId).filter { it.operationDate.isAfter(from) && !it.operationDate.isAfter(end) }
            val units = { o: Operation -> o.quantity != null && o.quantity.signum() != 0 }
            val market = p.valuationMode == ValuationMode.MARKET_PRICE
            // As in the calculation: on a priced asset, income sent to another position by a transfer is not part of its gain.
            val credited = ops.filter { it.operationTypeCode in OpType.INCOME && (!market || it.transferId == null || units(it)) }
            val accrued = (after[p.positionId]?.accruedInterest ?: BigDecimal.ZERO) - (before[p.positionId]?.accruedInterest ?: BigDecimal.ZERO)
            // A fee of a priced asset only lowers its value when it takes units.
            val paid = ops.filter { (it.operationTypeCode == OpType.FEE || it.operationTypeCode == OpType.TAX) && (!market || units(it)) }
            p.positionId to (credited.sumOf { it.amount } + accrued to paid.sumOf { it.amount })
        }
        fun series(ps: List<Position>) = figures.totals(ws.workspaceId, ps.map { it.positionId }, from.plusDays(1), end)
        fun of(ps: List<Position>): ReportFigures {
            val start = ps.sumOf { before[it.positionId]?.value ?: BigDecimal.ZERO }
            val finish = ps.sumOf { after[it.positionId]?.value ?: BigDecimal.ZERO }
            val all = series(ps)
            val earning = ps.filter(::earns)
            val earned: List<DayTotal> = if (earning.size == ps.size) all else series(earning)
            val gain = all.sumOf { it.dailyGain }
            val income = ps.sumOf { split.getValue(it.positionId).first }
            val fees = ps.sumOf { split.getValue(it.positionId).second }
            val pct = if (earning.isEmpty()) null else figures.returnOnAverage(earned.sumOf { it.dailyGain }, earned)
            return ReportFigures(start, finish, finish - start, finish - start - gain, gain, income, fees, gain - income - fees, pct)
        }

        val perPosition = positions.associate { it.positionId to of(listOf(it)) }
        // Positions empty at both dates and without a movement in between say nothing.
        val shown = positions.filter { p ->
            perPosition.getValue(p.positionId).let { f -> listOf(f.fromValue, f.toValue, f.gain, f.flows).any { it.abs() >= CENT } }
        }
        fun section(id: Long?, name: String?, ps: List<Position>) = ReportSection(
            id, name, of(ps),
            ps.map { ReportLine(it.positionId, it.accountId, it.accountName, it.assetName, perPosition.getValue(it.positionId)) }
                .sortedByDescending { it.figures.toValue },
        )

        val (cards, others) = shown.partition { types[it.accountId] == CARD }
        val sections = when {
            group == "account" -> others.groupBy { it.accountId }.map { (id, ps) -> section(id, ps.first().accountName, ps) }
            group == "class" -> others.groupBy { it.assetClassId }.map { (id, ps) -> section(id, null, ps) }
            group.startsWith("category:") -> {
                val dimension = group.substringAfter(':').toLongOrNull() ?: throw BadRequestException("invalid_group", "Unknown grouping")
                val dims = categories.dimensions(ws.workspaceId)
                others.groupBy { p -> p.categoryTagIds.firstOrNull { dims[it] == dimension } }.map { (id, ps) -> section(id, null, ps) }
            }
            else -> throw BadRequestException("invalid_group", "Unknown grouping")
        }.sortedByDescending { it.figures.toValue }

        val financial = of(shown)
        var properties = emptyList<ReportItem>()
        var loans = emptyList<ReportItem>()
        if (withRealEstate) {
            val holdings = netWorth.HoldingsHistory(held, today, figures.latest(ws.workspaceId, inCurrency.map { it.positionId }).mapValues { it.value.value })
            properties = items(holdings.properties(from), holdings.properties(end))
            if (view == ReportView.NET) loans = items(holdings.loans(from), holdings.loans(end))
        }
        fun total(value: (ReportItem) -> BigDecimal, financialValue: BigDecimal) = financialValue + properties.sumOf(value) - loans.sumOf(value)

        return Report(
            from, end, currency, if (withRealEstate) view else ReportView.FINANCIAL, sections,
            if (cards.isEmpty()) null else section(null, null, cards), financial, properties, loans,
            total({ it.fromValue }, financial.fromValue), total({ it.toValue }, financial.toValue),
            available, included,
            selected.map { it.currency }.filter { it != currency }.distinct().sorted(),
            history.pending(ws.workspaceId),
        )
    }

    private fun items(before: List<NetWorthItem>, after: List<NetWorthItem>) = before.zip(after)
        .map { (a, b) -> ReportItem(a.id, a.name, a.kind, a.value, b.value) }
        .filter { it.fromValue.signum() != 0 || it.toValue.signum() != 0 }
        .sortedByDescending { it.toValue }

    private companion object {
        const val CARD = "DEFERRED_CARD"
        /** Current accounts and cards have no return. */
        val NO_RETURN = setOf("CASH", CARD)
        val CENT = BigDecimal("0.005")
    }
}

@RestController
@RequestMapping("/api/v1/reports/wealth")
class ReportController(private val reports: ReportService) {
    /** The wealth on [to] compared with [from]; filters as on the dashboard. */
    @GetMapping
    fun report(
        ws: Ws,
        @ModelAttribute p: ScopeParams,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) from: LocalDate,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) to: LocalDate,
        @RequestParam(defaultValue = "NET") view: ReportView,
        @RequestParam(defaultValue = "account") group: String,
    ) = reports.report(ws, p.scope().copy(from = null, to = null), from, to, view, group)
}
