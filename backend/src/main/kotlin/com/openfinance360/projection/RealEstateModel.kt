package com.openfinance360.projection

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.pow

enum class PropertyUsage { MAIN_RESIDENCE, SECONDARY_RESIDENCE, RENTAL }
enum class LoanKind { MORTGAGE, CAR, CONSUMER, OTHER }

/** REDUCE_DURATION keeps the instalment (the loan ends earlier); REDUCE_INSTALMENT keeps the end date (lower instalments). */
enum class PrepaymentMode { REDUCE_DURATION, REDUCE_INSTALMENT }

data class Prepayment(val date: LocalDate, val amount: BigDecimal, val mode: PrepaymentMode, val fees: BigDecimal = BigDecimal.ZERO)

/** One instalment of the amortisation schedule; [prepayment] and [fees] are those paid in the same month. */
data class ScheduleRow(
    val number: Int,
    val date: LocalDate,
    val instalment: BigDecimal,
    val interest: BigDecimal,
    val principal: BigDecimal,
    val insurance: BigDecimal,
    val prepayment: BigDecimal,
    val fees: BigDecimal,
    val balance: BigDecimal,
) {
    /** Everything paid that month. */
    val cash: BigDecimal get() = instalment + insurance + prepayment + fees
}

/**
 * Amortising loan with constant monthly instalments (French "prêt amortissable"): instalment = P·r / (1 − (1 + r)^−n),
 * r the monthly rate (yearly rate / 12), first instalment one month after the release of the funds. Interest is
 * rounded to the cent each month and the last instalment takes the remainder. An early repayment is paid after the
 * instalment of its month; it either shortens the loan (same instalment) or lowers the instalment (same end date).
 */
object LoanSchedule {
    private val CENT = BigDecimal("0.01")
    private fun cents(d: Double) = BigDecimal(d).setScale(2, RoundingMode.HALF_EVEN)

    fun instalment(principal: BigDecimal, annualRate: BigDecimal, months: Int): BigDecimal {
        if (months <= 0) return principal
        val p = principal.toDouble()
        val r = annualRate.toDouble() / 12
        return cents(if (r == 0.0) p / months else p * r / (1 - (1 + r).pow(-months)))
    }

    fun schedule(
        principal: BigDecimal, annualRate: BigDecimal, months: Int, start: LocalDate,
        insuranceMonthly: BigDecimal = BigDecimal.ZERO, prepayments: List<Prepayment> = emptyList(),
    ): List<ScheduleRow> {
        val r = annualRate.toDouble() / 12
        var balance = principal.setScale(2, RoundingMode.HALF_EVEN)
        val insurance = insuranceMonthly.setScale(2, RoundingMode.HALF_EVEN)
        var payment = instalment(principal, annualRate, months)
        val rows = mutableListOf<ScheduleRow>()
        val pending = prepayments.sortedBy { it.date }.toMutableList()
        var k = 0
        // A prepayment can at most shorten a loan, never extend it: stop at the planned term in any case.
        while (balance.signum() > 0 && k < months) {
            k++
            val date = start.plusMonths(k.toLong())
            val interest = cents(balance.toDouble() * r)
            var principalPart = (payment - interest).max(BigDecimal.ZERO)
            if (principalPart > balance || k == months) principalPart = balance
            balance -= principalPart
            var prepaid = BigDecimal.ZERO
            var fees = BigDecimal.ZERO
            while (pending.isNotEmpty() && !pending.first().date.isAfter(date)) {
                val pp = pending.removeAt(0)
                val amount = pp.amount.min(balance)
                balance -= amount
                prepaid += amount
                fees += pp.fees
                if (pp.mode == PrepaymentMode.REDUCE_INSTALMENT && balance.signum() > 0) {
                    payment = instalment(balance, annualRate, months - k)
                }
            }
            rows += ScheduleRow(k, date, interest + principalPart, interest, principalPart, insurance, prepaid, fees, balance)
            if (balance < CENT) break
        }
        return rows
    }

    /** Capital still due on [date]: nothing before the release of the funds, the principal until the first instalment. */
    fun balanceOn(date: LocalDate, start: LocalDate, principal: BigDecimal, rows: List<ScheduleRow>): BigDecimal =
        if (date.isBefore(start)) BigDecimal.ZERO else rows.lastOrNull { !it.date.isAfter(date) }?.balance ?: principal
}

data class Valuation(val date: LocalDate, val value: Double)

/**
 * Value of a property over time: the latest valuation on or before the date, grown by the yearly change of the
 * scenario from that valuation (or from today, so that today's value is the last valuation as entered). Nothing
 * before its acquisition; a future acquisition counts from its date, at its price when no valuation is entered.
 */
object PropertyModel {
    private fun years(from: LocalDate, to: LocalDate) = ChronoUnit.DAYS.between(from, to) / 365.25

    fun valueOn(date: LocalDate, today: LocalDate, acquisitionDate: LocalDate?, valuations: List<Valuation>, growth: Double): Double {
        if (acquisitionDate != null && date.isBefore(acquisitionDate)) return 0.0
        val anchor = valuations.filter { !it.date.isAfter(date) }.maxByOrNull { it.date }
            ?: valuations.minByOrNull { it.date }?.takeIf { acquisitionDate != null }
            ?: return 0.0
        val base = listOf(anchor.date, today, acquisitionDate ?: anchor.date).max()
        return if (date.isAfter(base)) anchor.value * (1 + growth).pow(years(base, date)) else anchor.value
    }

    /** Yearly rental figures of a whole property (before the share held). */
    data class Rental(val grossRent: Double, val vacancy: Double, val management: Double, val charges: Double) {
        val net get() = grossRent - vacancy - management - charges
    }

    fun rental(monthlyRent: Double, vacancyPct: Double, managementPct: Double, yearlyCharges: Double, indexation: Double = 0.0, yearsFromNow: Double = 0.0): Rental {
        val f = (1 + indexation).pow(yearsFromNow)
        val gross = monthlyRent * 12 * f
        val vacancy = gross * vacancyPct / 100
        val management = (gross - vacancy) * managementPct / 100
        return Rental(gross, vacancy, management, yearlyCharges * f)
    }
}
