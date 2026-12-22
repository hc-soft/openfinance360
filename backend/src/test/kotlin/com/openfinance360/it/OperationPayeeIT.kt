package com.openfinance360.it

import com.openfinance360.security.WORKSPACE_HEADER
import org.junit.jupiter.api.Test
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders
import tools.jackson.databind.JsonNode
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OperationPayeeIT : IntegrationTest() {
    private fun JsonNode.text(field: String): String? = this[field]?.takeUnless { it.isNull }?.asString()

    private fun body(c: Caller, pos: Long, amount: String, payee: String?, comment: String?, type: String = "WITHDRAWAL", counterpart: Long? = null) = mapOf(
        "positionId" to pos, "operationDate" to "2026-01-06", "operationTypeId" to listId(c, "OPERATION_TYPE", type),
        "amount" to amount, "payee" to payee, "comment" to comment, "counterpartPositionId" to counterpart,
    )

    @Test
    fun `payee is kept apart on current accounts and joins the comment on life insurance`() {
        val admin = newWorkspace()
        val current = position(admin, account(admin, "Compte courant", "CASH"), "CC", "CASH")
        val life = position(admin, account(admin, "Assurance vie"), "FE", "EURO_FUND")
        val op = post(admin, "/api/v1/operations", body(admin, current, "-40", " Boulangerie ", "pain"), 201)[0]
        assertEquals("Boulangerie", op.text("payee"))
        assertEquals("pain", op.text("comment"))
        // Moved to the life insurance: nothing is lost.
        val moved = put(admin, "/api/v1/operations/${op["operationId"].asLong()}", body(admin, life, "-40", "Boulangerie", "pain"))[0]
        assertNull(moved.text("payee"))
        assertEquals("Boulangerie · pain", moved.text("comment"))
    }

    @Test
    fun `editing the life insurance side of a transfer keeps the payee of the other side`() {
        val admin = newWorkspace()
        val current = position(admin, account(admin, "Compte courant", "CASH"), "CC", "CASH")
        val life = position(admin, account(admin, "Assurance vie"), "FE", "EURO_FUND")
        val both = post(admin, "/api/v1/operations", body(admin, current, "-100", "Linxea", null, "TRANSFER", life), 201)
        val lifeSide = both.first { it["positionId"].asLong() == life }
        assertEquals("Linxea", lifeSide.text("comment"))
        val after = put(admin, "/api/v1/operations/${lifeSide["operationId"].asLong()}", body(admin, life, "100", null, "versement", "TRANSFER"))
        val currentSide = after.first { it["positionId"].asLong() == current }
        assertEquals("Linxea", currentSide.text("payee"))
        assertEquals("versement", currentSide.text("comment"))
    }

    @Test
    fun `QIF payee and memo are imported apart`() {
        val admin = newWorkspace()
        val current = position(admin, account(admin, "Compte courant", "CASH"), "CC", "CASH")
        val life = position(admin, account(admin, "Assurance vie"), "FE", "EURO_FUND")
        val qif = "!Type:Bank\nD25/12/2025\nT-12.50\nPBoulangerie\nMbûche\n^\nD26/12/2025\nT-5\nPKiosque\n^\n".toByteArray()
        fun import(pos: Long): List<JsonNode> {
            val res = mvc.perform(
                MockMvcRequestBuilders.multipart("/api/v1/import/preview?positionId=$pos&format=QIF").file(MockMultipartFile("file", "cc.qif", "text/plain", qif))
                    .header("Authorization", "Bearer ${admin.token}").header(WORKSPACE_HEADER, admin.workspaceId.toString()),
            ).andReturn().response
            assertEquals(200, res.status, res.contentAsString)
            post(admin, "/api/v1/import/confirm", mapOf("positionId" to pos, "fileName" to "cc.qif", "rows" to mapper.readTree(res.contentAsByteArray)["rows"]))
            return get(admin, "/api/v1/operations?positionId=$pos").sortedBy { it["operationDate"].asString() }
        }
        val ops = import(current)
        assertEquals(listOf<Pair<String?, String?>>("Boulangerie" to "bûche", "Kiosque" to null), ops.map { it.text("payee") to it.text("comment") })
        assertEquals(listOf<Pair<String?, String?>>(null to "Boulangerie · bûche", null to "Kiosque"), import(life).map { it.text("payee") to it.text("comment") })
    }
}
