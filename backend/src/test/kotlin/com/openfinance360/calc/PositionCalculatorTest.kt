package com.openfinance360.calc

import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PositionCalculatorTest {
    private fun d(s: String) = LocalDate.parse(s)
    private fun bd(s: String) = BigDecimal(s)
    private fun assertAmount(expected: String, actual: BigDecimal?, scale: Int = 2) =
        assertEquals(bd(expected).setScale(scale, RoundingMode.HALF_EVEN), actual?.setScale(scale, RoundingMode.HALF_EVEN))

    @Test
    fun `market price value is quantity times last known price`() {
        val input = PositionInput(
            ValuationMode.MARKET_PRICE,
            operations = listOf(CalcOperation(d("2026-01-05"), type = OpType.DEPOSIT, amount = bd("1000"), quantity = bd("10"))),
            prices = mapOf(d("2026-01-05") to bd("100"), d("2026-01-06") to bd("110")),
        )
        val rows = PositionCalculator.daily(input, null, d("2026-01-08"))
        assertEquals(4, rows.size)
        assertAmount("1100", rows.last().value)       // weekend/holiday reuses the last price
        assertAmount("100", rows.last().cumulativeGain)
        assertAmount("1000", rows.last().cumulativeNetDeposits)
        val s = PositionCalculator.summary(input, d("2026-01-08"))
        assertAmount("0.10", s.twr, 4)
        assertAmount("100", s.unrealisedGain)
    }

    @Test
    fun `a large deposit does not distort time-weighted return`() {
        val input = PositionInput(
            ValuationMode.MARKET_PRICE,
            operations = listOf(
                CalcOperation(d("2026-01-01"), type = OpType.DEPOSIT, amount = bd("1000"), quantity = bd("10")),
                CalcOperation(d("2026-01-03"), type = OpType.DEPOSIT, amount = bd("1100"), quantity = bd("10")),
            ),
            prices = mapOf(d("2026-01-01") to bd("100"), d("2026-01-02") to bd("110"), d("2026-01-04") to bd("121")),
        )
        val rows = PositionCalculator.daily(input, null, d("2026-01-04"))
        assertAmount("0", rows[2].dailyGain)
        assertAmount("220", rows[3].dailyGain)
        val s = PositionCalculator.summary(input, d("2026-01-04"))
        assertAmount("2420", s.value)
        assertAmount("320", s.totalGain)
        assertAmount("0.21", s.twr, 4)
        // gain over a period = sum of daily gains
        assertAmount("320", rows.fold(BigDecimal.ZERO) { a, r -> a + r.dailyGain })
    }

    @Test
    fun `daily interest accrues rate over 365 from the value date`() {
        val input = PositionInput(
            ValuationMode.BALANCE, InterestMethod.DAILY,
            operations = listOf(CalcOperation(d("2026-01-01"), d("2026-01-01"), OpType.DEPOSIT, bd("36500"))),
            rates = listOf(CalcRate(d("2025-01-01"), null, bd("0.01"))),
        )
        val last = PositionCalculator.daily(input, null, d("2026-01-10")).last()
        assertAmount("10", last.accruedInterest)
        assertAmount("36510", last.value)
        assertTrue(last.estimated)
    }

    @Test
    fun `value date later than operation date delays interest`() {
        val input = PositionInput(
            ValuationMode.BALANCE, InterestMethod.DAILY,
            operations = listOf(CalcOperation(d("2026-01-01"), d("2026-01-04"), OpType.DEPOSIT, bd("36500"))),
            rates = listOf(CalcRate(d("2025-01-01"), null, bd("0.01"))),
        )
        assertAmount("7", PositionCalculator.daily(input, null, d("2026-01-10")).last().accruedInterest)
    }

    @Test
    fun `fortnight rule for regulated savings`() {
        val input = PositionInput(
            ValuationMode.BALANCE, InterestMethod.FORTNIGHT,
            operations = listOf(
                CalcOperation(d("2026-01-10"), type = OpType.DEPOSIT, amount = bd("2400")),
                CalcOperation(d("2026-02-20"), type = OpType.WITHDRAWAL, amount = bd("-1200")),
            ),
            rates = listOf(CalcRate(d("2025-08-01"), null, bd("0.03"))),
        )
        val rows = PositionCalculator.daily(input, null, d("2026-02-28")).associateBy { it.date }
        assertAmount("0", rows[d("2026-01-15")]!!.accruedInterest)     // deposit earns from the next fortnight
        assertAmount("3", rows[d("2026-01-31")]!!.accruedInterest)     // 2400 × 3 % / 24
        assertAmount("6", rows[d("2026-02-15")]!!.accruedInterest)
        assertAmount("7.5", rows[d("2026-02-28")]!!.accruedInterest)   // withdrawal stops earning from 16 Feb
    }

    @Test
    fun `credited interest replaces the estimate`() {
        val input = PositionInput(
            ValuationMode.BALANCE, InterestMethod.DAILY,
            operations = listOf(
                CalcOperation(d("2025-12-01"), type = OpType.DEPOSIT, amount = bd("36500")),
                CalcOperation(d("2026-01-05"), d("2025-12-31"), OpType.INTEREST, bd("31")),
            ),
            rates = listOf(CalcRate(d("2025-01-01"), null, bd("0.01"))),
        )
        val rows = PositionCalculator.daily(input, null, d("2026-01-10")).associateBy { it.date }
        assertAmount("35", rows[d("2026-01-04")]!!.accruedInterest)    // still estimated
        val after = rows[d("2026-01-10")]!!
        // 1 to 10 January only, on the balance including the credited interest
        assertAmount("10.01", after.accruedInterest)
        assertAmount("36541.01", after.value)
    }

    @Test
    fun `rate changes apply from their effective date`() {
        val input = PositionInput(
            ValuationMode.BALANCE, InterestMethod.DAILY,
            operations = listOf(CalcOperation(d("2026-01-01"), type = OpType.DEPOSIT, amount = bd("36500"))),
            rates = listOf(CalcRate(d("2025-01-01"), null, bd("0.01")), CalcRate(d("2026-01-06"), null, bd("0.02"))),
        )
        assertAmount("15", PositionCalculator.daily(input, null, d("2026-01-10")).last().accruedInterest)
    }

    @Test
    fun `statement sets the balance and the difference is a gain`() {
        val input = PositionInput(
            ValuationMode.BALANCE,
            operations = listOf(
                CalcOperation(d("2026-01-01"), type = OpType.DEPOSIT, amount = bd("1000")),
                CalcOperation(d("2026-03-31"), type = OpType.VALUATION, amount = bd("1050")),
                CalcOperation(d("2026-04-02"), type = OpType.DEPOSIT, amount = bd("100")),
            ),
        )
        val rows = PositionCalculator.daily(input, null, d("2026-04-02")).associateBy { it.date }
        assertAmount("50", rows[d("2026-03-31")]!!.dailyGain)
        assertAmount("1150", rows[d("2026-04-02")]!!.value)
        assertAmount("50", rows[d("2026-04-02")]!!.cumulativeGain)
    }

    @Test
    fun `transfers are internal flows`() {
        val out = CalcOperation(d("2026-02-01"), type = OpType.TRANSFER, amount = bd("-500"), transferId = "t1")
        val input = PositionInput(
            ValuationMode.BALANCE,
            operations = listOf(CalcOperation(d("2026-01-01"), type = OpType.DEPOSIT, amount = bd("1000")), out),
        )
        val row = PositionCalculator.daily(input, null, d("2026-02-01")).last()
        assertAmount("-500", row.netFlow)
        assertAmount("0", row.externalFlow)
        assertAmount("0", row.dailyGain)
        assertAmount("500", row.cumulativeNetDeposits)
    }

    @Test
    fun `income on a market-price position counts in its gain`() {
        val input = PositionInput(
            ValuationMode.MARKET_PRICE,
            operations = listOf(
                CalcOperation(d("2026-01-01"), type = OpType.DEPOSIT, amount = bd("2000"), quantity = bd("10")),
                CalcOperation(d("2026-04-01"), type = OpType.DIVIDEND, amount = bd("30")),
            ),
            prices = mapOf(d("2026-01-01") to bd("200")),
        )
        val s = PositionCalculator.summary(input, d("2026-04-01"))
        assertAmount("30", s.totalGain)
        assertAmount("30", s.income)
    }

    @Test
    fun `income paid to another position through a linked transfer is not counted twice`() {
        val input = PositionInput(
            ValuationMode.MARKET_PRICE,
            operations = listOf(
                CalcOperation(d("2026-01-01"), type = OpType.DEPOSIT, amount = bd("2000"), quantity = bd("10")),
                CalcOperation(d("2026-04-01"), type = OpType.DIVIDEND, amount = bd("30"), transferId = "x"),
                CalcOperation(d("2026-04-01"), type = OpType.TRANSFER, amount = bd("-30"), transferId = "x"),
            ),
            prices = mapOf(d("2026-01-01") to bd("200")),
        )
        assertAmount("30", PositionCalculator.summary(input, d("2026-04-01")).totalGain)
    }

    @Test
    fun `realised gain uses the weighted average cost`() {
        val input = PositionInput(
            ValuationMode.MARKET_PRICE,
            operations = listOf(
                CalcOperation(d("2026-01-01"), type = OpType.BUY, amount = bd("1000"), quantity = bd("10")),
                CalcOperation(d("2026-02-01"), type = OpType.BUY, amount = bd("1200"), quantity = bd("10")),
                CalcOperation(d("2026-03-01"), type = OpType.SELL, amount = bd("-650"), quantity = bd("-5")),
            ),
            prices = mapOf(d("2026-03-01") to bd("130")),
        )
        val s = PositionCalculator.summary(input, d("2026-03-01"))
        assertAmount("100", s.realisedGain)
        assertAmount("1650", s.costBasis)
        assertAmount("300", s.unrealisedGain)   // 15 × 130 − 1650
        assertAmount("400", s.totalGain)        // 1950 − 1550
    }

    @Test
    fun `gain share of a withdrawal is pro rata to the gain`() {
        val input = PositionInput(
            ValuationMode.BALANCE,
            operations = listOf(
                CalcOperation(d("2026-01-01"), type = OpType.DEPOSIT, amount = bd("1000")),
                CalcOperation(d("2026-06-30"), type = OpType.VALUATION, amount = bd("1100")),
                CalcOperation(d("2026-07-01"), type = OpType.WITHDRAWAL, amount = bd("-550")),
            ),
        )
        val s = PositionCalculator.summary(input, d("2026-07-01"))
        assertAmount("50", s.withdrawalGainShare)
        assertAmount("450", s.netDeposits)
        assertAmount("100", s.totalGain)
    }

    @Test
    fun `total gain percentage is on the average balance, not on what is left after withdrawals`() {
        val input = PositionInput(
            ValuationMode.BALANCE,
            operations = listOf(
                CalcOperation(d("2026-01-01"), type = OpType.DEPOSIT, amount = bd("10000")),
                CalcOperation(d("2026-01-04"), type = OpType.INTEREST, amount = bd("300")),
                CalcOperation(d("2026-01-05"), type = OpType.WITHDRAWAL, amount = bd("-10250")),
            ),
        )
        // Net deposits are -250. Balances at work: 4 days at 10,000, 1 at 10,300 (withdrawn at the end of the day), 5 at 50.
        val s = PositionCalculator.summary(input, d("2026-01-10"))
        assertAmount("300", s.totalGain)
        assertAmount("0.0593", s.totalGainPct, 4)   // 300 / 5,055
    }

    @Test
    fun `days without a balance do not count in the average`() {
        val input = PositionInput(
            ValuationMode.BALANCE,
            operations = listOf(
                CalcOperation(d("2026-01-01"), type = OpType.DEPOSIT, amount = bd("1000")),
                CalcOperation(d("2026-01-10"), type = OpType.INTEREST, amount = bd("20")),
                CalcOperation(d("2026-01-10"), type = OpType.WITHDRAWAL, amount = bd("-1020")),
            ),
        )
        assertAmount("0.02", PositionCalculator.summary(input, d("2027-01-10")).totalGainPct, 4)
        assertNull(Returns.onAverageBalance(bd("5"), listOf(BigDecimal.ZERO)))
    }

    @Test
    fun `xirr of ten percent over one year`() {
        val r = Returns.xirr(listOf(d("2025-01-01") to bd("-1000"), d("2026-01-01") to bd("1100")))
        assertNotNull(r)
        assertAmount("0.10", r, 4)
        assertNull(Returns.xirr(listOf(d("2025-01-01") to bd("-1000"))))
    }

    @Test
    fun `fortnight boundaries`() {
        assertEquals(d("2026-02-16") to d("2026-02-28"), PositionCalculator.fortnight(d("2026-02-20")))
        assertEquals(d("2026-02-01") to d("2026-02-15"), PositionCalculator.fortnight(d("2026-02-15")))
    }
}
