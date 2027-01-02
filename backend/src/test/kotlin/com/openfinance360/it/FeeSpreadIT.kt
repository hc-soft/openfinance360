package com.openfinance360.it

import org.junit.jupiter.api.Test
import java.math.BigDecimal
import kotlin.test.assertEquals

class FeeSpreadIT : IntegrationTest() {
    private fun number(node: tools.jackson.databind.JsonNode) = BigDecimal(node.asString()).setScale(4)

    @Test
    fun `a contract fee removes units from several holdings, all at once or not at all`() {
        val admin = newWorkspace()
        val contract = account(admin, "Assurance vie")
        val stoxx = position(admin, contract, "STOXX", "ETF_EQUITY")
        val world = position(admin, contract, "WORLD", "ETF_EQUITY")
        op(admin, stoxx, "2026-01-05", "BUY", "1000", "10")
        op(admin, world, "2026-01-05", "BUY", "2000", "5")
        val fee = listId(admin, "OPERATION_TYPE", "FEE")
        fun line(position: Long, amount: String, quantity: String) = mapOf(
            "positionId" to position, "operationTypeId" to fee, "operationDate" to "2026-03-21", "amount" to amount, "quantity" to quantity,
        )

        // One line refused: nothing is recorded.
        post(admin, "/api/v1/operations/batch", mapOf("operations" to listOf(line(stoxx, "-2", "-0.02"), line(-1, "-4", "-0.01"))), 404)
        assertEquals(2, get(admin, "/api/v1/operations?accountId=$contract").size())
        post(admin, "/api/v1/operations/batch", mapOf("operations" to emptyList<Any>()), 400)

        assertEquals(2, post(admin, "/api/v1/operations/batch", mapOf("operations" to listOf(line(stoxx, "-2", "-0.02"), line(world, "-4", "-0.01"))), 201).size())
        val after = get(admin, "/api/v1/positions/$stoxx?asOf=2026-03-31")["summary"]
        assertEquals(BigDecimal("9.9800"), number(after["quantity"]))
        assertEquals(BigDecimal("2.0000"), number(after["feesAndTaxes"]))
        assertEquals(BigDecimal("4.9900"), number(get(admin, "/api/v1/positions/$world?asOf=2026-03-31")["summary"]["quantity"]))
    }
}
