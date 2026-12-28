package com.openfinance360.it

import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class DeferredCardIT : IntegrationTest() {
    private fun card(c: Caller, name: String, from: Long?) = post(
        c, "/api/v1/accounts",
        mapOf("name" to name, "accountTypeId" to listId(c, "ACCOUNT_TYPE", "DEFERRED_CARD"), "settlementAccountId" to from, "cardDebitDay" to 4), 201,
    )["accountId"].asLong()

    private fun positionOf(c: Caller, account: Long) = get(c, "/api/v1/accounts/$account/positions")[0]["positionId"].asLong()
    private fun overview(c: Caller, card: Long) = get(c, "/api/v1/accounts/$card/card")
    private fun money(node: tools.jackson.databind.JsonNode) = BigDecimal(node.asString()).setScale(2)

    private val lastMonth = YearMonth.now().minusMonths(1)
    private val debitDate: LocalDate = YearMonth.now().atDay(4)

    @Test
    fun `two cards of a current account are debited by transfers`() {
        val admin = newWorkspace()
        val current = account(admin, "Compte chèque", "CASH")
        val currentPosition = position(admin, current, "CC", "CASH")
        val first = card(admin, "Carte Hervé", current)
        val second = card(admin, "Carte courses", current)
        val cardPosition = positionOf(admin, first)
        op(admin, cardPosition, lastMonth.atDay(10).toString(), "WITHDRAWAL", "-100")
        op(admin, positionOf(admin, second), lastMonth.atDay(12).toString(), "WITHDRAWAL", "-25.50")

        val before = overview(admin, first)
        assertEquals(BigDecimal("100.00"), money(before["toDebit"]))
        assertEquals(debitDate.toString(), before["nextDebitDate"].asString())
        assertEquals(2, get(admin, "/api/v1/accounts/$current/cards").size())

        val request = mapOf("cutoff" to lastMonth.atEndOfMonth().toString())
        val after = post(admin, "/api/v1/accounts/$first/card/debits", request)
        assertEquals(BigDecimal("0.00"), money(after["toDebit"]))
        val debit = get(admin, "/api/v1/operations?positionId=$currentPosition")[0]
        assertEquals("TRANSFER", debit["operationTypeCode"].asString())
        assertEquals(BigDecimal("-100.00"), money(debit["amount"]))
        // Asked twice: nothing more is recorded.
        post(admin, "/api/v1/accounts/$first/card/debits", request, 400)
    }

    @Test
    fun `the line the current account already has becomes the debit`() {
        val admin = newWorkspace()
        val current = account(admin, "Compte chèque", "CASH")
        val currentPosition = position(admin, current, "CC", "CASH")
        val card = card(admin, "Carte", current)
        op(admin, positionOf(admin, card), lastMonth.atDay(10).toString(), "WITHDRAWAL", "-80")
        val line = op(admin, currentPosition, debitDate.toString(), "WITHDRAWAL", "-80")[0]["operationId"].asLong()

        val before = overview(admin, card)
        // Already paid by the bank: not to be counted a second time.
        assertEquals(BigDecimal("0.00"), money(before["toDebit"]))
        assertEquals(line, before["statements"][0]["bankOperationId"].asLong())

        val after = post(admin, "/api/v1/accounts/$card/card/debits", mapOf("cutoff" to lastMonth.atEndOfMonth().toString()))
        assertNull(after["statements"][0]["bankOperationId"]?.takeUnless { it.isNull })
        assertEquals(BigDecimal("0.00"), money(after["statements"][0]["remaining"]))
        val ops = get(admin, "/api/v1/operations?positionId=$currentPosition")
        assertEquals(1, ops.size())
        assertNotNull(ops[0]["transferId"].asString())
        assertEquals(2, get(admin, "/api/v1/operations?accountId=$card").size())
    }

    @Test
    fun `the paying account must be a current account and other types keep no card settings`() {
        val admin = newWorkspace()
        val current = account(admin, "Compte chèque", "CASH")
        val first = card(admin, "Carte", current)
        post(admin, "/api/v1/accounts", mapOf("name" to "X", "accountTypeId" to listId(admin, "ACCOUNT_TYPE", "DEFERRED_CARD"), "settlementAccountId" to first), 400)
        val plain = post(admin, "/api/v1/accounts", mapOf("name" to "Y", "accountTypeId" to listId(admin, "ACCOUNT_TYPE", "CASH"), "settlementAccountId" to current), 201)
        assertNull(plain["settlementAccountId"]?.takeUnless { it.isNull })
        get(admin, "/api/v1/accounts/$current/card", 400)
    }
}
