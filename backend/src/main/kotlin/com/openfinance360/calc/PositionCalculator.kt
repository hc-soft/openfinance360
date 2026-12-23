package com.openfinance360.calc

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.LocalDate
import java.util.TreeMap

/**
 * Pure calculation engine for one position: daily values, flows, interest, gains and returns.
 *
 * Rules (INITIAL-PROMPT.md §4.6–4.9):
 * - MARKET_PRICE: value = quantity × last known price. Income (dividend, interest) recorded on the
 *   position without a linked transfer is treated as paid out of the position, so it counts in the gain.
 * - BALANCE: value = last statement balance + later operations + accrued (estimated) interest.
 * - Flows (deposit, withdrawal, transfer, buy, sell) move money and are never a gain.
 * - Daily gain = value(d) − value(d−1) − flow(d); daily return uses deposits at start of day and
 *   withdrawals at end of day; TWR chains daily returns.
 */
object PositionCalculator {
    private val MC = MathContext.DECIMAL64
    private val DAYS_IN_YEAR = BigDecimal(365)
    private val FORTNIGHTS_IN_YEAR = BigDecimal(24)

    fun daily(input: PositionInput, from: LocalDate?, to: LocalDate): List<DailyRow> {
        val ops = input.operations.sortedWith(compareBy({ it.date }, { it.type == OpType.VALUATION }))
        if (ops.isEmpty()) return emptyList()
        val start = from ?: ops.first().date
        val first = ops.first().date
        if (to.isBefore(first)) return emptyList()

        val opsByDate = ops.groupBy { it.date }
        val prices = TreeMap(input.prices)
        val rates = input.rates.sortedBy { it.effectiveDate }
        val interest = if (input.valuationMode == ValuationMode.BALANCE && input.interestMethod != InterestMethod.NONE)
            InterestAccrual(ops, rates, input.interestMethod) else null

        val rows = ArrayList<DailyRow>()
        var quantity = BigDecimal.ZERO
        var balance = BigDecimal.ZERO          // BALANCE mode, without accrued interest
        var cumDeposits = BigDecimal.ZERO
        var prevValue = BigDecimal.ZERO
        var lastTradePrice: BigDecimal? = null
        var costBasis = BigDecimal.ZERO

        var d = first
        while (!d.isAfter(to)) {
            var flow = BigDecimal.ZERO
            var external = BigDecimal.ZERO
            for (op in opsByDate[d].orEmpty()) {
                val q = op.quantity ?: BigDecimal.ZERO
                quantity += q
                if (op.quantity != null && op.quantity.signum() != 0 && op.amount.signum() != 0) {
                    lastTradePrice = op.amount.abs().divide(op.quantity.abs(), MC)
                }
                when {
                    op.type == OpType.VALUATION -> balance = op.amount
                    else -> balance += op.amount
                }
                val f = flowOf(op, input.valuationMode)
                flow += f
                if (op.type in OpType.EXTERNAL || (f.signum() != 0 && op.type in OpType.INCOME)) external += f
                if (op.type in OpType.FLOW && q.signum() >= 0) costBasis += op.amount.max(BigDecimal.ZERO)
            }
            cumDeposits += flow

            val price: BigDecimal?
            val accrued: BigDecimal
            var estimated = false
            val value: BigDecimal
            if (input.valuationMode == ValuationMode.MARKET_PRICE) {
                val known = prices.floorEntry(d)?.value
                price = known ?: lastTradePrice
                if (known == null) estimated = true
                accrued = BigDecimal.ZERO
                value = if (price != null) quantity.multiply(price, MC) else costBasis
            } else {
                price = null
                accrued = interest?.accruedAt(d) ?: BigDecimal.ZERO
                if (accrued.signum() != 0) estimated = true
                value = balance + accrued
            }
            val gain = value - prevValue - flow
            val base = prevValue + flow.max(BigDecimal.ZERO)
            val ret = if (base.signum() > 0) gain.divide(base, MC) else BigDecimal.ZERO

            if (!d.isBefore(start)) {
                rows += DailyRow(
                    date = d,
                    value = value.setScale(4, RoundingMode.HALF_EVEN),
                    quantity = if (input.valuationMode == ValuationMode.MARKET_PRICE) quantity else null,
                    price = price,
                    netFlow = flow,
                    externalFlow = external,
                    cumulativeNetDeposits = cumDeposits,
                    accruedInterest = accrued.setScale(4, RoundingMode.HALF_EVEN),
                    dailyGain = gain.setScale(4, RoundingMode.HALF_EVEN),
                    cumulativeGain = (value - cumDeposits).setScale(4, RoundingMode.HALF_EVEN),
                    dailyReturn = ret.setScale(10, RoundingMode.HALF_EVEN),
                    estimated = estimated,
                )
            }
            prevValue = value
            d = d.plusDays(1)
        }
        return rows
    }

    /** Money in or out of the position for one operation. */
    fun flowOf(op: CalcOperation, mode: ValuationMode): BigDecimal = when {
        op.type in OpType.FLOW -> op.amount
        // Income on a market-price position leaves the position (paid to the holder) unless a
        // linked transfer already moves it to another position.
        mode == ValuationMode.MARKET_PRICE && op.type in OpType.INCOME && op.transferId == null -> op.amount.negate()
        else -> BigDecimal.ZERO
    }

    fun summary(input: PositionInput, asOf: LocalDate): PositionSummary {
        val rows = daily(input, null, asOf)
        val last = rows.lastOrNull()
        val ops = input.operations.filter { !it.date.isAfter(asOf) }.sortedBy { it.date }
        val rowsByDate = rows.associateBy { it.date }

        // Weighted average cost for market-price assets.
        var units = BigDecimal.ZERO
        var cost = BigDecimal.ZERO
        var realised = BigDecimal.ZERO
        var income = BigDecimal.ZERO
        var feesTaxes = BigDecimal.ZERO
        var withdrawalGain = BigDecimal.ZERO
        for (op in ops) {
            val q = op.quantity ?: BigDecimal.ZERO
            if (op.type in OpType.INCOME) income += op.amount
            if (op.type == OpType.FEE || op.type == OpType.TAX) feesTaxes += op.amount.negate()
            if (op.type == OpType.CAPITAL_GAIN && input.valuationMode == ValuationMode.BALANCE) realised += op.amount
            if (input.valuationMode == ValuationMode.MARKET_PRICE) {
                if (q.signum() > 0) {
                    units += q
                    if (op.type in OpType.FLOW) cost += op.amount.abs()
                } else if (q.signum() < 0) {
                    val sold = q.abs()
                    val avg = if (units.signum() > 0) cost.divide(units, MC) else BigDecimal.ZERO
                    val costOut = avg.multiply(sold, MC).min(cost)
                    if (op.type in OpType.FLOW) realised += op.amount.abs() - costOut
                    cost -= costOut
                    units -= sold
                }
            }
            if (op.type == OpType.WITHDRAWAL || (op.type == OpType.TRANSFER && op.amount.signum() < 0)) {
                val before = rowsByDate[op.date.minusDays(1)]
                if (before != null && before.value.signum() > 0) {
                    withdrawalGain += op.amount.abs().multiply(before.cumulativeGain, MC).divide(before.value, MC)
                }
            }
        }
        val value = last?.value ?: BigDecimal.ZERO
        val netDeposits = last?.cumulativeNetDeposits ?: BigDecimal.ZERO
        val totalGain = value - netDeposits
        val costBasis = if (input.valuationMode == ValuationMode.MARKET_PRICE) cost else netDeposits
        val unrealised = if (input.valuationMode == ValuationMode.MARKET_PRICE) value - cost else totalGain - realised
        return PositionSummary(
            value = value,
            quantity = last?.quantity,
            price = last?.price,
            netDeposits = netDeposits,
            costBasis = costBasis.setScale(4, RoundingMode.HALF_EVEN),
            accruedInterest = last?.accruedInterest ?: BigDecimal.ZERO,
            unrealisedGain = unrealised.setScale(4, RoundingMode.HALF_EVEN),
            realisedGain = realised.setScale(4, RoundingMode.HALF_EVEN),
            income = income,
            feesAndTaxes = feesTaxes,
            totalGain = totalGain.setScale(4, RoundingMode.HALF_EVEN),
            withdrawalGainShare = withdrawalGain.setScale(4, RoundingMode.HALF_EVEN),
            totalGainPct = Returns.onAverageBalance(totalGain, rows.map { Returns.balanceAtWork(it.value, it.dailyGain, it.netFlow) }),
            twr = Returns.twr(rows.map { it.dailyReturn }),
            xirr = Returns.xirr(rows.filter { it.netFlow.signum() != 0 }.map { it.date to it.netFlow.negate() } +
                listOfNotNull(last?.let { it.date to it.value })),
        )
    }

    /** Estimated interest of a BALANCE position, accrued since the last credited interest or statement. */
    private class InterestAccrual(
        ops: List<CalcOperation>,
        private val rates: List<CalcRate>,
        private val method: InterestMethod,
    ) {
        private val ops = ops.sortedBy { it.valueDate }
        private val cache = HashMap<LocalDate, BigDecimal>()
        private var runningStart: LocalDate? = null
        private var runningTotal = BigDecimal.ZERO
        private var runningDay: LocalDate? = null

        fun accruedAt(d: LocalDate): BigDecimal = cache.getOrPut(d) {
            val reset = ops.filter { (it.type == OpType.INTEREST || it.type == OpType.VALUATION) && !it.date.isAfter(d) }
                .maxOfOrNull { if (it.type == OpType.INTEREST) it.valueDate else it.date }
            val start = reset?.plusDays(1) ?: ops.first().valueDate
            // An operation that became known since the last call may change earlier days (value dates,
            // fortnight rule): start again from the accrual start in that case.
            val newlyKnown = runningDay != null && ops.any { it.date.isAfter(runningDay!!) && !it.date.isAfter(d) }
            if (newlyKnown || start != runningStart || runningDay == null || runningDay!!.isAfter(d)) {
                runningStart = start
                runningTotal = BigDecimal.ZERO
                runningDay = start.minusDays(1)
            }
            var t = runningDay!!.plusDays(1)
            while (!t.isAfter(d)) {
                runningTotal += dailyInterest(t, d)
                t = t.plusDays(1)
            }
            runningDay = d
            runningTotal
        }

        private fun rateAt(t: LocalDate): BigDecimal =
            rates.lastOrNull { !it.effectiveDate.isAfter(t) && (it.endDate == null || !it.endDate.isBefore(t)) }
                ?.annualRate ?: BigDecimal.ZERO

        /** Balance known at [asOf] (operations dated on or before it), counted by value date up to [t]. */
        private fun balanceFor(asOf: LocalDate, include: (CalcOperation) -> Boolean): BigDecimal {
            var bal = BigDecimal.ZERO
            val valuation = ops.filter { it.type == OpType.VALUATION && !it.date.isAfter(asOf) }.maxByOrNull { it.date }
            if (valuation != null) bal = valuation.amount
            for (op in ops) {
                if (op.type == OpType.VALUATION || op.date.isAfter(asOf)) continue
                if (valuation != null && !op.date.isAfter(valuation.date)) continue
                if (include(op)) bal += op.amount
            }
            return bal
        }

        private fun dailyInterest(t: LocalDate, asOf: LocalDate): BigDecimal {
            val rate = rateAt(t)
            if (rate.signum() == 0) return BigDecimal.ZERO
            return when (method) {
                InterestMethod.DAILY -> {
                    val bal = balanceFor(asOf) { !it.valueDate.isAfter(t) }
                    if (bal.signum() <= 0) BigDecimal.ZERO else bal.multiply(rate, MC).divide(DAYS_IN_YEAR, MC)
                }
                InterestMethod.FORTNIGHT -> {
                    val (fStart, fEnd) = fortnight(t)
                    // Deposits earn from the next fortnight; withdrawals stop earning from the current one.
                    val bal = balanceFor(asOf) {
                        if (it.amount.signum() >= 0) it.valueDate.isBefore(fStart) else !it.valueDate.isAfter(fEnd)
                    }
                    val days = BigDecimal(fEnd.toEpochDay() - fStart.toEpochDay() + 1)
                    if (bal.signum() <= 0) BigDecimal.ZERO
                    else bal.multiply(rate, MC).divide(FORTNIGHTS_IN_YEAR, MC).divide(days, MC)
                }
                InterestMethod.NONE -> BigDecimal.ZERO
            }
        }
    }

    fun fortnight(t: LocalDate): Pair<LocalDate, LocalDate> =
        if (t.dayOfMonth <= 15) t.withDayOfMonth(1) to t.withDayOfMonth(15)
        else t.withDayOfMonth(16) to t.withDayOfMonth(t.lengthOfMonth())
}
