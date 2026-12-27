package com.openfinance360.it

import com.openfinance360.banksync.MoneyFixture
import com.openfinance360.security.WORKSPACE_HEADER
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpMethod
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders
import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MoneySyncIT : IntegrationTest() {
    @Autowired lateinit var jdbc: JdbcClient

    private fun d(days: Long): LocalDate = LocalDate.now().minusDays(days)
    private fun newFile() = MoneyFixture(folder.resolve("comptes-${UUID.randomUUID()}.mny"))
    private fun connect(c: Caller, m: MoneyFixture, excluded: List<String> = emptyList()): Long =
        post(c, "/api/v1/money-sync/connections", mapOf("file" to m.file.fileName.toString(), "password" to MoneyFixture.PASSWORD, "excluded" to excluded))["bankConnectionId"].asLong()
    private fun accounts(c: Caller) = get(c, "/api/v1/bank-sync/connections").single()["accounts"]
    private fun external(c: Caller, name: String): Long = accounts(c).first { it["label"].asString() == name }["externalAccountId"].asLong()
    private fun link(c: Caller, name: String, positionId: Long) = put(c, "/api/v1/bank-sync/accounts/${external(c, name)}", mapOf("positionId" to positionId), 204)
    private fun sync(c: Caller, id: Long): JsonNode = post(c, "/api/v1/money-sync/connections/$id/sync", null).also { assertEquals(0, it["errors"].size(), it.toString()) }
    private fun ops(c: Caller, positionId: Long) = get(c, "/api/v1/operations?positionId=$positionId").toList()
    private fun amounts(c: Caller, positionId: Long) = ops(c, positionId).map { it["operationDate"].asString() to BigDecimal(it["amount"].asString()).setScale(2).toPlainString() }.toSet()

    @Test
    fun `first sync pairs the history already there, later ones add only the lines never seen`() {
        val admin = newWorkspace()
        val pos = position(admin, account(admin, "Livret A", "SAVINGS"), "LA", "SAVINGS")
        // In the app: imported from Money earlier, the second one redated by hand by 12 days, in both directions for the third.
        op(admin, pos, d(200).toString(), "DEPOSIT", "1000")
        op(admin, pos, d(88).toString(), "WITHDRAWAL", "-300")
        op(admin, pos, d(60).toString(), "DEPOSIT", "75")
        val money = newFile()
        money.edit {
            account(10, "Livret A Test")
            line(1, 10, d(400), "12")          // deliberately not in the app
            line(2, 10, d(200), "1000")
            line(3, 10, d(100), "-300")        // redated later in the app
            line(4, 10, d(40), "75")           // redated earlier: after the last operation, yet not new
            line(5, 10, d(20), "50", memo = "nouveau")
        }
        val id = connect(admin, money)
        val secret = jdbc.sql("select secret from bank_connection where bank_connection_id = ?").param(id).query(ByteArray::class.java).single()
        assertTrue(String(secret).startsWith("v1:") && !String(secret).contains(MoneyFixture.PASSWORD))
        val view = get(admin, "/api/v1/bank-sync/connections").toString()
        assertTrue(MoneyFixture.PASSWORD !in view && "MONEY" in view)
        // Nothing is read into the app until an account is linked.
        assertEquals(0, sync(admin, id)["read"].asInt())
        link(admin, "Livret A Test", pos)

        val plan = get(admin, "/api/v1/money-sync/connections/$id/preview").single()
        assertEquals(true, plan["first"].asBoolean())
        assertEquals(d(60).toString(), plan["since"].asString())
        assertEquals(listOf(3, 1), listOf(plan["matched"].asInt(), plan["leftOut"].asInt()))
        assertEquals("nouveau", plan["newLines"].single()["label"].asString())
        assertEquals(3, ops(admin, pos).size, "a preview records nothing")

        val first = sync(admin, id)
        assertEquals(listOf(1, 3), listOf(first["created"].asInt(), first["linked"].asInt()))
        val expected = setOf(d(200).toString() to "1000.00", d(88).toString() to "-300.00", d(60).toString() to "75.00", d(20).toString() to "50.00")
        assertEquals(expected, amounts(admin, pos))
        assertEquals(0, sync(admin, id)["created"].asInt())

        // Redated or deleted in the app, changed in Money: nothing comes back. A line entered late in Money is new, whatever its date.
        val added = ops(admin, pos).first { it["comment"]?.asString() == "nouveau" }["operationId"].asLong()
        delete(admin, "/api/v1/operations/$added")
        jdbc.sql("update operation set operation_date = operation_date - 30 where position_id = ? and amount = 75").param(pos).update()
        money.edit {
            changeAmount(2, "1001")
            line(6, 10, d(300), "7")
            line(7, 10, d(5), "75")            // a second, real 75
        }
        val later = sync(admin, id)
        assertEquals(listOf(2, 0, 1), listOf(later["created"].asInt(), later["linked"].asInt(), later["changed"].asInt()))
        assertEquals(
            setOf(d(200).toString() to "1000.00", d(88).toString() to "-300.00", d(90).toString() to "75.00", d(300).toString() to "7.00", d(5).toString() to "75.00"),
            amounts(admin, pos),
        )
        val last = sync(admin, id)
        assertEquals(listOf(0, 0), listOf(last["created"].asInt(), last["changed"].asInt()))
    }

    @Test
    fun `an account kept in step by the bank too is not doubled`() {
        val admin = newWorkspace()
        val pos = position(admin, account(admin, "Compte joint", "CASH"), "CJ", "CASH")
        op(admin, pos, d(30).toString(), "WITHDRAWAL", "-20")
        // Lines of the bank carry its own transaction id, which Money does not know.
        jdbc.sql("update operation set external_id = 'BANK-1', source = 'SYNC' where position_id = ?").param(pos).update()
        val money = newFile()
        money.edit { account(10, "Joint"); line(1, 10, d(32), "-20"); line(2, 10, d(10), "-20") }
        val id = connect(admin, money)
        link(admin, "Joint", pos)
        val r = sync(admin, id)
        assertEquals(listOf(1, 1), listOf(r["created"].asInt(), r["linked"].asInt()))
        assertEquals(2, ops(admin, pos).size)
    }

    @Test
    fun `creates an account with its whole history, payees, categories and opening balance`() {
        val admin = newWorkspace()
        val money = newFile()
        money.edit {
            account(10, "Compte courant", opening = "100", openedOn = d(500))
            account(11, "#Zoé"); account(12, "Vieux livret", closed = true)
            payee(1, "Employeur"); category(500, "Salaire", 130)
            line(1, 10, d(450), "2000", payee = 1, category = 500)
            line(2, 10, d(449), "-60"); line(3, 10, d(449), "-50", category = 500); part(3, 2, 0); line(4, 10, d(449), "-10"); part(4, 2, 1)
            line(5, 11, d(10), "5")
        }
        val id = connect(admin, money, listOf("#Zoé"))
        assertEquals(listOf("Compte courant", "Vieux livret"), accounts(admin).toList().map { it["label"].asString() })
        assertEquals(true, accounts(admin).first { it["label"].asString() == "Vieux livret" }["ignored"].asBoolean())
        val holder = get(admin, "/api/v1/workspace/holders").first()["holderId"].asLong()
        val pos = post(admin, "/api/v1/bank-sync/accounts/${external(admin, "Compte courant")}/create", mapOf(
            "holderId" to holder, "name" to "Courant", "accountTypeId" to listId(admin, "ACCOUNT_TYPE", "CASH"), "assetClassId" to listId(admin, "ASSET_CLASS", "CASH"),
        ))["positionId"].asLong()
        assertEquals(3, sync(admin, id)["created"].asInt())
        val all = ops(admin, pos)
        assertEquals(3, all.size, "the whole history adds up: no extra opening balance")
        val salary = all.first { it["payee"]?.asString() == "Employeur" }
        assertEquals(1, salary["splits"].size())
        assertEquals(2, all.first { it["operationDate"].asString() == d(449).toString() }["splits"].size())
        val a = accounts(admin).first { it["label"].asString() == "Compte courant" }
        assertEquals(0, BigDecimal("2040").compareTo(BigDecimal(a["appBalance"].asString())))
        assertEquals(0, BigDecimal("2040").compareTo(BigDecimal(a["lastBalance"].asString())))

        // Excluding an account later removes it from the list; what was recorded stays.
        put(admin, "/api/v1/money-sync/connections/$id", mapOf("file" to money.file.fileName.toString(), "excluded" to listOf("courant", "zoé")), 204)
        assertEquals(listOf("Vieux livret"), accounts(admin).toList().map { it["label"].asString() })
        assertEquals(3, ops(admin, pos).size)
    }

    /** A multipart request with the file and, for a creation, the settings; returns the answer. */
    private fun send(c: Caller, method: HttpMethod, path: String, m: MoneyFixture, settings: Map<String, Any?>? = null, expect: Int = 200): JsonNode {
        val req = MockMvcRequestBuilders.multipart(method, path).file(MockMultipartFile("file", "C:\\Users\\me\\comptes.mny", null, Files.readAllBytes(m.file)))
        settings?.let { req.file(MockMultipartFile("settings", "", "application/json", mapper.writeValueAsBytes(it))) }
        val res = mvc.perform(req.header("Authorization", "Bearer ${c.token}").header(WORKSPACE_HEADER, c.workspaceId.toString())).andReturn().response
        assertEquals(expect, res.status, res.contentAsString)
        return if (res.contentAsString.isBlank()) mapper.nullNode() else mapper.readTree(res.contentAsString)
    }
    private fun fields(c: Caller) = get(c, "/api/v1/bank-sync/connections").single()["fields"]
    private fun uploads(id: Long) = jdbc.sql("select content from money_upload where bank_connection_id = ?").param(id).query(ByteArray::class.java).list()

    @Test
    fun `an uploaded file is stored encrypted, then deleted once synchronised`() {
        val admin = newWorkspace()
        val pos = position(admin, account(admin, "Livret A", "SAVINGS"), "LA", "SAVINGS")
        val money = newFile()
        money.edit { account(10, "Livret"); line(1, 10, d(20), "50") }
        val settings = mapOf("password" to MoneyFixture.PASSWORD, "keepFile" to false)
        assertEquals("money_password", send(admin, HttpMethod.POST, "/api/v1/money-sync/connections", money, settings + ("password" to "no"), 400)["code"].asString())
        val id = send(admin, HttpMethod.POST, "/api/v1/money-sync/connections", money, settings)["bankConnectionId"].asLong()
        assertEquals(listOf("comptes.mny", "UPLOAD", "true"), listOf("file", "source", "stored").map { fields(admin)[it].asString() })
        val plain = Files.readAllBytes(money.file)
        assertTrue(uploads(id).single()!!.let { it.size > plain.size && !it.copyOfRange(12, 1012).contentEquals(plain.copyOf(1000)) })

        // Nothing linked yet: nothing was read, the file stays.
        sync(admin, id)
        assertEquals(1, uploads(id).size)
        link(admin, "Livret", pos)
        assertEquals(1, get(admin, "/api/v1/money-sync/connections/$id/preview").single()["newLines"].size())
        assertEquals(1, sync(admin, id)["created"].asInt())
        assertEquals(0, uploads(id).size)
        assertEquals("false", fields(admin)["stored"].asString())
        assertEquals("money_upload_needed", post(admin, "/api/v1/money-sync/connections/$id/sync", null, 400)["code"].asString())

        // A newer file adds only what is new.
        money.edit { line(2, 10, d(3), "70") }
        send(admin, HttpMethod.PUT, "/api/v1/money-sync/connections/$id/file", money, expect = 204)
        assertEquals(1, sync(admin, id)["created"].asInt())
        assertEquals(2, ops(admin, pos).size)
        assertEquals(0, uploads(id).size)
        send(newWorkspace(), HttpMethod.PUT, "/api/v1/money-sync/connections/$id/file", money, expect = 404)
    }

    @Test
    fun `an uploaded file can be kept, until it is deleted or no longer wanted`() {
        val admin = newWorkspace()
        val pos = position(admin, account(admin, "Livret A", "SAVINGS"), "LA", "SAVINGS")
        val money = newFile()
        money.edit { account(10, "Livret"); line(1, 10, d(20), "50") }
        val id = send(admin, HttpMethod.POST, "/api/v1/money-sync/connections", money, mapOf("password" to MoneyFixture.PASSWORD, "keepFile" to true))["bankConnectionId"].asLong()
        link(admin, "Livret", pos)
        assertEquals(1, sync(admin, id)["created"].asInt())
        assertEquals(0, sync(admin, id)["created"].asInt())
        assertEquals(1, uploads(id).size)
        delete(admin, "/api/v1/money-sync/connections/$id/file")
        assertEquals(0, uploads(id).size)

        send(admin, HttpMethod.PUT, "/api/v1/money-sync/connections/$id/file", money, expect = 204)
        sync(admin, id)
        put(admin, "/api/v1/money-sync/connections/$id", mapOf("keepFile" to false), 204)
        assertEquals(0, uploads(id).size, "already synchronised: deleted at once")
        assertEquals(1, ops(admin, pos).size)
    }

    @Test
    fun `wrong password, unknown file and non administrators are refused`() {
        val admin = newWorkspace()
        val file = newFile().file.fileName.toString()
        assertEquals("money_password", post(admin, "/api/v1/money-sync/connections", mapOf("file" to file, "password" to "no"), 400)["code"].asString())
        assertEquals("money_no_file", post(admin, "/api/v1/money-sync/connections", mapOf("file" to "../$file", "password" to "x"), 400)["code"].asString())
        assertEquals(0, get(admin, "/api/v1/bank-sync/connections").size())
        get(memberOf(admin, com.openfinance360.workspace.Role.USER), "/api/v1/money-sync/files", 403)
        // Another workspace cannot use the connection.
        val id = connect(admin, MoneyFixture(folder.resolve("autre-${UUID.randomUUID()}.mny")))
        post(newWorkspace(), "/api/v1/money-sync/connections/$id/sync", null, 404)
    }

    companion object {
        private val folder: Path = Files.createTempDirectory("money-it")

        @JvmStatic
        @DynamicPropertySource
        fun props(r: DynamicPropertyRegistry) { r.add("of360.bank-sync.money-path") { folder.toString() } }
    }
}
