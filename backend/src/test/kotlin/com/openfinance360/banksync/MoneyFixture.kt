package com.openfinance360.banksync

import com.healthmarketscience.jackcess.Database
import com.healthmarketscience.jackcess.DatabaseBuilder
import com.healthmarketscience.jackcess.DateTimeType
import com.healthmarketscience.jackcess.crypt.CryptCodecProvider
import java.math.BigDecimal
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import java.util.zip.GZIPInputStream

/** A real password-protected Money 2008 file, filled with made-up accounts and operations. */
class MoneyFixture(val file: Path) {
    init {
        GZIPInputStream(javaClass.getResourceAsStream("/money/money2008-pwd.mny.gz")!!).use { Files.copy(it, file) }
        // Money's own "Investments to Watch" account, with its three lines.
        edit { clear("TRN"); clear("ACCT") }
    }

    fun edit(block: Editor.() -> Unit) =
        DatabaseBuilder(file.toFile()).setCodecProvider(CryptCodecProvider(PASSWORD)).open().use { it.dateTimeType = DateTimeType.LOCAL_DATE_TIME; it.isEnforceForeignKeys = false; Editor(it).block() }

    class Editor(private val db: Database) {
        private fun add(table: String, vararg values: Pair<String, Any?>) { db.getTable(table).addRowFromMap(mutableMapOf(*values)) }

        fun clear(table: String) = db.getTable(table).let { t -> t.toList().forEach(t::deleteRow) }

        fun changeAmount(line: Int, amount: String) {
            val table = db.getTable("TRN")
            val row = table.first { it["htrn"] == line }
            row["amt"] = BigDecimal(amount)
            table.updateRow(row)
        }

        fun account(id: Int, name: String, opening: String = "0", openedOn: LocalDate? = null, closed: Boolean = false, type: Int = 0) =
            add("ACCT", "hacct" to id, "szFull" to name, "at" to type, "amtOpen" to BigDecimal(opening), "dtOpen" to openedOn?.atStartOfDay(), "fClosed" to closed, "hcrnc" to euro())

        private fun euro(): Int = db.getTable("CRNC").first { it["szIsoCode"] == "EUR" }["hcrnc"] as Int
        fun payee(id: Int, name: String) = add("PAY", "hpay" to id, "szFull" to name)
        /** The roots of this file: 130 income, 131 expenses. */
        fun category(id: Int, name: String, parent: Int, level: Int = 1) = add("CAT", "hcat" to id, "szFull" to name, "hcatParent" to parent, "nLevel" to level)
        fun line(id: Int, account: Int?, date: LocalDate, amount: String, payee: Int? = null, memo: String? = null, category: Int? = null, flags: Int = 0) =
            add("TRN", "htrn" to id, "hacct" to account, "dt" to date.atStartOfDay(), "amt" to BigDecimal(amount), "lHpay" to payee, "mMemo" to memo, "hcat" to category, "grftt" to flags)
        fun part(id: Int, of: Int, order: Int) = add("TRN_SPLIT", "htrn" to id, "htrnParent" to of, "iSplit" to order)
        fun transfer(from: Int, to: Int) = add("TRN_XFER", "htrnFrom" to from, "htrnLink" to to)
    }

    companion object {
        const val PASSWORD = "Test12345"
        const val SCHEDULED = 0x00200000
    }
}
