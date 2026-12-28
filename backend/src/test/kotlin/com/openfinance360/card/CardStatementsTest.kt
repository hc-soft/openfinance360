package com.openfinance360.card

import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.assertEquals

class CardStatementsTest {
    private fun d(s: String) = LocalDate.parse(s)
    private fun line(date: String, amount: String, transfer: Boolean = false) = CardLine(d(date), BigDecimal(amount), transfer)
    private fun amounts(lines: List<CardLine>, cutoff: Int = 31, debit: Int = 4) =
        CardStatements.of(lines, cutoff, debit).map { Triple(it.cutoff.toString(), it.total.toInt(), it.remaining.toInt()) }

    @Test
    fun `closing and debit dates follow the length of the months`() {
        assertEquals(d("2026-02-28"), CardStatements.cutoffOf(d("2026-02-10"), 31))
        assertEquals(d("2026-03-25"), CardStatements.cutoffOf(d("2026-02-26"), 25))
        assertEquals(d("2026-02-25"), CardStatements.cutoffOf(d("2026-02-25"), 25))
        assertEquals(d("2027-01-04"), CardStatements.debitDateOf(d("2026-12-31"), 4))
        assertEquals(d("2026-04-30"), CardStatements.debitDateOf(d("2026-04-30"), 31))
        assertEquals(d("2026-03-31"), CardStatements.debitDateOf(d("2026-03-25"), 31))
    }

    @Test
    fun `transfers pay the oldest statements first and refunds lower their period`() {
        val lines = listOf(line("2026-01-10", "-100"), line("2026-01-20", "30"), line("2026-02-10", "-50"), line("2026-02-04", "90", transfer = true))
        assertEquals(listOf(Triple("2026-01-31", 70, 0), Triple("2026-02-28", 50, 30)), amounts(lines))
    }

    @Test
    fun `a plain credit of the exact amount around the debit date is the debit`() {
        val lines = listOf(line("2026-01-10", "-100"), line("2026-02-02", "-20"), line("2026-02-04", "100"))
        assertEquals(listOf(Triple("2026-01-31", 100, 0), Triple("2026-02-28", 20, 20)), amounts(lines))
    }

    @Test
    fun `a period with more refunds than purchases carries over`() {
        val lines = listOf(line("2026-01-10", "40"), line("2026-02-10", "-100"))
        assertEquals(listOf(Triple("2026-01-31", -40, 0), Triple("2026-02-28", 100, 60)), amounts(lines))
    }
}
