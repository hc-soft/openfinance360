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

/** How a dated change sets the instalment and the duration from its date. */
enum class LoanChangeEffect {
    /** The instalment is recomputed so that the loan ends on the same date (the usual renegotiation of the rate). */
    KEEP_END_DATE,
    /** The instalment stays; the duration follows (shorter at a lower rate). */
    KEEP_INSTALMENT,
    /** New total duration, in months since the start of the loan; the instalment follows. */
    SET_DURATION,
    /** New instalment (without insurance); the duration follows. */
    SET_INSTALMENT,
}

/**
 * A change to a loan from [date] on (rescheduling, renegotiation): it applies to the instalments falling on or after
 * that date. [rate] and [insuranceMonthly] null keep those in force; [fees] are paid with the first instalment concerned.
 */
data class LoanTermsChange(
    val date: LocalDate,
    val rate: BigDecimal? = null,
    val effect: LoanChangeEffect = LoanChangeEffect.KEEP_END_DATE,
    val durationMonths: Int? = null,
    val instalment: BigDecimal? = null,
    val insuranceMonthly: BigDecimal? = null,
    val fees: BigDecimal = BigDecimal.ZERO,
)

/** A change that cannot apply: [code] is invalid_duration (not after the instalments already paid, or over 600 months) or instalment_too_low. */
class LoanChangeException(val code: String, message: String) : IllegalArgumentException(message)

/** One instalment of the amortisation schedule; [prepayment] and [fees] are those paid in the same month, [rate] the yearly rate applied. */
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
    val rate: BigDecimal,
) {
    /** Everything paid that month. */
    val cash: BigDecimal get() = instalment + insurance + prepayment + fees
}

/**
 * Amortising loan with constant monthly instalments (French "prêt amortissable"): instalment = P·r / (1 − (1 + r)^−n),
 * r the monthly rate (yearly rate / 12), first instalment one month after the release of the funds. Interest is
 * rounded to the cent each month and the last instalment takes the remainder. An early repayment is paid after the
 * instalment of its month; it either shortens the loan (same instalment) or lowers the instalment (same end date).
 * Dated changes (new rate, duration, instalment or insurance) apply from the first instalment on or after their date,
 * on the capital still due then.
 */
object LoanSchedule {
    /** Longest loan, rescheduling included, in months since the start. */
    const val MAX_MONTHS = 600
    private val CENT = BigDecimal("0.01")
    private fun cents(d: Double) = BigDecimal(d).setScale(2, RoundingMode.HALF_EVEN)

    fun instalment(principal: BigDecimal, annualRate: BigDecimal, months: Int): BigDecimal {
        if (months <= 0) return principal
        val p = principal.toDouble()
        val r = annualRate.toDouble() / 12
        return cents(if (r == 0.0) p / months else p * r / (1 - (1 + r).pow(-months)))
    }

    /** Instalments needed to repay [balance] at [annualRate] by [payment] a month; null when the payment does not cover the interest. */
    fun monthsToRepay(balance: BigDecimal, annualRate: BigDecimal, payment: BigDecimal): Int? {
        val b = balance.toDouble()
        val p = payment.toDouble()
        val r = annualRate.toDouble() / 12
        if (p <= 0) return null
        if (r == 0.0) return kotlin.math.ceil(b / p - 1e-9).toInt().coerceAtLeast(1)
        if (p <= b * r) return null
        return kotlin.math.ceil(-kotlin.math.ln(1 - b * r / p) / kotlin.math.ln(1 + r) - 1e-9).toInt().coerceAtLeast(1)
    }

    /**
     * The schedule. With [strict], a change that cannot apply throws [LoanChangeException]; otherwise it is bent
     * (duration kept after the instalments paid, at most [MAX_MONTHS]) so that stored data never breaks a page.
     */
    fun schedule(
        principal: BigDecimal, annualRate: BigDecimal, months: Int, start: LocalDate,
        insuranceMonthly: BigDecimal = BigDecimal.ZERO, prepayments: List<Prepayment> = emptyList(),
        changes: List<LoanTermsChange> = emptyList(), strict: Boolean = false,
    ): List<ScheduleRow> {
        var rate = annualRate
        var balance = principal.setScale(2, RoundingMode.HALF_EVEN)
        var insurance = insuranceMonthly.setScale(2, RoundingMode.HALF_EVEN)
        var payment = instalment(principal, annualRate, months)
        var term = months
        val rows = mutableListOf<ScheduleRow>()
        val pending = prepayments.sortedBy { it.date }.toMutableList()
        val pendingChanges = changes.sortedBy { it.date }.toMutableList()
        var k = 0
        fun fail(code: String, message: String): Nothing = throw LoanChangeException(code, message)
        // A prepayment can at most shorten a loan, never extend it: stop at the term in force in any case.
        while (balance.signum() > 0 && k < term) {
            k++
            val date = start.plusMonths(k.toLong())
            var changeFees = BigDecimal.ZERO
            while (pendingChanges.isNotEmpty() && !pendingChanges.first().date.isAfter(date)) {
                val c = pendingChanges.removeAt(0)
                c.rate?.let { rate = it }
                c.insuranceMonthly?.let { insurance = it.setScale(2, RoundingMode.HALF_EVEN) }
                changeFees += c.fees
                // Instalments already paid before this one.
                val paid = k - 1
                when (c.effect) {
                    LoanChangeEffect.KEEP_END_DATE -> payment = instalment(balance, rate, term - paid)
                    LoanChangeEffect.SET_DURATION -> {
                        var total = c.durationMonths ?: term
                        if (total <= paid || total > MAX_MONTHS) {
                            if (strict) fail("invalid_duration", "On ${c.date}, $paid instalments are already paid: the new duration must be between ${paid + 1} and $MAX_MONTHS months")
                            total = total.coerceIn(paid + 1, MAX_MONTHS)
                        }
                        term = total
                        payment = instalment(balance, rate, term - paid)
                    }
                    LoanChangeEffect.KEEP_INSTALMENT, LoanChangeEffect.SET_INSTALMENT -> {
                        if (c.effect == LoanChangeEffect.SET_INSTALMENT) c.instalment?.let { payment = it.setScale(2, RoundingMode.HALF_EVEN) }
                        val n = monthsToRepay(balance, rate, payment)
                        if (n == null && strict) fail("instalment_too_low", "On ${c.date}, an instalment of $payment does not cover the interest on the capital due")
                        if (n != null && paid + n > MAX_MONTHS && strict) fail("invalid_duration", "On ${c.date}, an instalment of $payment would repay the loan beyond $MAX_MONTHS months")
                        term = ((n ?: MAX_MONTHS) + paid).coerceAtMost(MAX_MONTHS)
                    }
                }
            }
            val interest = cents(balance.toDouble() * rate.toDouble() / 12)
            var principalPart = (payment - interest).max(BigDecimal.ZERO)
            if (principalPart > balance || k == term) principalPart = balance
            balance -= principalPart
            var prepaid = BigDecimal.ZERO
            var fees = changeFees
            while (pending.isNotEmpty() && !pending.first().date.isAfter(date)) {
                val pp = pending.removeAt(0)
                val amount = pp.amount.min(balance)
                balance -= amount
                prepaid += amount
                fees += pp.fees
                if (pp.mode == PrepaymentMode.REDUCE_INSTALMENT && balance.signum() > 0) {
                    payment = instalment(balance, rate, term - k)
                }
            }
            rows += ScheduleRow(k, date, interest + principalPart, interest, principalPart, insurance, prepaid, fees, balance, rate)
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
