package com.openfinance360.importexport

import com.openfinance360.operation.joinLabel
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** One line read from a file, before it becomes an operation. */
data class ParsedRow(
    val date: LocalDate,
    val amount: BigDecimal,
    val quantity: BigDecimal? = null,
    val typeCode: String? = null,
    val comment: String? = null,
    /** The institution's transaction id (OFX FITID, or a CSV column), used to recognise the line later. */
    val externalId: String? = null,
    /** QIF category ("Category:Subcategory"), when the line is not split. Transfers ("[Account]") are not kept. */
    val category: String? = null,
    /** QIF split lines (S / E / $). */
    val splits: List<ParsedSplit> = emptyList(),
    /** Who is paid or pays: QIF P, OFX NAME, or a CSV column. */
    val payee: String? = null,
) {
    /** The whole label of the line. Fingerprints are computed on it: changing it would lose known lines. */
    val label: String? get() = joinLabel(payee, comment)
}

/** One QIF split line: a category path (null when blank or a transfer), its memo and its signed amount. */
data class ParsedSplit(val category: String?, val memo: String?, val amount: BigDecimal)

/** One entry of a QIF category list (!Type:Cat). */
data class QifCategory(val path: String, val income: Boolean, val description: String?)

/** CSV column mapping, saved per institution. Columns are 0-based indexes or header names. */
data class CsvMapping(
    val delimiter: String = ";",
    val skipRows: Int = 1,
    val dateColumn: String = "0",
    val dateFormat: String = "dd/MM/yyyy",
    val amountColumn: String = "1",
    /** Optional second column for debits (positive numbers that are money out). */
    val debitColumn: String? = null,
    val quantityColumn: String? = null,
    val typeColumn: String? = null,
    val payeeColumn: String? = null,
    val commentColumn: String? = null,
    /** Optional column holding the institution's transaction id. */
    val idColumn: String? = null,
    val decimalSeparator: String = ",",
)

object Parsers {
    /** Lower case without accents, to compare names. */
    fun normalise(v: String): String =
        java.text.Normalizer.normalize(v, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").lowercase()

    fun number(raw: String?, decimalSeparator: String): BigDecimal? {
        var s = raw?.trim()?.replace(" ", "")?.replace(" ", "")?.replace("€", "")?.replace("$", "")?.replace("£", "") ?: return null
        if (s.isEmpty()) return null
        s = if (decimalSeparator == ",") s.replace(".", "").replace(",", ".") else s.replace(",", "")
        s = s.replace("−", "-")
        return s.toBigDecimalOrNull()
    }

    fun splitCsv(line: String, delimiter: Char): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                c == '"' && quoted && i + 1 < line.length && line[i + 1] == '"' -> { cur.append('"'); i++ }
                c == '"' -> quoted = !quoted
                c == delimiter && !quoted -> { out += cur.toString(); cur.clear() }
                else -> cur.append(c)
            }
            i++
        }
        out += cur.toString()
        return out
    }

    fun csv(text: String, m: CsvMapping): List<ParsedRow> {
        val delimiter = if (m.delimiter == "\\t" || m.delimiter == "tab") '\t' else m.delimiter.first()
        val lines = text.removePrefix("﻿").lines().filter { it.isNotBlank() }
        val header = lines.firstOrNull()?.let { splitCsv(it, delimiter).map { h -> h.trim().lowercase() } } ?: return emptyList()
        fun idx(col: String?): Int? = col?.takeIf { it.isNotBlank() }?.let { c -> c.toIntOrNull() ?: header.indexOf(c.trim().lowercase()).takeIf { it >= 0 } }
        val fmt = DateTimeFormatter.ofPattern(m.dateFormat)
        val di = idx(m.dateColumn) ?: error("Date column not found")
        val ai = idx(m.amountColumn) ?: error("Amount column not found")
        val dbi = idx(m.debitColumn); val qi = idx(m.quantityColumn); val ti = idx(m.typeColumn); val ci = idx(m.commentColumn)
        val ii = idx(m.idColumn); val pi = idx(m.payeeColumn)
        return lines.drop(m.skipRows).mapIndexedNotNull { n, line ->
            val cells = splitCsv(line, delimiter)
            val date = runCatching { LocalDate.parse(cells.getOrNull(di)?.trim(), fmt) }.getOrElse { throw IllegalArgumentException("Line ${n + m.skipRows + 1}: invalid date") }
            val credit = number(cells.getOrNull(ai), m.decimalSeparator)
            val debit = dbi?.let { number(cells.getOrNull(it), m.decimalSeparator) }
            val amount = (credit ?: BigDecimal.ZERO) - (debit?.abs() ?: BigDecimal.ZERO)
            if (credit == null && debit == null) return@mapIndexedNotNull null
            ParsedRow(date, amount, qi?.let { number(cells.getOrNull(it), m.decimalSeparator) }, ti?.let { cells.getOrNull(it)?.trim() }, ci?.let { cells.getOrNull(it)?.trim()?.ifEmpty { null } },
                ii?.let { cells.getOrNull(it)?.trim()?.ifEmpty { null } }, payee = pi?.let { cells.getOrNull(it)?.trim()?.ifEmpty { null } })
        }
    }

    /** Order of the day and month in QIF dates. AUTO decides once for the whole file. */
    enum class DateOrder { AUTO, DMY, MDY }

    /**
     * QIF (Microsoft Money, Quicken): D date, T amount, M memo, P payee, N action, Q quantity; ^ ends a record.
     * QIF dates are month/day in the US and day/month in French or British exports. With AUTO the order is
     * decided for the whole file: a first number above 12 means day/month, a second number above 12 means
     * month/day; when every date is ambiguous, [ambiguous] is used.
     */
    fun qif(text: String, order: DateOrder = DateOrder.AUTO, ambiguous: DateOrder = DateOrder.MDY): List<ParsedRow> {
        class Raw(
            val date: String, val amount: BigDecimal, val qty: BigDecimal?, val action: String?, val payee: String?, val comment: String?,
            val category: String?, val splits: List<ParsedSplit>,
        )
        val raws = mutableListOf<Raw>()
        var date: String? = null; var amount: BigDecimal? = null; var memo: String? = null; var payee: String? = null
        var qty: BigDecimal? = null; var action: String? = null; var category: String? = null
        val splits = mutableListOf<ParsedSplit>()
        var splitCat: String? = null; var splitMemo: String? = null; var inSplit = false
        fun amountOf(v: String) = number(v, if (v.contains(',') && !v.contains('.')) "," else ".")
        var section: String? = null
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("!")) { section = line.lowercase(); continue }
            // Only transaction sections: a category or account list in the same file is not read here.
            if (section != null && (section.startsWith("!type:cat") || section.startsWith("!account") || section.startsWith("!type:class") ||
                    section.startsWith("!type:memorized") || section.startsWith("!option"))) continue
            val v = line.drop(1)
            when (line[0]) {
                'D' -> date = v
                'T', 'U' -> amount = amountOf(v)
                'M' -> memo = v
                'P' -> payee = v
                'Q' -> qty = number(v, ".")
                'N' -> action = v
                'L' -> category = qifCategoryPath(v)
                'S' -> { splitCat = qifCategoryPath(v); splitMemo = v.trim().takeIf { it.startsWith("[") }; inSplit = true }
                'E' -> if (inSplit && v.isNotBlank()) splitMemo = listOfNotNull(v.trim(), splitMemo?.takeIf { it.startsWith("[") }).joinToString(" ")
                '$' -> if (inSplit) {
                    amountOf(v)?.let { splits += ParsedSplit(splitCat, splitMemo, it) }
                    splitCat = null; splitMemo = null; inSplit = false
                }
                '^' -> {
                    if (date != null && amount != null) {
                        raws += Raw(date, amount, qty, action, payee?.ifBlank { null }, memo?.ifBlank { null }, category, splits.toList())
                    }
                    date = null; amount = null; memo = null; payee = null; qty = null; action = null; category = null
                    splits.clear(); splitCat = null; splitMemo = null; inSplit = false
                }
            }
        }
        val parts = raws.map { qifDateParts(it.date) }
        val resolved = when (order) {
            DateOrder.DMY, DateOrder.MDY -> order
            DateOrder.AUTO -> {
                val dayFirst = parts.any { it[0] > 12 }
                val monthFirst = parts.any { it[1] > 12 }
                require(!(dayFirst && monthFirst)) { "Inconsistent QIF dates: some are day/month, others month/day" }
                when { dayFirst -> DateOrder.DMY; monthFirst -> DateOrder.MDY; else -> ambiguous.takeIf { it != DateOrder.AUTO } ?: DateOrder.MDY }
            }
        }
        return raws.mapIndexed { i, r ->
            val (a, b, year) = parts[i]
            val d = runCatching { if (resolved == DateOrder.DMY) LocalDate.of(year, b, a) else LocalDate.of(year, a, b) }
                .getOrElse { throw IllegalArgumentException("Invalid QIF date ${r.date}") }
            ParsedRow(d, r.amount, r.qty, r.action, r.comment, category = r.category, splits = r.splits, payee = r.payee)
        }
    }

    /**
     * A QIF category field: "Category:Subcategory", possibly followed by "/Class". It is kept whole,
     * because category names may contain '/' (Money: "Auto/moto"); the class is told apart when the
     * category is looked up. A transfer ("[Account]") or an empty field gives null.
     */
    fun qifCategoryPath(v: String): String? {
        val s = v.trim()
        if (s.isEmpty() || s.startsWith("[")) return null
        return s
    }

    /** QIF category list (!Type:Cat): N name ("Category:Subcategory"), D description, I income, E expense. */
    fun qifCategories(text: String): List<QifCategory> {
        val out = mutableListOf<QifCategory>()
        var inCat = false
        var name: String? = null; var desc: String? = null; var income = false
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("!")) { inCat = line.lowercase().startsWith("!type:cat"); continue }
            if (!inCat) continue
            val v = line.drop(1)
            when (line[0]) {
                'N' -> name = v.trim()
                'D' -> desc = v.trim().ifEmpty { null }
                'I' -> income = true
                'E' -> income = false
                '^' -> {
                    name?.takeIf { it.isNotEmpty() }?.let { out += QifCategory(it, income, desc) }
                    name = null; desc = null; income = false
                }
            }
        }
        return out
    }

    /** Splits a QIF date (1/31'2024, 31/01/24, 01.31.2024...) into its two first numbers and a 4-digit year. */
    private fun qifDateParts(v: String): List<Int> {
        val s = v.replace("'", "/").replace(" ", "")
        val parts = s.split('/', '-', '.')
        require(parts.size == 3 && parts.all { p -> p.isNotEmpty() && p.all { it.isDigit() } }) { "Invalid QIF date $v" }
        val (a, b, c) = parts.map { it.toInt() }
        val year = if (c < 100) (if (c < 70) 2000 + c else 1900 + c) else c
        return listOf(a, b, year)
    }

    /** OFX / QFX (SGML or XML): STMTTRN with DTPOSTED, TRNAMT, NAME, MEMO, and UNITS for investment lines. */
    fun ofx(text: String): List<ParsedRow> {
        fun tag(block: String, name: String) = Regex("<$name>([^<\\r\\n]*)", RegexOption.IGNORE_CASE).find(block)?.groupValues?.get(1)?.trim()
        val blocks = Regex("<(STMTTRN|INVBUY|INVSELL|INCOME|BUYMF|SELLMF|BUYSTOCK|SELLSTOCK)>(.*?)</\\1>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .findAll(text).map { it.groupValues[1].uppercase() to it.groupValues[2] }.toList()
        return blocks.mapNotNull { (kind, b) ->
            val d = (tag(b, "DTPOSTED") ?: tag(b, "DTTRADE"))?.take(8) ?: return@mapNotNull null
            val amount = number(tag(b, "TRNAMT") ?: tag(b, "TOTAL"), ".") ?: return@mapNotNull null
            val type = when { kind.startsWith("BUY") || kind == "INVBUY" -> "BUY"; kind.startsWith("SELL") || kind == "INVSELL" -> "SELL"; kind == "INCOME" -> "DIVIDEND"; else -> null }
            // Investment totals are negative for buys from the cash point of view: flip to the position's view.
            val amt = if (type == "BUY" || type == "SELL") amount.negate() else amount
            ParsedRow(LocalDate.parse(d, DateTimeFormatter.BASIC_ISO_DATE), amt, number(tag(b, "UNITS"), "."), type,
                tag(b, "MEMO")?.ifBlank { null }, tag(b, "FITID")?.ifEmpty { null }, payee = tag(b, "NAME")?.ifBlank { null })
        }
    }

    /** The account number an OFX statement is for (ACCTID), to recognise the account on the next import. */
    fun ofxAccountId(text: String): String? =
        Regex("<ACCTID>([^<\\r\\n]*)", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)?.trim()?.ifEmpty { null }
}
