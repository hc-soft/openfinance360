package com.openfinance360.importexport

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.assertEquals

class ParsersTest {
    private fun qif(vararg dates: String) = dates.joinToString("") { "D$it\nT10.00\n^\n" }.let { "!Type:Bank\n$it" }

    @Test
    fun `QIF day-first file is read day-first even for days up to 12`() {
        // 25/12 shows the file is day/month: 06/01 must be 6 January, not 1 June.
        val rows = Parsers.qif(qif("06/01/2024", "25/12/2024"))
        assertEquals(listOf(LocalDate.of(2024, 1, 6), LocalDate.of(2024, 12, 25)), rows.map { it.date })
    }

    @Test
    fun `QIF month-first file is read month-first`() {
        val rows = Parsers.qif(qif("1/6'2024", "12/25'2024"))
        assertEquals(listOf(LocalDate.of(2024, 1, 6), LocalDate.of(2024, 12, 25)), rows.map { it.date })
    }

    @Test
    fun `QIF ambiguous file follows the fallback order`() {
        assertEquals(LocalDate.of(2024, 1, 6), Parsers.qif(qif("06/01/2024"), ambiguous = Parsers.DateOrder.DMY).single().date)
        assertEquals(LocalDate.of(2024, 6, 1), Parsers.qif(qif("06/01/2024")).single().date)
    }

    @Test
    fun `QIF explicit order wins and two-digit years are expanded`() {
        assertEquals(LocalDate.of(2008, 3, 4), Parsers.qif(qif("04/03/08"), Parsers.DateOrder.DMY).single().date)
    }

    @Test
    fun `QIF file mixing both orders is rejected`() {
        assertThrows<IllegalArgumentException> { Parsers.qif(qif("25/01/2024", "01/25/2024")) }
    }

    @Test
    fun `QIF keeps amount, action and memo`() {
        val row = Parsers.qif("!Type:Bank\nD31/12/2025\nT1234.56\nNINTEREST\nPBank\nMYear 2025\n^\n").single()
        assertEquals(BigDecimal("1234.56"), row.amount)
        assertEquals("INTEREST", row.typeCode)
        assertEquals("Bank", row.payee)
        assertEquals("Year 2025", row.comment)
        // Fingerprints of lines imported before payees existed were computed on this text.
        assertEquals("Bank · Year 2025", row.label)
    }

    @Test
    fun `OFX keeps the transaction id and the account number`() {
        val ofx = """OFXHEADER:100
<OFX><BANKMSGSRSV1><STMTTRNRS><STMTRS><BANKACCTFROM><BANKID>40618<ACCTID>00012345678<ACCTTYPE>SAVINGS</BANKACCTFROM>
<BANKTRANLIST><STMTTRN><TRNTYPE>CREDIT<DTPOSTED>20260115<TRNAMT>100.00<FITID>ABC123<NAME>VIR LIVRET</STMTTRN></BANKTRANLIST>
</STMTRS></STMTTRNRS></BANKMSGSRSV1></OFX>"""
        val row = Parsers.ofx(ofx).single()
        assertEquals("ABC123", row.externalId)
        assertEquals(BigDecimal("100.00"), row.amount)
        assertEquals("00012345678", Parsers.ofxAccountId(ofx))
    }

    @Test
    fun `CSV reads an optional transaction id column`() {
        val rows = Parsers.csv("Date;Montant;Id\n15/01/2026;10,00;X1\n16/01/2026;5,00;\n", CsvMapping(idColumn = "Id"))
        assertEquals(listOf("X1", null), rows.map { it.externalId })
    }

    @Test
    fun `QIF category and splits are read, transfers are not categories`() {
        val text = """
            !Type:Bank
            D06/01/2026
            T-80.00
            PCarrefour
            SAlimentation:Supermarché
            ${'$'}-95.00
            SAlimentation:Restaurant
            Eremboursement
            ${'$'}15.00
            ^
            D07/01/2026
            T2000.00
            LSalaire/Hervé
            ^
            D08/01/2026
            T-50.00
            L[Livret A]
            ^
        """.trimIndent()
        val rows = Parsers.qif(text)
        assertEquals(3, rows.size)
        assertEquals(
            listOf(ParsedSplit("Alimentation:Supermarché", null, BigDecimal("-95.00")), ParsedSplit("Alimentation:Restaurant", "remboursement", BigDecimal("15.00"))),
            rows[0].splits,
        )
        // Kept whole: names may contain '/'; the class is told apart on lookup.
        assertEquals("Salaire/Hervé", rows[1].category)
        assertEquals(null, rows[2].category)
        assertEquals(emptyList(), rows[2].splits)
    }

    @Test
    fun `QIF category list gives paths and kinds`() {
        val text = "!Type:Cat\nNSalaire\nI\n^\nNAlimentation\nE\n^\nNAlimentation:Restaurant\nDSorties\nE\n^\n!Type:Bank\nD01/01/2026\nT1\n^\n"
        assertEquals(
            listOf(QifCategory("Salaire", true, null), QifCategory("Alimentation", false, null), QifCategory("Alimentation:Restaurant", false, "Sorties")),
            Parsers.qifCategories(text),
        )
        // The transaction part of the same file still reads its one operation.
        assertEquals(1, Parsers.qif(text).size)
    }
}
