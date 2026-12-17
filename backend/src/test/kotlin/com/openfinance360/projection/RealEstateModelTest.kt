package com.openfinance360.projection

import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RealEstateModelTest {
    private val start = LocalDate.of(2025, 1, 15)
    private fun near(expected: Double, actual: Double, tolerance: Double = 0.01) =
        assertTrue(kotlin.math.abs(expected - actual) <= tolerance, "expected $expected, got $actual")

    @Test
    fun `constant instalment of an amortising loan`() {
        // 200 000 at 3.6 % over 20 years: 1 170.22 a month.
        assertEquals(BigDecimal("1170.22"), LoanSchedule.instalment(BigDecimal(200_000), BigDecimal("0.036"), 240))
        // Interest-free: the principal split evenly.
        assertEquals(BigDecimal("312.50"), LoanSchedule.instalment(BigDecimal(15_000), BigDecimal.ZERO, 48))
    }

    @Test
    fun `schedule repays the whole principal on the last instalment`() {
        val rows = LoanSchedule.schedule(BigDecimal(200_000), BigDecimal("0.036"), 240, start, BigDecimal("30"))
        assertEquals(240, rows.size)
        assertEquals(start.plusMonths(1), rows.first().date)
        assertEquals(BigDecimal("600.00"), rows.first().interest)
        assertEquals(BigDecimal("570.22"), rows.first().principal)
        assertEquals(0, rows.last().balance.signum())
        assertEquals(BigDecimal(200_000).setScale(2), rows.sumOf { it.principal })
        // Total interest of about 80 853 (240 × 1 170.22 − 200 000), up to the rounding of the last instalment.
        near(240 * 1170.22 - 200_000, rows.sumOf { it.interest }.toDouble(), 1.0)
        assertEquals(BigDecimal("7200.00"), rows.sumOf { it.insurance })
        assertEquals(BigDecimal("1200.22"), rows.first().cash)
    }

    @Test
    fun `balance before release, before the first instalment and after`() {
        val p = BigDecimal(10_000)
        val rows = LoanSchedule.schedule(p, BigDecimal("0.05"), 12, start)
        assertEquals(BigDecimal.ZERO, LoanSchedule.balanceOn(start.minusDays(1), start, p, rows))
        assertEquals(p, LoanSchedule.balanceOn(start.plusDays(10), start, p, rows))
        assertEquals(rows[2].balance, LoanSchedule.balanceOn(start.plusMonths(3).plusDays(5), start, p, rows))
        assertEquals(0, LoanSchedule.balanceOn(start.plusYears(2), start, p, rows).signum())
    }

    @Test
    fun `early repayment shortens the loan or lowers the instalment`() {
        val p = BigDecimal(100_000)
        val rate = BigDecimal("0.03")
        val base = LoanSchedule.schedule(p, rate, 120, start)
        val date = start.plusMonths(24)
        val shorter = LoanSchedule.schedule(p, rate, 120, start, prepayments = listOf(Prepayment(date, BigDecimal(30_000), PrepaymentMode.REDUCE_DURATION, BigDecimal(500))))
        assertTrue(shorter.size < 120, "ends earlier: ${shorter.size}")
        assertEquals(base.first().instalment, shorter[30].instalment)
        assertEquals(BigDecimal("30000"), shorter[23].prepayment.stripTrailingZeros().let { BigDecimal(it.toPlainString()) })
        assertEquals(BigDecimal(500), shorter[23].fees)
        assertEquals(0, shorter.last().balance.signum())

        val lower = LoanSchedule.schedule(p, rate, 120, start, prepayments = listOf(Prepayment(date, BigDecimal(30_000), PrepaymentMode.REDUCE_INSTALMENT)))
        assertEquals(120, lower.size)
        assertTrue(lower[30].instalment < base[30].instalment)
        assertEquals(0, lower.last().balance.signum())
        assertTrue(lower.sumOf { it.interest } < base.sumOf { it.interest })
        assertTrue(shorter.sumOf { it.interest } < lower.sumOf { it.interest })

        // Repaying more than is due closes the loan.
        val closed = LoanSchedule.schedule(p, rate, 120, start, prepayments = listOf(Prepayment(date, BigDecimal(1_000_000), PrepaymentMode.REDUCE_DURATION)))
        assertEquals(24, closed.size)
        assertEquals(0, closed.last().balance.signum())
    }

    @Test
    fun `property value grows from the latest valuation`() {
        val today = LocalDate.of(2026, 12, 17)
        val values = listOf(Valuation(LocalDate.of(2024, 6, 1), 300_000.0), Valuation(LocalDate.of(2026, 1, 1), 320_000.0))
        // Today: the latest valuation as entered.
        assertEquals(320_000.0, PropertyModel.valueOn(today, today, null, values, 0.02))
        // In 10 years, grown from today.
        near(320_000 * Math.pow(1.02, 10.0), PropertyModel.valueOn(today.plusYears(10), today, null, values, 0.02), 50.0)
        // A future valuation is an anchor too.
        val withFuture = values + Valuation(LocalDate.of(2030, 1, 1), 400_000.0)
        assertEquals(400_000.0, PropertyModel.valueOn(LocalDate.of(2030, 1, 1), today, null, withFuture, 0.02))
        // Bought in 2028: nothing before, its price at the purchase.
        val future = listOf(Valuation(LocalDate.of(2028, 3, 1), 250_000.0))
        assertEquals(0.0, PropertyModel.valueOn(LocalDate.of(2027, 12, 1), today, LocalDate.of(2028, 3, 1), future, 0.02))
        assertEquals(250_000.0, PropertyModel.valueOn(LocalDate.of(2028, 3, 1), today, LocalDate.of(2028, 3, 1), future, 0.02))
    }

    @Test
    fun `rental figures`() {
        // 1 000 a month, 5 % vacancy, 7 % management, 2 400 of yearly charges.
        val r = PropertyModel.rental(1000.0, 5.0, 7.0, 2400.0)
        near(12_000.0, r.grossRent)
        near(600.0, r.vacancy)
        near(798.0, r.management)
        near(12_000 - 600 - 798 - 2400.0, r.net)
        near(12_000 * 1.02, PropertyModel.rental(1000.0, 0.0, 0.0, 0.0, 0.02, 1.0).grossRent)
    }

    @Test
    fun `loan and rent flows are not counted as paid in`() {
        val cash = ProjectedPosition(1, "CASH", ProjectionKind.RATE, 10_000.0)
        val today = LocalDate.of(2026, 12, 17)
        val flows = listOf(
            ProjectedFlow(null, 1, 500.0, 1, today.plusMonths(1), paidIn = false),
            ProjectedFlow(1, null, 100.0, 1, today.plusMonths(1)),
        )
        val pts = ProjectionEngine.run(today, 1, Scenario.CENTRAL, listOf(cash), flows)
        near(10_000 - 12 * 500.0 + 12 * 100.0, pts.last().total)
        near(1200.0, pts.last().contributions)
    }
}
