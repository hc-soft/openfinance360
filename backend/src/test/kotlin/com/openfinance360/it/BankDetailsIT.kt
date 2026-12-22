package com.openfinance360.it

import com.openfinance360.workspace.Role
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import tools.jackson.databind.JsonNode
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BankDetailsIT : IntegrationTest() {
    @Autowired lateinit var jdbc: JdbcClient

    private val bankIban = "FR7630004000031234567890143"
    private fun JsonNode.text(field: String): String? = this[field]?.takeUnless { it.isNull }?.asString()

    /** A bank account linked to the position, as the synchronisation records it. */
    private fun link(c: Caller, position: Long, iban: String) {
        val connection = jdbc.sql(
            "insert into bank_connection (workspace_id, name, connector) values (?, 'Banque', 'WOOB') returning bank_connection_id",
        ).param(c.workspaceId).query(Long::class.java).single()
        jdbc.sql("insert into external_account (workspace_id, bank_connection_id, external_id, label, position_id, iban, owner_name) values (?, ?, ?, 'Compte chèque', ?, ?, 'M. JEAN DUPONT')")
            .param(c.workspaceId).param(connection).param("X$position").param(position).param(iban).update()
    }

    @Test
    fun `IBAN of the bank, then the one typed by hand`() {
        val admin = newWorkspace()
        val id = account(admin, "Compte courant", "CASH")
        val path = "/api/v1/accounts/$id/bank-details"
        assertEquals(0, get(admin, path)["details"].size())

        link(admin, position(admin, id, "CC", "CASH"), bankIban)
        val fromBank = put(admin, path, mapOf("bic" to "bnpafrpp"))["details"].single()
        assertEquals("BANK", fromBank.text("source"))
        assertEquals(bankIban, fromBank.text("iban"))
        assertEquals("BNPAFRPP", fromBank.text("bic"))
        assertEquals("M. JEAN DUPONT", fromBank.text("holder"))

        put(admin, path, mapOf("iban" to "gb82 west 1234 5698 7654 32"))
        val typed = get(admin, path)
        assertEquals("GB82WEST12345698765432", typed["details"].single().text("iban"))
        assertEquals("MANUAL", typed["details"].single().text("source"))
        assertNull(typed.text("bic"))

        assertEquals("invalid_iban", put(admin, path, mapOf("iban" to "FR7630004000031234567890144"), 400).text("code"))
        assertEquals("invalid_bic", put(admin, path, mapOf("bic" to "BNP"), 400).text("code"))
        // Editing the account keeps them.
        val account = get(admin, "/api/v1/accounts/$id")["account"]
        put(admin, "/api/v1/accounts/$id", mapOf("name" to "Compte joint", "accountTypeId" to account["accountTypeId"].asLong()))
        assertEquals("GB82WEST12345698765432", get(admin, path).text("iban"))
    }

    @Test
    fun `a masked number from the bank is not shown as an IBAN`() {
        val admin = newWorkspace()
        val id = account(admin, "Compte courant", "CASH")
        link(admin, position(admin, id, "CC", "CASH"), "FR76XXXXXXXXXXXXXXXXXXX0143")
        assertEquals(0, get(admin, "/api/v1/accounts/$id/bank-details")["details"].size())
    }

    @Test
    fun `the complete IBAN is for those who can edit the account`() {
        val admin = newWorkspace()
        val id = account(admin, "Compte courant", "CASH")
        val reader = memberOf(admin, Role.USER)
        put(admin, "/api/v1/accounts/$id/permissions", mapOf("userId" to reader.userId, "accessLevel" to "READ"))
        get(reader, "/api/v1/accounts/$id")
        get(reader, "/api/v1/accounts/$id/bank-details", 403)
        put(reader, "/api/v1/accounts/$id/bank-details", mapOf("iban" to bankIban), 403)
        get(newWorkspace(), "/api/v1/accounts/$id/bank-details", 404)
    }
}
