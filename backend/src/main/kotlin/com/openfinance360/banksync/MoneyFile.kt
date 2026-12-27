package com.openfinance360.banksync

import com.healthmarketscience.jackcess.Database
import com.healthmarketscience.jackcess.DatabaseBuilder
import com.healthmarketscience.jackcess.DateTimeType
import com.healthmarketscience.jackcess.Row
import com.healthmarketscience.jackcess.crypt.CryptCodecProvider
import com.healthmarketscience.jackcess.crypt.InvalidCredentialsException
import com.openfinance360.importexport.ParsedSplit
import com.openfinance360.importexport.Parsers
import java.io.InputStream
import java.math.BigDecimal
import java.math.RoundingMode
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.LocalDate
import java.time.LocalDateTime

/** An operation of a Money account. */
data class MoneyLine(
    /** Money's own handle, kept when the operation is edited; [OPENING] for the account's opening balance. */
    val id: Long,
    val date: LocalDate,
    val amount: BigDecimal,
    val payee: String?,
    val memo: String?,
    /** The account on the other side of a transfer, as "[Name]". */
    val transfer: String?,
    /** "Category:Subcategory", without Money's root (Income / Expenses). */
    val category: String?,
    val splits: List<ParsedSplit>,
) {
    /**
     * The text the mny2qif tool wrote in its QIF files. Fingerprints are computed on it, so that an operation
     * imported from one of them is recognised even after its date was changed in the app.
     */
    val label: String get() = listOfNotNull(payee, memo, transfer ?: category).joinToString(" · ")

    companion object { const val OPENING = 0L }
}

data class MoneyAccount(
    val id: Long, val name: String,
    /** The closest Woob account type, to suggest what to create in the app. */
    val kind: String?,
    val currency: String?, val closed: Boolean, val lines: List<MoneyLine>,
) {
    /** The balance Money shows today: lines dated later are left out. */
    fun balance(today: LocalDate): BigDecimal = lines.filter { !it.date.isAfter(today) }.fold(BigDecimal.ZERO) { a, l -> a + l.amount }
}

class MoneyPasswordException : RuntimeException("Wrong Money password")
class MoneyFileException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/** Reads a Microsoft Money file (.mny, a Jet database, usually encrypted). The file itself is never written to. */
object MoneyFile {
    /** Bill or deposit templates: planned in Money, not entered in the register. */
    private const val SCHEDULED = 0x00200000L
    const val OPENING_LABEL = "Solde d'ouverture Money"

    /** The accounts of the file, except those whose name contains one of [excluded] (case and accents ignored). */
    fun read(file: Path, password: String, excluded: List<String> = emptyList()): List<MoneyAccount> = read({ Files.newInputStream(file) }, password, excluded)

    fun read(source: () -> InputStream, password: String, excluded: List<String> = emptyList()): List<MoneyAccount> {
        // Read from a copy: Money or OneDrive may write to the file meanwhile. The copy stays encrypted.
        val copy = Files.createTempFile("money", ".mny")
        try {
            try {
                source().use { Files.copy(it, copy, StandardCopyOption.REPLACE_EXISTING) }
            } catch (e: java.io.IOException) {
                throw MoneyFileException("The Money file cannot be read: close Money and try again", e)
            }
            return try {
                DatabaseBuilder(copy.toFile()).setReadOnly(true).setCodecProvider(CryptCodecProvider(password)).open().use { db ->
                    db.dateTimeType = DateTimeType.LOCAL_DATE_TIME
                    accounts(db, excluded.map(Parsers::normalise).filter { it.isNotBlank() })
                }
            } catch (e: InvalidCredentialsException) {
                throw MoneyPasswordException()
            } catch (e: MoneyFileException) {
                throw e
            } catch (e: Exception) {
                throw MoneyFileException("Not a readable Money file (${e.message ?: e.javaClass.simpleName})", e)
            }
        } finally {
            Files.deleteIfExists(copy)
        }
    }

    fun isExcluded(name: String, excluded: List<String>): Boolean =
        excluded.map(Parsers::normalise).any { it.isNotBlank() && Parsers.normalise(name).contains(it) }

    private fun Database.rows(table: String): Iterable<Row> = getTable(table) ?: throw MoneyFileException("Not a Money file: no $table table")
    private fun Row.long(col: String): Long? = (this[col] as? Number)?.toLong()
    private fun Row.text(col: String): String? = this[col]?.toString()?.replace(Regex("[\\r\\n]+"), " ")?.trim()?.ifEmpty { null }
    private fun Row.amount(col: String): BigDecimal = (this[col] as? BigDecimal ?: BigDecimal.ZERO).setScale(2, RoundingMode.HALF_EVEN)
    /** Money writes the year 10000 for "no date". */
    private fun Row.date(col: String): LocalDate? = (this[col] as? LocalDateTime)?.toLocalDate()?.takeIf { it.year in 1900..2999 }

    private fun accounts(db: Database, excluded: List<String>): List<MoneyAccount> {
        val names = db.rows("ACCT").mapNotNull { r -> r.long("hacct")?.let { it to (r.text("szFull") ?: "?") } }.toMap()
        val payees = db.rows("PAY").mapNotNull { r -> r.long("hpay")?.let { it to r.text("szFull") } }.toMap()
        val categories = db.rows("CAT").mapNotNull { r -> r.long("hcat")?.let { it to (r.text("szFull").orEmpty() to r.long("hcatParent")) } }.toMap()
        val currencies = db.getTable("CRNC")?.mapNotNull { r -> r.long("hcrnc")?.let { it to r.text("szIsoCode") } }?.toMap().orEmpty()
        val transactions = db.rows("TRN").mapNotNull { r -> r.long("htrn")?.let { it to r } }.toMap()

        /** "Category:Subcategory": the root (Income / Expenses) is dropped. */
        fun path(id: Long?): String? {
            val parts = ArrayDeque<String>()
            var h = id
            while (h != null && parts.size < 10) { val (name, parent) = categories[h] ?: break; parts.addFirst(name); h = parent }
            return parts.drop(if (parts.size > 1) 1 else 0).joinToString(":").ifEmpty { null }
        }

        val splits = db.rows("TRN_SPLIT").sortedBy { it.long("iSplit") ?: 0 }
        val parts = splits.mapNotNull { it.long("htrn") }.toSet()
        val partsOf = splits.groupBy({ it.long("htrnParent") }, { it.long("htrn") })
        val otherSide = HashMap<Long, String>()
        for (r in db.rows("TRN_XFER")) {
            val from = r.long("htrnFrom") ?: continue
            val to = r.long("htrnLink") ?: continue
            transactions[to]?.long("hacct")?.let(names::get)?.let { otherSide[from] = "[$it]" }
            transactions[from]?.long("hacct")?.let(names::get)?.let { otherSide[to] = "[$it]" }
        }

        fun line(id: Long, r: Row): MoneyLine? {
            if ((r.long("grftt") ?: 0) and SCHEDULED != 0L || id in parts) return null
            val amount = r.amount("amt")
            val date = r.date("dt")
            if (date == null || amount.signum() == 0) return null
            val transfer = otherSide[id]
            return MoneyLine(
                id, date, amount, (r.long("lHpay") ?: r.long("hpay"))?.let(payees::get), r.text("mMemo"), transfer,
                if (transfer == null) path(r.long("hcat")) else null,
                partsOf[id].orEmpty().mapNotNull { part ->
                    val p = transactions[part] ?: return@mapNotNull null
                    val to = otherSide[part]
                    ParsedSplit(if (to == null) path(p.long("hcat")) else null, listOfNotNull(p.text("mMemo"), to).joinToString(" ").ifEmpty { null }, p.amount("amt"))
                },
            )
        }

        val byAccount = transactions.entries.groupBy({ it.value.long("hacct") }, { line(it.key, it.value) })
        return db.rows("ACCT").mapNotNull { r ->
            val id = r.long("hacct") ?: return@mapNotNull null
            val name = names.getValue(id)
            if (excluded.any { Parsers.normalise(name).contains(it) }) return@mapNotNull null
            val lines = byAccount[id].orEmpty().filterNotNull().sortedWith(compareBy({ it.date }, { it.id }))
            val opening = r.amount("amtOpen")
            val openingDate = r.date("dtOpen") ?: lines.firstOrNull()?.date
            val first = if (opening.signum() == 0 || openingDate == null) emptyList()
            else listOf(MoneyLine(MoneyLine.OPENING, openingDate, opening, null, OPENING_LABEL, null, null, emptyList()))
            MoneyAccount(id, name, kind(r.long("at"), name), r.long("hcrnc")?.let(currencies::get), r["fClosed"] == true, first + lines)
        }.sortedBy { Parsers.normalise(it.name) }
    }

    /** Money tells bank accounts from investments, not a current account from savings: the name does. */
    private fun kind(type: Long?, name: String): String? {
        val n = Parsers.normalise(name)
        return when {
            type == 5L -> "MARKET"
            type == 6L -> "LOAN"
            type == 1L -> "CARD"
            "livret a" in n -> "LIVRET_A"
            "ldd" in n -> "LDDS"
            Regex("livret|epargne|saving").containsMatchIn(n) -> "SAVINGS"
            type == 0L -> "CHECKING"
            else -> null
        }
    }
}
