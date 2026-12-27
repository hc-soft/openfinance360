package com.openfinance360.banksync

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.math.BigDecimal
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MoneyFileTest {
    @TempDir lateinit var dir: Path

    @Test
    fun `reads accounts, categories, splits and transfers of a protected file`() {
        val d = LocalDate.of(2026, 11, 3)
        val money = MoneyFixture(dir.resolve("comptes.mny"))
        money.edit {
            account(10, "Compte courant", opening = "100.50", openedOn = LocalDate.of(2026, 1, 1))
            account(11, "Livret A")
            account(12, "#Zoé - Livret")
            account(13, "Ancien compte", closed = true)
            payee(1, "Supermarché"); category(500, "Alimentation", 131); category(501, "Épicerie", 500, 2)
            line(100, 10, d, "-42.10", payee = 1, memo = "courses", category = 501)
            line(101, 10, d.plusDays(1), "-60", payee = 1)                                  // split in two
            line(102, 10, d.plusDays(1), "-50", category = 501); part(102, 101, 0)
            line(103, 10, d.plusDays(1), "-10", memo = "cadeau"); part(103, 101, 1)
            line(104, 10, d.plusDays(2), "-200"); line(105, 11, d.plusDays(2), "200"); transfer(104, 105)
            line(106, 10, d.plusDays(3), "-9.99", flags = MoneyFixture.SCHEDULED)            // a bill to come, not entered
            line(107, 10, d.plusDays(4), "0")
            line(108, 12, d, "5")
        }
        val before = Files.readAllBytes(money.file)
        val accounts = MoneyFile.read(money.file, MoneyFixture.PASSWORD, listOf("#zoe")).associateBy { it.name }
        assertContentEquals(before, Files.readAllBytes(money.file))

        assertNull(accounts["#Zoé - Livret"])
        assertEquals(true, accounts.getValue("Ancien compte").closed)
        val current = accounts.getValue("Compte courant")
        assertEquals("EUR", current.currency)
        assertEquals("CHECKING", current.kind)
        assertEquals("LIVRET_A", accounts.getValue("Livret A").kind)
        assertEquals(listOf(0L, 100L, 101L, 104L), current.lines.map { it.id })
        assertEquals(BigDecimal("-201.60"), current.balance(d.plusDays(5)))
        assertEquals(BigDecimal("58.40"), current.balance(d))
        val (_, shopping, split, transfer) = current.lines
        assertEquals("Alimentation:Épicerie", shopping.category)
        assertEquals("Supermarché · courses · Alimentation:Épicerie", shopping.label)
        assertEquals(listOf("Alimentation:Épicerie", null), split.splits.map { it.category })
        assertEquals("cadeau", split.splits[1].memo)
        assertEquals("[Livret A]", transfer.transfer)
        assertEquals("[Compte courant]", accounts.getValue("Livret A").lines.single().transfer)
    }

    @Test
    fun `refuses a wrong password and other files`() {
        val money = MoneyFixture(dir.resolve("comptes.mny"))
        assertThrows<MoneyPasswordException> { MoneyFile.read(money.file, "wrong") }
        val other = Files.writeString(dir.resolve("other.mny"), "not a Money file")
        assertThrows<MoneyFileException> { MoneyFile.read(other, "") }
    }
}
