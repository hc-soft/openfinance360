package com.openfinance360.projection

import java.time.LocalDate
import kotlin.math.max
import kotlin.math.pow

enum class Scenario { PRUDENT, CENTRAL, OPTIMISTIC }

/** One value per scenario; prudent and optimistic fall back to central when not given. */
data class Triple3(val prudent: Double?, val central: Double?, val optimistic: Double?) {
    fun of(s: Scenario): Double? = when (s) {
        Scenario.PRUDENT -> prudent ?: central
        Scenario.CENTRAL -> central
        Scenario.OPTIMISTIC -> optimistic ?: central
    }

    /** Field-by-field: this value where set, else [other]'s. */
    fun orElse(other: Triple3) = Triple3(prudent ?: other.prudent, central ?: other.central, optimistic ?: other.optimistic)

    companion object {
        val NONE = Triple3(null, null, null)
        fun pct(p: Double?, c: Double?, o: Double?) = Triple3(p?.div(100), c?.div(100), o?.div(100))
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
    val growth: Triple3 = Triple3.NONE,
    val yield: Triple3 = Triple3.NONE,
    /** Social charges (and flat tax) withheld on interest and distributions. */
    val chargesRate: Double = 0.0,
    val incomeDestinationId: Long? = null,
)

/** A future flow repeated every [months] months from [next] up to [until] included: +amount into [positionId], and -amount out of [fromPositionId]. */
data class ProjectedFlow(val positionId: Long?, val fromPositionId: Long?, val amount: Double, val months: Int, val next: LocalDate, val until: LocalDate? = null)

data class YearPoint(val date: LocalDate, val total: Double, val contributions: Double, val byGroup: Map<String, Double>, val byPosition: Map<Long, Double>)

/**
 * Month-by-month projection of a set of positions. Deliberately simple and explainable: monthly
 * compounding of the yearly price change, interest accrued monthly and credited on 31 December,
 * distributions net of charges paid monthly, recurring flows applied on their dates.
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
            value[id] = max(0.0, value.getValue(id) + amount)
        }

        var prev = start
        for (m in 1..years * 12) {
            val date = start.plusMonths(m.toLong())
            // Recurring flows due in (prev, date].
            flows.forEachIndexed { i, f ->
                while (!nextFlow[i].isAfter(date)) {
                    if (nextFlow[i].isAfter(prev) && (f.until == null || !nextFlow[i].isAfter(f.until))) {
                        // An outflow cannot take more than the source holds.
                        val available = f.fromPositionId?.let { value[it] } ?: Double.MAX_VALUE
                        val amount = if (f.amount > 0) minOf(f.amount, available) else f.amount
                        add(f.fromPositionId, -amount)
                        add(f.positionId, amount)
                        if (f.fromPositionId == null || f.fromPositionId !in value) contributions += amount
                        if (f.positionId == null || f.positionId !in value) contributions -= amount
                    }
                    nextFlow[i] = nextFlow[i].plusMonths(f.months.toLong())
                }
            }
            val mid = prev.plusDays(15)
            for (p in positions) {
                val v = value.getValue(p.positionId)
                when (p.kind) {
                    ProjectionKind.RATE -> {
                        val rate = rateOn(mid, p.steps) ?: p.growth.of(scenario) ?: 0.0
                        accrued[p.positionId] = accrued.getValue(p.positionId) + v * rate / 12 * (1 - p.chargesRate)
                    }
                    ProjectionKind.MARKET -> {
                        val g = p.growth.of(scenario) ?: 0.0
                        value[p.positionId] = v * (1 + g).pow(1.0 / 12)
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
