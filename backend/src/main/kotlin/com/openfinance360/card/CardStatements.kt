package com.openfinance360.card

import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth

/** An operation of a card: purchases are negative, refunds and debits of the statements positive. */
data class CardLine(val date: LocalDate, val amount: BigDecimal, val transfer: Boolean)

/**
 * The purchases of one period. [total]: what the period costs (negative when refunds exceed purchases);
 * [remaining]: what the current account has not paid yet.
 */
data class Statement(val cutoff: LocalDate, val debitDate: LocalDate, val total: BigDecimal, val remaining: BigDecimal)

/** Dates and amounts of the statements of a deferred debit card. */
object CardStatements {
    /** Days after the debit date a credit of the card, or a line of the current account, can still be its debit. */
    const val LATE_DAYS = 10L

    private fun dayIn(month: YearMonth, day: Int): LocalDate = month.atDay(minOf(day, month.lengthOfMonth()))

    /** Closing date of the statement a purchase made on [date] belongs to. */
    fun cutoffOf(date: LocalDate, cutoffDay: Int): LocalDate {
        val inMonth = dayIn(YearMonth.from(date), cutoffDay)
        return if (date <= inMonth) inMonth else dayIn(YearMonth.from(date).plusMonths(1), cutoffDay)
    }

    /** The first debit day on or after the closing date. */
    fun debitDateOf(cutoff: LocalDate, debitDay: Int): LocalDate {
        val inMonth = dayIn(YearMonth.from(cutoff), debitDay)
        return if (inMonth >= cutoff) inMonth else dayIn(YearMonth.from(cutoff).plusMonths(1), debitDay)
    }

    /**
     * The statements, oldest first. What pays them: the transfers received by the card, and a credit of exactly the
     * amount of a statement around its debit date (imports and banks write the monthly debit as a plain credit).
     * Payments go to the oldest statements first.
     */
    fun of(lines: List<CardLine>, cutoffDay: Int, debitDay: Int): List<Statement> {
        val payments = lines.filter { it.transfer && it.amount.signum() > 0 }.toMutableList()
        val purchases = lines.filterNot { it.transfer && it.amount.signum() > 0 }.toMutableList()
        fun total(cutoff: LocalDate, without: CardLine? = null) = purchases
            .filter { it !== without && cutoffOf(it.date, cutoffDay) == cutoff }
            .fold(BigDecimal.ZERO) { a, l -> a - l.amount }
        for (cutoff in purchases.map { cutoffOf(it.date, cutoffDay) }.distinct().sorted()) {
            val last = debitDateOf(cutoff, debitDay).plusDays(LATE_DAYS)
            val debit = purchases.firstOrNull { it.amount.signum() > 0 && it.date >= cutoff && it.date <= last && total(cutoff, it).compareTo(it.amount) == 0 }
            if (debit != null && debit.amount.signum() > 0) {
                purchases.remove(debit)
                payments += debit
            }
        }
        val totals = purchases.map { cutoffOf(it.date, cutoffDay) }.distinct().sorted().map { it to total(it) }
        var paid = payments.fold(BigDecimal.ZERO) { a, l -> a + l.amount } - totals.filter { it.second.signum() < 0 }.fold(BigDecimal.ZERO) { a, t -> a + t.second }
        return totals.map { (cutoff, total) ->
            val used = if (total.signum() > 0) paid.min(total).max(BigDecimal.ZERO) else BigDecimal.ZERO
            paid -= used
            Statement(cutoff, debitDateOf(cutoff, debitDay), total, if (total.signum() > 0) total - used else BigDecimal.ZERO)
        }
    }
}
