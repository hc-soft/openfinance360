package com.openfinance360.dashboard

import com.openfinance360.account.Position
import com.openfinance360.calc.Returns
import com.openfinance360.common.args
import com.openfinance360.common.date
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDate

/** Latest figures of one position (or the latest up to a date), from its stored daily history. */
data class PositionFigures(
    val positionId: Long,
    val date: LocalDate,
    val value: BigDecimal,
    val netDeposits: BigDecimal,
    val totalGain: BigDecimal,
    val accruedInterest: BigDecimal,
    val quantity: BigDecimal?,
    val price: BigDecimal?,
    val estimated: Boolean,
)

/** Sum over a set of positions for one day. */
data class DayTotal(
    val date: LocalDate,
    val value: BigDecimal,
    val flow: BigDecimal,
    val dailyGain: BigDecimal,
    val cumulativeNetDeposits: BigDecimal,
    val cumulativeGain: BigDecimal,
)

enum class Period(val code: String) {
    D1("1D"), W1("1W"), M1("1M"), M3("3M"), M6("6M"), YTD("YTD"), Y1("1Y"), Y3("3Y"), Y5("5Y"), Y10("10Y"), ALL("ALL");

    /** Baseline date: the period covers the days after it. Null = since the beginning. */
    fun start(today: LocalDate): LocalDate? = when (this) {
        D1 -> today.minusDays(1)
        W1 -> today.minusWeeks(1)
        M1 -> today.minusMonths(1)
        M3 -> today.minusMonths(3)
        M6 -> today.minusMonths(6)
        YTD -> today.withDayOfYear(1).minusDays(1)
        Y1 -> today.minusYears(1)
        Y3 -> today.minusYears(3)
        Y5 -> today.minusYears(5)
        Y10 -> today.minusYears(10)
        ALL -> null
    }

    companion object {
        fun of(code: String?): Period = entries.firstOrNull { it.code.equals(code, true) } ?: YTD
    }
}

/** [pct]: gain ÷ average balance over the period. */
data class PeriodGain(val gain: BigDecimal, val pct: BigDecimal?, val twr: BigDecimal?)

@Service
class Figures(private val jdbc: JdbcClient) {
    private val mc = MathContext.DECIMAL64

    fun latest(workspaceId: Long, positionIds: Collection<Long>, asOf: LocalDate? = null): Map<Long, PositionFigures> {
        if (positionIds.isEmpty()) return emptyMap()
        return jdbc.sql(
            """select distinct on (position_id) * from daily_position_value
               where workspace_id = ? and position_id = any(?) and (?::date is null or value_date <= ?) order by position_id, value_date desc""",
        ).args(workspaceId, positionIds.toTypedArray(), asOf, asOf).query { rs, _ ->
            PositionFigures(
                rs.getLong("position_id"), rs.date("value_date"), rs.getBigDecimal("value"), rs.getBigDecimal("cumulative_net_deposits"),
                rs.getBigDecimal("cumulative_gain"), rs.getBigDecimal("accrued_interest"), rs.getBigDecimal("quantity"),
                rs.getBigDecimal("price"), rs.getBoolean("estimated"),
            )
        }.list().associateBy { it.positionId }
    }

    /** Daily totals for a set of positions; a position without a row that day (not started yet) counts as zero. */
    fun totals(workspaceId: Long, positionIds: Collection<Long>, from: LocalDate?, to: LocalDate?): List<DayTotal> {
        if (positionIds.isEmpty()) return emptyList()
        return jdbc.sql(
            """select value_date, sum(value) v, sum(net_deposits) f, sum(daily_gain) g, sum(cumulative_net_deposits) d, sum(cumulative_gain) c
               from daily_position_value where workspace_id = ? and position_id = any(?)
               and (?::date is null or value_date >= ?) and (?::date is null or value_date <= ?)
               group by value_date order by value_date""",
        ).args(workspaceId, positionIds.toTypedArray(), from, from, to, to).query { rs, _ ->
            DayTotal(rs.date("value_date"), rs.getBigDecimal("v"), rs.getBigDecimal("f"), rs.getBigDecimal("g"), rs.getBigDecimal("d"), rs.getBigDecimal("c"))
        }.list()
    }

    /** Totals per group key (class, family, account...) and day. */
    fun totalsBy(workspaceId: Long, positionGroups: Map<Long, String>, from: LocalDate?, to: LocalDate?): Map<String, List<DayTotal>> =
        positionGroups.entries.groupBy({ it.value }, { it.key }).mapValues { (_, ids) -> totals(workspaceId, ids, from, to) }

    /**
     * Gain over a period = sum of daily gains after the baseline date. Percentage = gain ÷ average balance
     * over the days of the period, so that a balance reduced or raised on the way is counted for the time it was there.
     * TWR chains the daily returns of the totals.
     */
    fun periodGain(series: List<DayTotal>, start: LocalDate?): PeriodGain {
        val inPeriod = if (start == null) series else series.filter { it.date.isAfter(start) }
        if (inPeriod.isEmpty()) return PeriodGain(BigDecimal.ZERO, null, null)
        val gain = inPeriod.fold(BigDecimal.ZERO) { a, d -> a + d.dailyGain }
        return PeriodGain(gain, returnOnAverage(gain, inPeriod), twr(series, start))
    }

    /** [gain] ÷ average balance over the days of [series]. */
    fun returnOnAverage(gain: BigDecimal, series: List<DayTotal>): BigDecimal? =
        Returns.onAverageBalance(gain, series.map { Returns.balanceAtWork(it.value, it.dailyGain, it.flow) })

    /** Total gain ÷ average balance since the first operation, per position. */
    fun totalGainPcts(workspaceId: Long, latest: Collection<PositionFigures>, asOf: LocalDate? = null): Map<Long, BigDecimal> {
        if (latest.isEmpty()) return emptyMap()
        // Same daily balance as Returns.balanceAtWork, averaged by the database: the whole history of every position is read.
        val averages = jdbc.sql(
            """select position_id, avg(balance) average from (
                 select position_id, value - daily_gain - least(net_deposits, 0) balance
                 from daily_position_value where workspace_id = ? and position_id = any(?) and (?::date is null or value_date <= ?)) d
               where balance >= ? group by position_id""",
        ).args(workspaceId, latest.map { it.positionId }.toTypedArray(), asOf, asOf, Returns.EMPTY)
            .query { rs, _ -> rs.getLong("position_id") to rs.getBigDecimal("average") }.list().toMap()
        return latest.mapNotNull { f -> averages[f.positionId]?.let { f.positionId to f.totalGain.divide(it, mc) } }.toMap()
    }

    fun twr(series: List<DayTotal>, start: LocalDate?): BigDecimal? {
        var prev = if (start == null) BigDecimal.ZERO else series.lastOrNull { !it.date.isAfter(start) }?.value ?: BigDecimal.ZERO
        var acc = BigDecimal.ONE
        var any = false
        for (d in series) {
            if (start != null && !d.date.isAfter(start)) continue
            val base = prev + d.flow.max(BigDecimal.ZERO)
            if (base.signum() > 0) { acc = acc.multiply(BigDecimal.ONE + d.dailyGain.divide(base, mc), mc); any = true }
            prev = d.value
        }
        return if (any) acc - BigDecimal.ONE else null
    }
}

/** Accrued interest net of social charges: each position at its own rate (asset's, else workspace's). */
fun netAccruedInterest(positions: Collection<Position>, latest: Map<Long, PositionFigures>): BigDecimal =
    positions.fold(BigDecimal.ZERO) { a, p ->
        val accrued = latest[p.positionId]?.accruedInterest ?: BigDecimal.ZERO
        a + accrued.multiply(BigDecimal.ONE - p.socialChargesRate, MathContext.DECIMAL64)
    }
