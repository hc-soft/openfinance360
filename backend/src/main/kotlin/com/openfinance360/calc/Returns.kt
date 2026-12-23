package com.openfinance360.calc

import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.pow

object Returns {
    private val MC = MathContext.DECIMAL64

    /** Time-weighted return: product of (1 + daily return) − 1. */
    fun twr(dailyReturns: List<BigDecimal>): BigDecimal? {
        if (dailyReturns.isEmpty()) return null
        var acc = BigDecimal.ONE
        for (r in dailyReturns) acc = acc.multiply(BigDecimal.ONE + r, MC)
        return acc - BigDecimal.ONE
    }

    /** Daily return from a gain and the capital at work that day (deposits at start, withdrawals at end of day). */
    fun dailyReturn(previousValue: BigDecimal, flow: BigDecimal, gain: BigDecimal): BigDecimal {
        val base = previousValue + flow.max(BigDecimal.ZERO)
        return if (base.signum() > 0) gain.divide(base, MC) else BigDecimal.ZERO
    }

    /** Below one cent a position counts as empty. */
    val EMPTY = BigDecimal("0.01")

    /** Balance that earned the gain of a day: the previous value plus the money added that day (see [dailyReturn]). */
    fun balanceAtWork(value: BigDecimal, gain: BigDecimal, flow: BigDecimal): BigDecimal =
        value - gain - flow.min(BigDecimal.ZERO)

    /**
     * Gain as a share of the average balance: gain ÷ mean of the daily [balances] at work. Days without a balance
     * (before the first deposit, once emptied) are left out. Unlike gain ÷ net deposits, it keeps its meaning after withdrawals.
     */
    fun onAverageBalance(gain: BigDecimal, balances: List<BigDecimal>): BigDecimal? {
        val held = balances.filter { it >= EMPTY }
        if (held.isEmpty()) return null
        val average = held.fold(BigDecimal.ZERO, BigDecimal::add).divide(BigDecimal(held.size), MC)
        return gain.divide(average, MC)
    }

    /**
     * Money-weighted return (XIRR), annualised. Cash flows from the investor's point of view:
     * negative = money invested, positive = money received (the final value is a positive flow).
     */
    fun xirr(flows: List<Pair<LocalDate, BigDecimal>>): BigDecimal? {
        val cf = flows.filter { it.second.signum() != 0 }.sortedBy { it.first }
        if (cf.size < 2 || cf.none { it.second.signum() < 0 } || cf.none { it.second.signum() > 0 }) return null
        val t0 = cf.first().first
        val ts = cf.map { ChronoUnit.DAYS.between(t0, it.first) / 365.0 }
        val vs = cf.map { it.second.toDouble() }
        if (ts.last() < 1.0 / 365) return null
        fun npv(r: Double) = vs.indices.sumOf { vs[it] / (1 + r).pow(ts[it]) }
        var lo = -0.9999
        var hi = 10.0
        var flo = npv(lo)
        val fhi = npv(hi)
        if (flo * fhi > 0) return null
        repeat(200) {
            val mid = (lo + hi) / 2
            val fm = npv(mid)
            if (abs(fm) < 1e-7) return BigDecimal(mid, MC)
            if (flo * fm < 0) hi = mid else { lo = mid; flo = fm }
        }
        return BigDecimal((lo + hi) / 2, MC)
    }
}
