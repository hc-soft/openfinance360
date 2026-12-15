package com.openfinance360.importexport

import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class DedupTest {
    private fun d(day: Int) = LocalDate.of(2026, 1, day)
    private fun line(day: Int, amount: String, label: String? = "VIR SEPA", id: String? = null) = IncomingLine(d(day), BigDecimal(amount), label, id)
    private fun op(id: Long, day: Int, amount: String, ext: String? = null, hash: String? = null) = ExistingLine(id, d(day), BigDecimal(amount), ext, hash)
    private fun run(lines: List<IncomingLine>, existing: List<ExistingLine>) = Dedup.match(lines, Dedup.hashes(lines), existing)

    @Test
    fun `labels are compared without accents, case or punctuation`() {
        assertEquals("VIR SEPA RECU INTERETS 2025", Dedup.normalizeLabel("Vir. SEPA  reçu - intérêts 2025"))
    }

    @Test
    fun `two identical lines of the same day get different fingerprints`() {
        val h = Dedup.hashes(listOf(line(15, "100"), line(15, "100.00")))
        assertNotEquals(h[0], h[1])
        assertEquals(h, Dedup.hashes(listOf(line(15, "100.0"), line(15, "100"))))
    }

    @Test
    fun `transaction id wins over date and amount`() {
        val m = run(listOf(line(16, "100", id = "T1")), listOf(op(1, 15, "100", ext = "T1")))
        assertEquals(MatchKind.EXTERNAL_ID, m.single()!!.kind)
    }

    @Test
    fun `a re-imported file matches by fingerprint, then the extra identical line is new`() {
        val first = listOf(line(15, "100"))
        val hash = Dedup.hashes(first).single()
        val m = run(listOf(line(15, "100"), line(15, "100")), listOf(op(1, 15, "100", hash = hash)))
        assertEquals(MatchKind.HASH, m[0]!!.kind)
        assertNull(m[1])
    }

    @Test
    fun `an operation typed by hand matches on the same day, or a few days apart as probable`() {
        val m = run(listOf(line(15, "-50"), line(20, "200")), listOf(op(1, 15, "-50"), op(2, 18, "200")))
        assertEquals(MatchKind.SAME_DAY, m[0]!!.kind)
        assertEquals(MatchKind.NEAR_DATE, m[1]!!.kind)
        assertEquals(2L, m[1]!!.operationId)
    }

    @Test
    fun `lines too far apart, or with different transaction ids, do not match`() {
        assertNull(run(listOf(line(20, "200")), listOf(op(2, 10, "200"))).single())
        assertNull(run(listOf(line(15, "100", id = "T2")), listOf(op(1, 15, "100", ext = "T1"))).single())
    }

    @Test
    fun `an existing operation is matched once, by the surest rule first`() {
        // Line 0 is 2 days off, line 1 is the same day: the same-day line takes the operation.
        val m = run(listOf(line(13, "100"), line(15, "100")), listOf(op(1, 15, "100")))
        assertNull(m[0])
        assertEquals(MatchKind.SAME_DAY, m[1]!!.kind)
    }
}
