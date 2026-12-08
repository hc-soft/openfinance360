package com.openfinance360.importexport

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
)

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
    val commentColumn: String? = null,
    val decimalSeparator: String = ",",
)

object Parsers {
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
        return lines.drop(m.skipRows).mapIndexedNotNull { n, line ->
            val cells = splitCsv(line, delimiter)
            val date = runCatching { LocalDate.parse(cells.getOrNull(di)?.trim(), fmt) }.getOrElse { throw IllegalArgumentException("Line ${n + m.skipRows + 1}: invalid date") }
            val credit = number(cells.getOrNull(ai), m.decimalSeparator)
            val debit = dbi?.let { number(cells.getOrNull(it), m.decimalSeparator) }
            val amount = (credit ?: BigDecimal.ZERO) - (debit?.abs() ?: BigDecimal.ZERO)
            if (credit == null && debit == null) return@mapIndexedNotNull null
            ParsedRow(date, amount, qi?.let { number(cells.getOrNull(it), m.decimalSeparator) }, ti?.let { cells.getOrNull(it)?.trim() }, ci?.let { cells.getOrNull(it)?.trim() })
        }
    }

    /** QIF (Microsoft Money, Quicken): D date, T amount, M memo, P payee, N action, Q quantity; ^ ends a record. */
    fun qif(text: String): List<ParsedRow> {
        val rows = mutableListOf<ParsedRow>()
        var date: LocalDate? = null; var amount: BigDecimal? = null; var memo: String? = null; var payee: String? = null
        var qty: BigDecimal? = null; var action: String? = null
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("!")) continue
            val v = line.drop(1)
            when (line[0]) {
                'D' -> date = qifDate(v)
                'T', 'U' -> amount = number(v, if (v.contains(',') && !v.contains('.')) "," else ".")
                'M' -> memo = v
                'P' -> payee = v
                'Q' -> qty = number(v, ".")
                'N' -> action = v
                '^' -> {
                    if (date != null && amount != null) rows += ParsedRow(date, amount, qty, action, listOfNotNull(payee, memo).joinToString(" · ").ifBlank { null })
                    date = null; amount = null; memo = null; payee = null; qty = null; action = null
                }
            }
        }
        return rows
    }

    private fun qifDate(v: String): LocalDate {
        val s = v.replace("'", "/").replace(" ", "")
        val parts = s.split('/', '-', '.')
        require(parts.size == 3) { "Invalid QIF date $v" }
        val (a, b, c) = parts.map { it.toInt() }
        val year = if (c < 100) (if (c < 70) 2000 + c else 1900 + c) else c
        // QIF is usually month/day/year; a first number above 12 means day/month/year.
        return if (a > 12) LocalDate.of(year, b, a) else LocalDate.of(year, a, b)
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
                listOfNotNull(tag(b, "NAME"), tag(b, "MEMO")).joinToString(" · ").ifBlank { null })
        }
    }
}
