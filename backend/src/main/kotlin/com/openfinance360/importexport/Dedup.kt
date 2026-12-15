package com.openfinance360.importexport

import java.math.BigDecimal
import java.security.MessageDigest
import java.text.Normalizer
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/** How an incoming line matched an operation already recorded on the position. */
enum class MatchKind {
    /** Same transaction id from the institution: certainly the same line. */
    EXTERNAL_ID,
    /** Same fingerprint (date, amount, label, rank in the day): certainly the same line. */
    HASH,
    /** Same date and amount (an operation typed by hand, an older import, or a label the bank has since changed). */
    SAME_DAY,
    /** Same amount a few days apart: probably the same line, the user decides. */
    NEAR_DATE,
    ;

    val certain get() = this != NEAR_DATE
}

/** An operation already on the position, as far as matching is concerned. */
data class ExistingLine(val operationId: Long, val date: LocalDate, val amount: BigDecimal, val externalId: String?, val importHash: String?)

/** A line read from a file or a connector. */
data class IncomingLine(val date: LocalDate, val amount: BigDecimal, val label: String?, val externalId: String?)

data class LineMatch(val kind: MatchKind, val operationId: Long, val date: LocalDate)

/**
 * Duplicate detection shared by file imports and bank connectors. Each existing operation is matched at
 * most once, and the surest rules run first over the whole file, so a weak rule never takes an operation
 * that a strong rule needs for another line.
 */
object Dedup {
    const val NEAR_DAYS = 3L

    /** Upper case, no accents, punctuation and runs of spaces folded: banks change these between exports. */
    fun normalizeLabel(label: String?): String =
        Normalizer.normalize(label ?: "", Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")
            .uppercase().replace(Regex("[^A-Z0-9]+"), " ").trim()

    private fun amountKey(a: BigDecimal) = a.stripTrailingZeros().toPlainString()

    /**
     * Fingerprints for lines that carry no transaction id. The rank tells apart two identical lines of the
     * same day (two equal transfers), which a date + amount rule would merge.
     */
    fun hashes(lines: List<IncomingLine>): List<String> {
        val seen = HashMap<String, Int>()
        return lines.map { l ->
            val base = "${l.date}|${amountKey(l.amount)}|${normalizeLabel(l.label)}"
            val rank = seen.merge(base, 1, Int::plus)!!
            val digest = MessageDigest.getInstance("SHA-256").digest("$base|$rank".toByteArray())
            digest.joinToString("") { "%02x".format(it) }
        }
    }

    /** One match (or none) per incoming line, in the order of [lines]. */
    fun match(lines: List<IncomingLine>, hashes: List<String>, existing: List<ExistingLine>): List<LineMatch?> {
        require(lines.size == hashes.size)
        val result = arrayOfNulls<LineMatch>(lines.size)
        val free = existing.toMutableList()
        fun take(i: Int, kind: MatchKind, e: ExistingLine) { result[i] = LineMatch(kind, e.operationId, e.date); free.remove(e) }
        // Two lines that both carry an institution id and differ are different transactions, whatever their amount.
        fun idsAgree(l: IncomingLine, e: ExistingLine) = l.externalId == null || e.externalId == null || l.externalId == e.externalId
        fun sameAmount(l: IncomingLine, e: ExistingLine) = l.amount.compareTo(e.amount) == 0

        lines.forEachIndexed { i, l ->
            if (l.externalId != null) free.firstOrNull { it.externalId == l.externalId }?.let { take(i, MatchKind.EXTERNAL_ID, it) }
        }
        lines.indices.filter { result[it] == null }.forEach { i ->
            free.firstOrNull { it.importHash == hashes[i] }?.let { take(i, MatchKind.HASH, it) }
        }
        lines.indices.filter { result[it] == null }.forEach { i ->
            val l = lines[i]
            free.firstOrNull { it.date == l.date && sameAmount(l, it) && idsAgree(l, it) }
                ?.let { take(i, MatchKind.SAME_DAY, it) }
        }
        lines.indices.filter { result[it] == null }.forEach { i ->
            val l = lines[i]
            free.filter { sameAmount(l, it) && idsAgree(l, it) && abs(ChronoUnit.DAYS.between(it.date, l.date)) <= NEAR_DAYS }
                .minByOrNull { abs(ChronoUnit.DAYS.between(it.date, l.date)) }
                ?.let { take(i, MatchKind.NEAR_DATE, it) }
        }
        return result.toList()
    }
}
