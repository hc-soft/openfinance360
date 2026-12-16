package com.openfinance360.it

import org.junit.jupiter.api.Test
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders
import com.openfinance360.security.WORKSPACE_HEADER
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OperationCategoriesIT : IntegrationTest() {
    private fun category(c: Caller, name: String, kind: String = "EXPENSE", parentId: Long? = null, familyId: Long? = null) =
        post(c, "/api/v1/categories", mapOf("name" to name, "kind" to kind, "parentId" to parentId, "familyId" to familyId), 201)["categoryId"].asLong()

    @Test
    fun `categories have two levels and subcategories inherit kind and family`() {
        val admin = newWorkspace()
        val fixed = listId(admin, "EXPENSE_FAMILY", "FIXED")
        val home = category(admin, "Logement", familyId = fixed)
        val rent = category(admin, "Loyer", "INCOME", parentId = home)
        val all = get(admin, "/api/v1/categories")
        val sub = all.first { it["categoryId"].asLong() == rent }
        assertEquals("EXPENSE", sub["kind"].asString())
        assertEquals(fixed, sub["effectiveFamilyId"].asLong())
        assertEquals("Logement:Loyer", sub["path"].asString())
        // No third level, no duplicate name at the same place.
        post(admin, "/api/v1/categories", mapOf("name" to "X", "parentId" to rent), 400)
        post(admin, "/api/v1/categories", mapOf("name" to "logement", "kind" to "EXPENSE"), 409)
    }

    @Test
    fun `splits add up to the amount, allow negative lines and are refused on investment accounts`() {
        val admin = newWorkspace()
        val food = category(admin, "Alimentation")
        val market = category(admin, "Supermarché", parentId = food)
        val resto = category(admin, "Restaurant", parentId = food)
        val current = position(admin, account(admin, "Compte courant", "CASH"), "CC", "CASH")
        val withdrawal = listId(admin, "OPERATION_TYPE", "WITHDRAWAL")
        fun body(pos: Long, amount: String, splits: Any?) = mapOf(
            "positionId" to pos, "operationDate" to "2026-01-06", "operationTypeId" to withdrawal, "amount" to amount, "splits" to splits,
        )
        val ok = post(admin, "/api/v1/operations", body(current, "-80", listOf(
            mapOf("categoryId" to market, "amount" to "-95"), mapOf("categoryId" to resto, "amount" to "15", "memo" to "remboursement"),
        )), 201)[0]
        assertEquals(2, ok["splits"].size())
        post(admin, "/api/v1/operations", body(current, "-80", listOf(mapOf("categoryId" to market, "amount" to "-70"))), 400)
        // One line without amount takes the operation's; an edit of the amount moves it along.
        val single = post(admin, "/api/v1/operations", body(current, "-12.5", listOf(mapOf("categoryId" to market))), 201)[0]
        val id = single["operationId"].asLong()
        val edited = put(admin, "/api/v1/operations/$id", body(current, "-20", null))[0]
        assertEquals(0, edited["splits"][0]["amount"].decimalValue().compareTo(java.math.BigDecimal("-20")))
        // Filter by category includes subcategories.
        assertEquals(2, get(admin, "/api/v1/operations?categoryId=$food").size())
        val r = get(admin, "/api/v1/operations?categoryId=$resto"); assertEquals(1, r.size(), r.toString())
        // Investment wrappers are not categorised.
        val pea = position(admin, account(admin, "PEA", "PEA"), "ETF", "ETF_EQUITY")
        post(admin, "/api/v1/operations", body(pea, "-10", listOf(mapOf("categoryId" to market))), 400)
        // A used category is deleted only with a replacement.
        delete(admin, "/api/v1/categories/$food", 400)
        val other = category(admin, "Divers")
        delete(admin, "/api/v1/categories/$food?replaceWith=$other")
        assertEquals(2, get(admin, "/api/v1/operations?categoryId=$other").size())
    }

    @Test
    fun `QIF category list and categorised lines are imported`() {
        val admin = newWorkspace()
        val qif = "!Type:Cat\nNSalaire\nI\n^\nNAlimentation:Restaurant\nE\n^\nNAuto/moto:Carburant\nE\n^\n".toByteArray()
        val res = mvc.perform(
            MockMvcRequestBuilders.multipart("/api/v1/categories/import").file(MockMultipartFile("file", "categories.qif", "text/plain", qif))
                .header("Authorization", "Bearer ${admin.token}").header(WORKSPACE_HEADER, admin.workspaceId.toString()),
        ).andReturn().response
        assertEquals(200, res.status, res.contentAsString)
        assertEquals(5, get(admin, "/api/v1/categories").size()) // Salaire, Alimentation, Alimentation:Restaurant, Auto/moto, Auto/moto:Carburant
        val pos = position(admin, account(admin, "Compte courant", "CASH"), "CC", "CASH")
        val withdrawal = listId(admin, "OPERATION_TYPE", "WITHDRAWAL")
        val deposit = listId(admin, "OPERATION_TYPE", "DEPOSIT")
        post(admin, "/api/v1/import/confirm", mapOf(
            "positionId" to pos, "fileName" to "cc.qif", "rows" to listOf(
                // "/Hervé" is a QIF class; "Auto/moto" is a name with a slash.
                mapOf("date" to "2026-01-05", "amount" to "2000", "operationTypeId" to deposit, "operationTypeCode" to "DEPOSIT", "duplicate" to false, "category" to "Salaire/Hervé"),
                mapOf("date" to "2026-01-07", "amount" to "-40", "operationTypeId" to withdrawal, "operationTypeCode" to "WITHDRAWAL", "duplicate" to false, "category" to "Auto/moto:Carburant"),
                mapOf("date" to "2026-01-06", "amount" to "-80", "operationTypeId" to withdrawal, "operationTypeCode" to "WITHDRAWAL", "duplicate" to false,
                    "splits" to listOf(mapOf("category" to "Alimentation:Restaurant", "amount" to "-50"), mapOf("category" to "Transport:Essence", "amount" to "-20"))),
            ),
        ))
        val cats = get(admin, "/api/v1/categories")
        assertTrue(cats.any { it["path"].asString() == "Transport:Essence" && it["kind"].asString() == "EXPENSE" })
        val ops = get(admin, "/api/v1/operations?positionId=$pos")
        val byPath = cats.associate { it["categoryId"].asLong() to it["path"].asString() }
        assertEquals("Salaire", byPath[ops.first { it["amount"].decimalValue().signum() > 0 }["splits"][0]["categoryId"].asLong()])
        assertEquals("Auto/moto:Carburant", byPath[ops.first { it["amount"].decimalValue().compareTo(java.math.BigDecimal("-40")) == 0 }["splits"][0]["categoryId"].asLong()])
        assertEquals(5 + 2, cats.size()) // + Transport, Transport:Essence; no "Salaire/Hervé" nor "Auto"
        val split = ops.first { it["amount"].decimalValue().compareTo(java.math.BigDecimal("-80")) == 0 }["splits"]
        // The file's lines add up to -70: a remainder line keeps the total at -80.
        assertEquals(3, split.size())
        assertTrue(split[2]["categoryId"] == null || split[2]["categoryId"].isNull)
    }

    @Test
    fun `a file imported again fills the categories of operations that have none`() {
        val admin = newWorkspace()
        val pos = position(admin, account(admin, "Livret", "SAVINGS"), "LIV", "SAVINGS")
        val plain = op(admin, pos, "2026-02-01", "WITHDRAWAL", "-30")[0]["operationId"].asLong()
        val other = category(admin, "Déjà")
        val done = post(admin, "/api/v1/operations", mapOf(
            "positionId" to pos, "operationDate" to "2026-02-02", "operationTypeId" to listId(admin, "OPERATION_TYPE", "WITHDRAWAL"),
            "amount" to "-10", "splits" to listOf(mapOf("categoryId" to other)),
        ), 201)[0]["operationId"].asLong()
        val type = listId(admin, "OPERATION_TYPE", "WITHDRAWAL")
        fun row(date: String, amount: String, matched: Long, action: String) = mapOf(
            "date" to date, "amount" to amount, "operationTypeId" to type, "operationTypeCode" to "WITHDRAWAL", "duplicate" to true,
            "matchedOperationId" to matched, "action" to action, "category" to "Loisirs:Cinéma",
        )
        val res = post(admin, "/api/v1/import/confirm", mapOf(
            "positionId" to pos, "fileName" to "again.qif", "fillCategories" to true,
            "rows" to listOf(row("2026-02-01", "-30", plain, "CATEGORIZE"), row("2026-02-02", "-10", done, "CATEGORIZE")),
        ))
        assertEquals(0, res["created"].asInt())
        assertEquals(1, res["categorised"].asInt())
        val ops = get(admin, "/api/v1/operations?positionId=$pos")
        assertEquals(2, ops.size())
        val cinema = get(admin, "/api/v1/categories").first { it["path"].asString() == "Loisirs:Cinéma" }["categoryId"].asLong()
        assertEquals(cinema, ops.first { it["operationId"].asLong() == plain }["splits"][0]["categoryId"].asLong())
        // An operation that already has categories keeps them.
        assertEquals(other, ops.first { it["operationId"].asLong() == done }["splits"][0]["categoryId"].asLong())
    }
}
