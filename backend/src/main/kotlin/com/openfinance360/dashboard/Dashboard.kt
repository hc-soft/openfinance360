package com.openfinance360.dashboard

import com.openfinance360.account.AccountService
import com.openfinance360.account.Position
import com.openfinance360.account.PositionService
import com.openfinance360.asset.CategoryService
import com.openfinance360.asset.PriceJob
import com.openfinance360.history.HistoryService
import com.openfinance360.security.Ws
import com.openfinance360.workspace.WorkspaceService
import org.springframework.stereotype.Service
import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDate

data class Scope(
    val currency: String? = null,
    val accountIds: Set<Long> = emptySet(),
    val positionIds: Set<Long> = emptySet(),
    val holderIds: Set<Long> = emptySet(),
    val classIds: Set<Long> = emptySet(),
    val familyIds: Set<Long> = emptySet(),
    val assetIds: Set<Long> = emptySet(),
    val period: String? = null,
    val from: LocalDate? = null,
    /** Category values: a position must match one of the chosen values of each dimension concerned. */
    val tagIds: Set<Long> = emptySet(),
    /** Figures as they stood at the end of this day; null or a later date = today. */
    val to: LocalDate? = null,
)

data class Summary(
    val asOf: LocalDate,
    val currency: String,
    val periodStart: LocalDate?,
    val value: BigDecimal,
    val netDeposits: BigDecimal,
    val totalGain: BigDecimal,
    /** Total gain ÷ average balance since the first operation. */
    val totalGainPct: BigDecimal?,
    val periodGain: PeriodGain,
    val gainsByPeriod: Map<String, PeriodGain>,
    val estimatedInterest: BigDecimal,
    val estimatedInterestNet: BigDecimal,
    /** Currencies of visible positions left out of the totals (v1 does not convert). */
    val otherCurrencies: List<String>,
    val priceWarnings: List<String>,
    val pendingRecompute: Int,
)

data class SeriesPoint(val date: LocalDate, val value: BigDecimal, val netDeposits: BigDecimal, val cumulativeGain: BigDecimal)
data class GroupSeries(val key: String, val label: String?, val points: List<Pair<LocalDate, BigDecimal>>)

data class PositionLine(
    val positionId: Long,
    val accountId: Long,
    val accountName: String,
    val assetId: Long,
    val assetName: String,
    val assetCode: String,
    val assetClassId: Long,
    val assetClassCode: String,
    val familyId: Long?,
    val currency: String,
    val closed: Boolean,
    val value: BigDecimal,
    val netDeposits: BigDecimal,
    val totalGain: BigDecimal,
    val totalGainPct: BigDecimal?,
    val accruedInterest: BigDecimal,
    /** Accrued interest net of the position's social charges rate. */
    val accruedInterestNet: BigDecimal,
    val quantity: BigDecimal?,
    val price: BigDecimal?,
    val estimated: Boolean,
    val weight: BigDecimal?,
    val categoryTagIds: List<Long> = emptyList(),
)

data class Allocation(val key: String, val id: Long?, val value: BigDecimal, val weight: BigDecimal?)

/** Allocation over the values of one category dimension; the item with a null id holds untagged positions. */
data class CategoryAllocation(val dimensionId: Long, val items: List<Allocation>)

data class AssetRow(
    val assetId: Long,
    val assetName: String,
    val assetCode: String,
    val familyId: Long?,
    val positionIds: List<Long>,
    val value: BigDecimal,
    val weight: BigDecimal?,
    val netDeposits: BigDecimal,
    val gains: Map<String, PeriodGain>,
    val totalGain: BigDecimal,
    val totalGainPct: BigDecimal?,
    val twr: BigDecimal?,
)

@Service
class DashboardService(
    private val positions: PositionService,
    private val accounts: AccountService,
    private val figures: Figures,
    private val history: HistoryService,
    private val workspaces: WorkspaceService,
    private val priceJob: PriceJob,
    private val categories: CategoryService,
) {
    private val mc = MathContext.DECIMAL64

    fun currency(ws: Ws, scope: Scope) = scope.currency ?: workspaces.get(ws.workspaceId).defaultCurrency

    /** Visible positions matching the filters (all currencies). */
    fun selected(ws: Ws, s: Scope): List<Position> {
        val holderByAccount = if (s.holderIds.isEmpty()) emptyMap() else accounts.list(ws).associate { it.accountId to it.holderId }
        val tagDims = if (s.tagIds.isEmpty()) emptyMap() else categories.dimensions(ws.workspaceId)
        val wanted = s.tagIds.groupBy { tagDims[it] }.filterKeys { it != null }.values.map { it.toSet() }
        return positions.visible(ws).filter { p ->
            (s.accountIds.isEmpty() || p.accountId in s.accountIds) &&
                (s.positionIds.isEmpty() || p.positionId in s.positionIds) &&
                (s.holderIds.isEmpty() || holderByAccount[p.accountId] in s.holderIds) &&
                (s.classIds.isEmpty() || p.assetClassId in s.classIds) &&
                (s.familyIds.isEmpty() || p.familyId in s.familyIds) &&
                (s.assetIds.isEmpty() || p.assetId in s.assetIds) &&
                wanted.all { tags -> p.categoryTagIds.any { it in tags } }
        }
    }

    private fun inCurrency(ws: Ws, s: Scope) = selected(ws, s).filter { it.currency == currency(ws, s) }

    /** Last day of the figures: the scope's end date, never later than today. */
    fun end(ws: Ws, s: Scope): LocalDate = history.today(ws.workspaceId).let { today -> s.to?.let { minOf(it, today) } ?: today }

    private fun start(ws: Ws, s: Scope): LocalDate? = s.from?.minusDays(1) ?: Period.of(s.period).start(end(ws, s))

    fun summary(ws: Ws, s: Scope): Summary {
        val all = selected(ws, s)
        val cur = currency(ws, s)
        val ps = all.filter { it.currency == cur }
        val ids = ps.map { it.positionId }
        val end = end(ws, s)
        val series = figures.totals(ws.workspaceId, ids, null, end)
        val last = series.lastOrNull()
        val latest = figures.latest(ws.workspaceId, ids, end)
        val accrued = latest.values.fold(BigDecimal.ZERO) { a, f -> a + f.accruedInterest }
        val value = last?.value ?: BigDecimal.ZERO
        val deposits = last?.cumulativeNetDeposits ?: BigDecimal.ZERO
        val gain = value - deposits
        return Summary(
            asOf = last?.date ?: end,
            currency = cur,
            periodStart = start(ws, s),
            value = value,
            netDeposits = deposits,
            totalGain = gain,
            totalGainPct = figures.returnOnAverage(gain, series),
            periodGain = figures.periodGain(series, start(ws, s)),
            gainsByPeriod = Period.entries.associate { it.code to figures.periodGain(series, it.start(end)) },
            estimatedInterest = accrued,
            estimatedInterestNet = netAccruedInterest(ps, latest),
            otherCurrencies = all.map { it.currency }.filter { it != cur }.distinct().sorted(),
            priceWarnings = priceJob.failures(ws.workspaceId).filter { a -> ps.any { it.assetId == a.assetId } }.map { it.code },
            pendingRecompute = history.pending(ws.workspaceId),
        )
    }

    /** Value, net deposits and cumulative gain over the period, downsampled to about 400 points. */
    fun series(ws: Ws, s: Scope): List<SeriesPoint> {
        val ids = inCurrency(ws, s).map { it.positionId }
        val start = start(ws, s)
        val rows = figures.totals(ws.workspaceId, ids, start, end(ws, s))
        return downsample(rows).map { SeriesPoint(it.date, it.value, it.cumulativeNetDeposits, it.cumulativeGain) }
    }

    private fun <T> downsample(rows: List<T>, max: Int = 400): List<T> {
        if (rows.size <= max) return rows
        val step = rows.size.toDouble() / max
        return (0 until max).map { rows[(it * step).toInt()] } + rows.last()
    }

    /** Gain accumulated since the period start, per group (asset class by default). */
    fun gainBy(ws: Ws, s: Scope, group: (Position) -> String): List<GroupSeries> {
        val start = start(ws, s)
        val groups = inCurrency(ws, s).associate { it.positionId to group(it) }
        return figures.totalsBy(ws.workspaceId, groups, start, end(ws, s)).map { (key, rows) ->
            var acc = BigDecimal.ZERO
            val pts = rows.filter { start == null || it.date.isAfter(start) }.map { acc += it.dailyGain; it.date to acc }
            GroupSeries(key, null, downsample(pts))
        }
    }

    fun valueBy(ws: Ws, s: Scope, group: (Position) -> String): List<GroupSeries> {
        val start = start(ws, s)
        val groups = inCurrency(ws, s).associate { it.positionId to group(it) }
        return figures.totalsBy(ws.workspaceId, groups, start, end(ws, s)).map { (key, rows) ->
            GroupSeries(key, null, downsample(rows.map { it.date to it.value }))
        }
    }

    /** Situation per position at the end date (not filtered by period). */
    fun positionLines(ws: Ws, s: Scope, includeClosed: Boolean = false): List<PositionLine> {
        val ps = inCurrency(ws, s)
        val end = end(ws, s)
        val past = end.isBefore(history.today(ws.workspaceId))
        val latest = figures.latest(ws.workspaceId, ps.map { it.positionId }, end)
        val returns = figures.totalGainPcts(ws.workspaceId, latest.values, end)
        val total = latest.values.fold(BigDecimal.ZERO) { a, f -> a + f.value }
        // "Closed" is today's state: on a past date, a position shows if it existed then and was not closed and empty.
        fun shown(p: Position): Boolean {
            if (!past) return includeClosed || !p.closed
            val f = latest[p.positionId] ?: return false
            return includeClosed || !p.closed || f.value.signum() != 0
        }
        return ps.filter(::shown).map { p ->
            val f = latest[p.positionId]
            val v = f?.value ?: BigDecimal.ZERO
            PositionLine(
                p.positionId, p.accountId, p.accountName, p.assetId, p.assetName, p.assetCode, p.assetClassId, p.assetClassCode, p.familyId,
                p.currency, p.closed, v, f?.netDeposits ?: BigDecimal.ZERO, f?.totalGain ?: BigDecimal.ZERO, returns[p.positionId],
                f?.accruedInterest ?: BigDecimal.ZERO, netAccruedInterest(listOf(p), latest), f?.quantity, f?.price, f?.estimated ?: false,
                if (total.signum() > 0) v.divide(total, mc) else null, p.categoryTagIds,
            )
        }.sortedByDescending { it.value }
    }

    /** One allocation per category dimension, over the positions' effective values. */
    fun allocationByCategory(ws: Ws, lines: List<PositionLine>): List<CategoryAllocation> {
        val dims = categories.dimensions(ws.workspaceId)
        return dims.values.distinct().sorted().map { dim ->
            CategoryAllocation(dim, allocation(lines) { l -> l.categoryTagIds.firstOrNull { dims[it] == dim }.let { (it?.toString() ?: "") to it } })
        }
    }

    fun allocation(lines: List<PositionLine>, key: (PositionLine) -> Pair<String, Long?>): List<Allocation> {
        val total = lines.fold(BigDecimal.ZERO) { a, l -> a + l.value }
        return lines.groupBy(key).map { (k, ls) ->
            val v = ls.fold(BigDecimal.ZERO) { a, l -> a + l.value }
            Allocation(k.first, k.second, v, if (total.signum() > 0) v.divide(total, mc) else null)
        }.sortedByDescending { it.value }
    }

    /** Detailed dashboard table: one row per asset, grouping the same asset held in several accounts. */
    fun assetRows(ws: Ws, s: Scope): List<AssetRow> {
        val ps = inCurrency(ws, s)
        val end = end(ws, s)
        val past = end.isBefore(history.today(ws.workspaceId))
        val latest = figures.latest(ws.workspaceId, ps.map { it.positionId }, end)
        val total = latest.values.fold(BigDecimal.ZERO) { a, f -> a + f.value }
        // On a past date, the assets not held yet are left out.
        val held = if (past) ps.filter { it.positionId in latest } else ps
        return held.groupBy { it.assetId }.map { (assetId, group) ->
            val ids = group.map { it.positionId }
            val series = figures.totals(ws.workspaceId, ids, null, end)
            val v = ids.mapNotNull { latest[it]?.value }.fold(BigDecimal.ZERO, BigDecimal::add)
            val d = ids.mapNotNull { latest[it]?.netDeposits }.fold(BigDecimal.ZERO, BigDecimal::add)
            AssetRow(
                assetId, group.first().assetName, group.first().assetCode, group.first().familyId, ids, v,
                if (total.signum() > 0) v.divide(total, mc) else null, d,
                Period.entries.associate { it.code to figures.periodGain(series, it.start(end)) },
                v - d, figures.returnOnAverage(v - d, series), figures.twr(series, start(ws, s)),
            )
        }.sortedByDescending { it.value }
    }
}
