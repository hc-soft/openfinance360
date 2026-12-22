package com.openfinance360.projection

import java.time.LocalDate
import kotlin.math.max
import kotlin.math.pow

/**
 * Four scenarios read as percentiles of the long-run annualised return (a statistical reading, not a forecast):
 * PESSIMISTIC = P10 (9 chances in 10 to do better), PRUDENT = P25, CENTRAL = P50 (median), OPTIMISTIC = P75.
 */
enum class Scenario(val percentile: Int) { PESSIMISTIC(10), PRUDENT(25), CENTRAL(50), OPTIMISTIC(75) }

/**
 * One value per scenario. When not given, prudent and optimistic fall back to central, and pessimistic to prudent;
 * pessimistic never goes above prudent (P10 <= P25), so a pessimistic default cannot exceed a prudent value entered by the user.
 */
data class ScenarioValues(val pessimistic: Double?, val prudent: Double?, val central: Double?, val optimistic: Double?) {
    fun of(s: Scenario): Double? = when (s) {
        Scenario.PESSIMISTIC -> {
            val p = prudent ?: central
            listOfNotNull(pessimistic ?: p, p).minOrNull()
        }
        Scenario.PRUDENT -> prudent ?: central
        Scenario.CENTRAL -> central
        Scenario.OPTIMISTIC -> optimistic ?: central
    }

    /** Field-by-field: this value where set, else [other]'s. */
    fun orElse(other: ScenarioValues) = ScenarioValues(
        pessimistic ?: other.pessimistic, prudent ?: other.prudent, central ?: other.central, optimistic ?: other.optimistic,
    )

    /** The value each scenario uses, fallbacks applied. */
    fun resolved() = ScenarioValues(of(Scenario.PESSIMISTIC), of(Scenario.PRUDENT), of(Scenario.CENTRAL), of(Scenario.OPTIMISTIC))

    companion object {
        val NONE = ScenarioValues(null, null, null, null)
        fun same(v: Double) = ScenarioValues(v, v, v, v)
        /** Percentages, from the pessimistic (P10) to the optimistic (P75) scenario. */
        fun pct(p10: Double?, p25: Double?, p50: Double?, p75: Double?) = ScenarioValues(p10?.div(100), p25?.div(100), p50?.div(100), p75?.div(100))
    }
}

/** A dated rate: from [from] to [to] included (open-ended when null). */
data class RateStep(val from: LocalDate, val to: LocalDate?, val rate: Double)

enum class ProjectionKind {
    /** Balance earning interest from dated rates, credited once a year (livrets, euro funds). */
    RATE,
    /** Value growing with the price, plus distributions (ETF, SCPI, stocks). */
    MARKET,
}

data class ProjectedPosition(
    val positionId: Long,
    val group: String,
    val kind: ProjectionKind,
    val value: Double,
    /** Interest earned but not yet credited (credited at the next year end). */
    val accrued: Double = 0.0,
    val steps: List<RateStep> = emptyList(),
    /** RATE: long-term rate when no step covers the date. MARKET: yearly price change. */
    val growth: ScenarioValues = ScenarioValues.NONE,
    val yield: ScenarioValues = ScenarioValues.NONE,
    /** Social charges (and flat tax) withheld on interest and distributions. */
    val chargesRate: Double = 0.0,
    val incomeDestinationId: Long? = null,
    /** Yearly fees taken from the value (contract management fee, fund ongoing charges), 0.0075 = 0.75 %. */
    val feeRate: Double = 0.0,
)

/**
 * A future flow repeated every [months] months from [next] up to [until] included: +amount into [positionId], and -amount out of [fromPositionId].
 * [paidIn] false: not counted in the amounts paid in (loan instalments, rents). No occurrence falls in [skipYears]
 * (years whose DCA per year replaces the plan). [prorata]: no position given, the amount (positive or negative) is
 * spread over all the positions in proportion to their value on the date.
 */
data class ProjectedFlow(
    val positionId: Long?, val fromPositionId: Long?, val amount: Double, val months: Int, val next: LocalDate, val until: LocalDate? = null,
    val paidIn: Boolean = true, val skipYears: Set<Int> = emptySet(), val prorata: Boolean = false,
)

/** [contributions]: net amount paid in (deposits less withdrawals) since the start of the projection, not over the year. */
data class YearPoint(val date: LocalDate, val total: Double, val contributions: Double, val byGroup: Map<String, Double>, val byPosition: Map<Long, Double>)

/**
 * Month-by-month projection of a set of positions. Deliberately simple and explainable: monthly
 * compounding of the yearly price change, interest accrued monthly and credited on 31 December,
 * distributions net of charges paid monthly, recurring flows applied on their dates, yearly fees taken from the
 * value each month ((1 - fee)^(1/12)).
 */
object ProjectionEngine {
    fun rateOn(date: LocalDate, steps: List<RateStep>): Double? =
        steps.filter { !it.from.isAfter(date) && (it.to == null || !it.to.isBefore(date)) }.maxByOrNull { it.from }?.rate

    fun run(start: LocalDate, years: Int, scenario: Scenario, positions: List<ProjectedPosition>, flows: List<ProjectedFlow>): List<YearPoint> {
        val value = positions.associate { it.positionId to it.value }.toMutableMap()
        val accrued = positions.associate { it.positionId to it.accrued }.toMutableMap()
        val nextFlow = flows.map { it.next }.toMutableList()
        var contributions = 0.0
        val points = mutableListOf(point(start, positions, value, accrued, contributions))

        fun add(id: Long?, amount: Double) {
            if (id == null || id !in value) return
            val v = value.getValue(id)
            // Taking money out never creates an overdraft; a line already overdrawn keeps its balance.
            value[id] = if (amount < 0) max(minOf(v, 0.0), v + amount) else v + amount
        }

        var prev = start
        for (m in 1..years * 12) {
            val date = start.plusMonths(m.toLong())
            // Recurring flows due in (prev, date].
            flows.forEachIndexed { i, f ->
                while (!nextFlow[i].isAfter(date)) {
                    val due = nextFlow[i].isAfter(prev) && (f.until == null || !nextFlow[i].isAfter(f.until)) && nextFlow[i].year !in f.skipYears
                    if (due && f.prorata) {
                        // Overdrawn lines hold nothing to share: they are left as they are.
                        val total = value.values.sumOf { max(0.0, it) }
                        val amount = if (f.amount < 0) max(f.amount, -total) else f.amount
                        val ids = value.keys.toList()
                        for (id in ids) {
                            val share = if (total > 0) max(0.0, value.getValue(id)) / total else 1.0 / ids.size
                            add(id, amount * share)
                        }
                        if (f.paidIn) contributions += if (ids.isEmpty()) 0.0 else amount
                    } else if (due) {
                        // An outflow cannot take more than the source holds.
                        val available = f.fromPositionId?.let { value[it] }?.let { max(0.0, it) } ?: Double.MAX_VALUE
                        val amount = if (f.amount > 0) minOf(f.amount, available) else f.amount
                        add(f.fromPositionId, -amount)
                        add(f.positionId, amount)
                        if (f.paidIn && (f.fromPositionId == null || f.fromPositionId !in value)) contributions += amount
                        if (f.paidIn && (f.positionId == null || f.positionId !in value)) contributions -= amount
                    }
                    nextFlow[i] = nextFlow[i].plusMonths(f.months.toLong())
                }
            }
            val mid = prev.plusDays(15)
            for (p in positions) {
                val v = value.getValue(p.positionId)
                val fees = (1 - p.feeRate).pow(1.0 / 12)
                when (p.kind) {
                    ProjectionKind.RATE -> {
                        val rate = rateOn(mid, p.steps) ?: p.growth.of(scenario) ?: 0.0
                        accrued[p.positionId] = accrued.getValue(p.positionId) + v * rate / 12 * (1 - p.chargesRate)
                        if (p.feeRate > 0) value[p.positionId] = v * fees
                    }
                    ProjectionKind.MARKET -> {
                        val g = p.growth.of(scenario) ?: 0.0
                        value[p.positionId] = v * (1 + g).pow(1.0 / 12) * fees
                        val income = v * (p.yield.of(scenario) ?: 0.0) / 12 * (1 - p.chargesRate)
                        if (income > 0) {
                            val dest = p.incomeDestinationId?.takeIf { it in value } ?: p.positionId
                            value[dest] = value.getValue(dest) + income
                        }
                    }
                }
            }
            // Interest is credited on 31 December (capitalised).
            if (date.year != prev.year) {
                for (p in positions) if (p.kind == ProjectionKind.RATE) {
                    value[p.positionId] = value.getValue(p.positionId) + accrued.getValue(p.positionId)
                    accrued[p.positionId] = 0.0
                }
            }
            if (m % 12 == 0) points += point(date, positions, value, accrued, contributions)
            prev = date
        }
        return points
    }

    private fun point(date: LocalDate, ps: List<ProjectedPosition>, value: Map<Long, Double>, accrued: Map<Long, Double>, contributions: Double): YearPoint {
        val byPosition = ps.associate { it.positionId to value.getValue(it.positionId) + accrued.getValue(it.positionId) }
        val byGroup = ps.groupBy { it.group }.mapValues { (_, g) -> g.sumOf { byPosition.getValue(it.positionId) } }
        return YearPoint(date, byPosition.values.sum(), contributions, byGroup, byPosition)
    }
}
