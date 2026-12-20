package com.openfinance360.projection

import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProjectionEngineTest {
    private val start = LocalDate.of(2026, 12, 14)

    private fun near(expected: Double, actual: Double, tolerance: Double = 0.5) =
        assertTrue(kotlin.math.abs(expected - actual) <= tolerance, "expected $expected, got $actual")

    @Test
    fun `market value compounds the yearly change of each scenario`() {
        val etf = ProjectedPosition(1, "ETF", ProjectionKind.MARKET, 10_000.0, growth = ScenarioValues.pct(2.5, 4.0, 7.0, 9.0))
        val central = ProjectionEngine.run(start, 10, Scenario.CENTRAL, listOf(etf), emptyList())
        assertEquals(11, central.size)
        assertEquals(start.plusYears(10), central.last().date)
        near(10_000 * Math.pow(1.07, 10.0), central.last().total)
        near(10_000 * Math.pow(1.04, 5.0), ProjectionEngine.run(start, 5, Scenario.PRUDENT, listOf(etf), emptyList()).last().total)
        near(10_000 * Math.pow(1.09, 5.0), ProjectionEngine.run(start, 5, Scenario.OPTIMISTIC, listOf(etf), emptyList()).last().total)
        near(10_000 * Math.pow(1.025, 5.0), ProjectionEngine.run(start, 5, Scenario.PESSIMISTIC, listOf(etf), emptyList()).last().total)
    }

    @Test
    fun `yearly fees are taken from the value`() {
        // 7 % a year, 0.75 % contract fee + 0.25 % ongoing charges: (1.07 × 0.99)^10.
        val uc = ProjectedPosition(1, "ETF", ProjectionKind.MARKET, 10_000.0, growth = ScenarioValues.same(0.07), feeRate = 0.01)
        near(10_000 * Math.pow(1.07 * 0.99, 10.0), ProjectionEngine.run(start, 10, Scenario.CENTRAL, listOf(uc), emptyList()).last().total)
        // A balance with fees: the interest is credited on the value left after the fees.
        val fund = ProjectedPosition(2, "BOND", ProjectionKind.RATE, 10_000.0, growth = ScenarioValues.same(0.0), feeRate = 0.01)
        near(9_900.0, ProjectionEngine.run(start, 1, Scenario.CENTRAL, listOf(fund), emptyList()).last().total)
    }

    @Test
    fun `scenarios are ordered percentiles`() {
        assertEquals(listOf(10, 25, 50, 75), Scenario.entries.map { it.percentile })
    }

    @Test
    fun `pessimistic falls back to prudent and never goes above it`() {
        assertEquals(0.02, ScenarioValues.pct(null, 2.0, 5.0, null).of(Scenario.PESSIMISTIC))
        assertEquals(0.05, ScenarioValues.pct(null, null, 5.0, null).of(Scenario.PESSIMISTIC))
        // A class default of 2.5 % under a user's prudent value of 1 %: capped to 1 %.
        val merged = ScenarioValues.pct(null, 1.0, 3.0, null).orElse(ScenarioValues.pct(2.5, 4.0, 7.0, 9.0))
        assertEquals(0.01, merged.of(Scenario.PESSIMISTIC))
        assertEquals(0.09, merged.resolved().optimistic)
    }

    @Test
    fun `prudent and optimistic fall back to central`() {
        val t = ScenarioValues.pct(null, null, 3.0, null)
        assertEquals(0.03, t.of(Scenario.PRUDENT))
        assertEquals(0.03, t.of(Scenario.OPTIMISTIC))
        assertNull(ScenarioValues.NONE.of(Scenario.CENTRAL))
    }

    @Test
    fun `the rate that started last applies, then the long-term rate once every step has ended`() {
        val steps = listOf(
            RateStep(LocalDate.of(2025, 8, 1), null, 0.017),
            RateStep(LocalDate.of(2027, 2, 1), LocalDate.of(2027, 7, 31), 0.026),
        )
        assertEquals(0.017, ProjectionEngine.rateOn(LocalDate.of(2027, 1, 15), steps))
        assertEquals(0.026, ProjectionEngine.rateOn(LocalDate.of(2027, 3, 1), steps))
        // The 2027 step has ended: the open-ended 2025 step applies again.
        assertEquals(0.017, ProjectionEngine.rateOn(LocalDate.of(2027, 9, 1), steps))
        val bonus = listOf(RateStep(LocalDate.of(2026, 1, 1), LocalDate.of(2027, 12, 31), 0.05))
        assertNull(ProjectionEngine.rateOn(LocalDate.of(2028, 1, 15), bonus))
    }

    @Test
    fun `interest is credited at year end, net of charges, and the long-term rate takes over`() {
        val start = LocalDate.of(2026, 12, 31)
        val bonus = ProjectedPosition(
            1, "SAVINGS", ProjectionKind.RATE, 10_000.0,
            steps = listOf(RateStep(LocalDate.of(2026, 1, 1), LocalDate.of(2027, 12, 31), 0.05)),
            growth = ScenarioValues.pct(null, null, 1.0, null), chargesRate = 0.314,
        )
        val pts = ProjectionEngine.run(start, 2, Scenario.CENTRAL, listOf(bonus), emptyList())
        val y1 = 10_000 * (1 + 0.05 * (1 - 0.314))
        near(y1, pts[1].total, 1.0)
        near(y1 * (1 + 0.01 * (1 - 0.314)), pts[2].total, 1.0)
    }

    @Test
    fun `scpi dividends net of charges go to the income destination`() {
        val scpi = ProjectedPosition(1, "SCPI", ProjectionKind.MARKET, 10_000.0, growth = ScenarioValues.pct(null, null, 0.0, null),
            yield = ScenarioValues.pct(null, null, 4.5, null), chargesRate = 0.172, incomeDestinationId = 2)
        val fund = ProjectedPosition(2, "EURO_FUND", ProjectionKind.RATE, 0.0)
        val pts = ProjectionEngine.run(start, 1, Scenario.CENTRAL, listOf(scpi, fund), emptyList())
        near(10_000.0, pts[1].byPosition.getValue(1))
        near(10_000 * 0.045 * (1 - 0.172), pts[1].byPosition.getValue(2), 1.0)
    }

    @Test
    fun `recurring flows move money and count external contributions`() {
        val livret = ProjectedPosition(1, "SAVINGS", ProjectionKind.RATE, 1_000.0)
        val etf = ProjectedPosition(2, "ETF", ProjectionKind.MARKET, 0.0)
        val flows = listOf(
            ProjectedFlow(2, 1, 300.0, 1, start.plusDays(1)), // monthly DCA from the livret
            ProjectedFlow(1, null, 100.0, 1, start.plusDays(1)), // monthly deposit
        )
        val pts = ProjectionEngine.run(start, 1, Scenario.CENTRAL, listOf(livret, etf), flows)
        val end = pts.last()
        assertEquals(1_200.0, end.contributions)
        near(2_200.0, end.total)
        // The livret runs dry in month 5: from then on the DCA only takes what is there.
        near(100.0, end.byPosition.getValue(1))
        near(2_100.0, end.byPosition.getValue(2))
    }

    @Test
    fun `a flow stops after its end date`() {
        val etf = ProjectedPosition(1, "ETF", ProjectionKind.MARKET, 0.0)
        // Every six months from next month, until month 13: months 1, 7 and 13.
        val flows = listOf(ProjectedFlow(1, null, 500.0, 6, start.plusMonths(1), until = start.plusMonths(13)))
        val pts = ProjectionEngine.run(start, 3, Scenario.CENTRAL, listOf(etf), flows)
        assertEquals(1_500.0, pts[2].contributions)
        assertEquals(1_500.0, pts[3].contributions)
    }

    @Test
    fun `annualised return over the price history`() {
        val r = ProjectionService.annualised(
            listOf(LocalDate.of(2016, 1, 1) to BigDecimal("100"), LocalDate.of(2026, 1, 1) to BigDecimal("200")), "YAHOO",
        )!!
        assertEquals(BigDecimal("10.0"), r.years)
        near(0.0718, r.annualReturn.toDouble(), 0.0005)
        assertNull(ProjectionService.annualised(listOf(LocalDate.of(2026, 1, 1) to BigDecimal.ONE, LocalDate.of(2026, 6, 1) to BigDecimal.TEN), "STORED"))
    }
}
