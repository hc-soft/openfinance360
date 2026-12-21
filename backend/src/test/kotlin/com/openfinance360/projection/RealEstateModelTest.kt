package com.openfinance360.projection

import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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
    fun `dated changes - duration extended in 2007, rate renegotiated in 2015`() {
        // Mortgage of 2004: 147 760 over 240 months at 4.7 %; 264 months from 2007; 2.15 % from 2015, same end date.
        val p = BigDecimal(147_760)
        val s0 = LocalDate.of(2004, 7, 5)
        val rows = LoanSchedule.schedule(
            p, BigDecimal("0.047"), 240, s0,
            changes = listOf(
                LoanTermsChange(LocalDate.of(2007, 7, 5), effect = LoanChangeEffect.SET_DURATION, durationMonths = 264),
                LoanTermsChange(LocalDate.of(2015, 7, 5), rate = BigDecimal("0.0215"), fees = BigDecimal(800)),
            ),
            strict = true,
        )
        val first = LoanSchedule.instalment(p, BigDecimal("0.047"), 240)
        assertEquals(BigDecimal("950.83"), first)
        assertEquals(first, rows[34].instalment)
        // From the 36th instalment (5 July 2007): the capital due over the remaining 229 months, same rate.
        val extended = LoanSchedule.instalment(rows[34].balance, BigDecimal("0.047"), 264 - 35)
        assertEquals(extended, rows[35].instalment)
        assertTrue(extended < first)
        assertEquals(BigDecimal("0.047"), rows[130].rate)
        // From the 132nd (5 July 2015): 2.15 % on the capital due, the end date kept, the renegotiation fees paid then.
        assertEquals(BigDecimal("0.0215"), rows[131].rate)
        assertEquals(LoanSchedule.instalment(rows[130].balance, BigDecimal("0.0215"), 264 - 131), rows[131].instalment)
        assertTrue(rows[131].instalment < extended)
        assertEquals(BigDecimal(800), rows[131].fees)
        assertEquals(264, rows.size)
        assertEquals(s0.plusMonths(264), rows.last().date)
        assertEquals(0, rows.last().balance.signum())
        assertEquals(p.setScale(2), rows.sumOf { it.principal })
        // Cheaper than keeping 4.7 % to the end.
        val noRenegotiation = LoanSchedule.schedule(p, BigDecimal("0.047"), 240, s0, changes = listOf(LoanTermsChange(LocalDate.of(2007, 7, 5), effect = LoanChangeEffect.SET_DURATION, durationMonths = 264)))
        assertTrue(rows.sumOf { it.interest } < noRenegotiation.sumOf { it.interest })
        assertEquals(264, noRenegotiation.size)
        // The balance just before a change is the same with or without it.
        assertEquals(noRenegotiation[130].balance, rows[130].balance)
    }

    @Test
    fun `new instalment or kept instalment sets the duration`() {
        val p = BigDecimal(100_000)
        val rate = BigDecimal("0.04")
        val base = LoanSchedule.schedule(p, rate, 120, start)
        val date = start.plusMonths(24)
        // A lower instalment: longer loan, the instalment as typed.
        val lower = LoanSchedule.schedule(p, rate, 120, start, changes = listOf(LoanTermsChange(date, effect = LoanChangeEffect.SET_INSTALMENT, instalment = BigDecimal(700))), strict = true)
        assertEquals(BigDecimal("700.00"), lower[30].instalment)
        assertTrue(lower.size > 120, "longer: ${lower.size}")
        assertEquals(LoanSchedule.monthsToRepay(base[22].balance, rate, BigDecimal(700))!! + 23, lower.size)
        assertEquals(0, lower.last().balance.signum())
        assertTrue(lower.last().instalment <= BigDecimal(700))
        // A lower rate keeping the instalment: shorter loan.
        val kept = LoanSchedule.schedule(p, rate, 120, start, changes = listOf(LoanTermsChange(date, rate = BigDecimal("0.02"), effect = LoanChangeEffect.KEEP_INSTALMENT)), strict = true)
        assertEquals(base[0].instalment, kept[50].instalment)
        assertTrue(kept.size < 120, "shorter: ${kept.size}")
        assertEquals(0, kept.last().balance.signum())
        // New insurance from the change.
        val ins = LoanSchedule.schedule(p, rate, 120, start, BigDecimal(30), changes = listOf(LoanTermsChange(date, insuranceMonthly = BigDecimal(12))))
        assertEquals(BigDecimal("30.00"), ins[22].insurance)
        assertEquals(BigDecimal("12.00"), ins[23].insurance)
        assertEquals(base[60].instalment, ins[60].instalment)
        // Too low an instalment, or a duration already elapsed, is refused when strict and bent otherwise.
        val tooLow = listOf(LoanTermsChange(date, effect = LoanChangeEffect.SET_INSTALMENT, instalment = BigDecimal(100)))
        assertEquals("instalment_too_low", assertFailsWith<LoanChangeException> { LoanSchedule.schedule(p, rate, 120, start, changes = tooLow, strict = true) }.code)
        assertEquals(LoanSchedule.MAX_MONTHS, LoanSchedule.schedule(p, rate, 120, start, changes = tooLow).size)
        val elapsed = listOf(LoanTermsChange(date, effect = LoanChangeEffect.SET_DURATION, durationMonths = 12))
        assertEquals("invalid_duration", assertFailsWith<LoanChangeException> { LoanSchedule.schedule(p, rate, 120, start, changes = elapsed, strict = true) }.code)
        val bent = LoanSchedule.schedule(p, rate, 120, start, changes = elapsed)
        assertEquals(24, bent.size)
        assertEquals(0, bent.last().balance.signum())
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
