package com.openfinance360.projection

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertTrue

class ProjectionPlanEngineTest {
    private val start = LocalDate.of(2026, 12, 17)
    private fun near(expected: Double, actual: Double, tolerance: Double = 0.5) =
        assertTrue(kotlin.math.abs(expected - actual) <= tolerance, "expected $expected, got $actual")

    private fun cash(id: Long, v: Double) = ProjectedPosition(id, "CASH", ProjectionKind.RATE, v)

    @Test
    fun `a plan skips the years replaced by a DCA per year`() {
        val plan = ProjectedFlow(1, null, 100.0, 1, start.plusMonths(1), skipYears = setOf(2028))
        val pts = ProjectionEngine.run(start, 3, Scenario.CENTRAL, listOf(cash(1, 0.0)), listOf(plan))
        near(1200.0, pts[1].total)
        // From 17 January to 17 December 2028: none of the 2028 occurrences is paid.
        near(1200.0, pts[2].total)
        near(2400.0, pts[3].total)
    }

    @Test
    fun `an event without a position is spread over the wealth in proportion to the values`() {
        val car = ProjectedFlow(null, null, -20_000.0, 12, LocalDate.of(2030, 3, 1), LocalDate.of(2030, 3, 1), prorata = true)
        val pts = ProjectionEngine.run(start, 5, Scenario.CENTRAL, listOf(cash(1, 75_000.0), cash(2, 25_000.0)), listOf(car))
        near(60_000.0, pts[5].byPosition.getValue(1))
        near(20_000.0, pts[5].byPosition.getValue(2))
        near(-20_000.0, pts[5].contributions)
        // An expense cannot take more than the wealth.
        val big = car.copy(amount = -1_000_000.0)
        near(0.0, ProjectionEngine.run(start, 5, Scenario.CENTRAL, listOf(cash(1, 75_000.0)), listOf(big)).last().total)
        // An income goes in the same proportions.
        val gift = car.copy(amount = 10_000.0)
        near(82_500.0, ProjectionEngine.run(start, 5, Scenario.CENTRAL, listOf(cash(1, 75_000.0), cash(2, 25_000.0)), listOf(gift)).last().byPosition.getValue(1))
    }

    @Test
    fun `one-off expenses lower the capital the year they are paid, contributions are cumulative`() {
        fun expense(amount: Double, date: LocalDate, from: Long?) =
            if (from == null) ProjectedFlow(null, null, -amount, 12, date, date, prorata = true) else ProjectedFlow(null, from, amount, 12, date, date)
        for (from in listOf(null, 1L)) {
            val flows = listOf(expense(16_000.0, LocalDate.of(2027, 1, 1), from), expense(15_000.0, LocalDate.of(2029, 1, 1), from))
            val pts = ProjectionEngine.run(start, 4, Scenario.CENTRAL, listOf(cash(1, 100_000.0)), flows)
            listOf(100_000.0, 84_000.0, 84_000.0, 69_000.0, 69_000.0).forEachIndexed { i, v -> near(v, pts[i].total) }
            listOf(0.0, -16_000.0, -16_000.0, -31_000.0, -31_000.0).forEachIndexed { i, v -> near(v, pts[i].contributions) }
        }
    }

    @Test
    fun `an overdrawn line neither pays an expense nor is reset by it`() {
        val day = LocalDate.of(2027, 3, 1)
        val lines = listOf(cash(1, 50_000.0), cash(2, -1_000.0))
        // Spread over the wealth: all of it comes out of the line that holds money.
        val spread = ProjectionEngine.run(start, 1, Scenario.CENTRAL, lines, listOf(ProjectedFlow(null, null, -16_000.0, 12, day, day, prorata = true))).last()
        near(34_000.0, spread.byPosition.getValue(1))
        near(-1_000.0, spread.byPosition.getValue(2))
        near(-16_000.0, spread.contributions)
        // Out of the overdrawn line: nothing to take.
        val direct = ProjectionEngine.run(start, 1, Scenario.CENTRAL, lines, listOf(ProjectedFlow(null, 2, 16_000.0, 12, day, day))).last()
        near(49_000.0, direct.total)
        near(0.0, direct.contributions)
        // A deposit reduces the overdraft.
        val deposit = ProjectionEngine.run(start, 1, Scenario.CENTRAL, lines, listOf(ProjectedFlow(2, null, 300.0, 12, day, day))).last()
        near(-700.0, deposit.byPosition.getValue(2))
    }
}
