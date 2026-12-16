package com.openfinance360.it

import com.openfinance360.banksync.BankSyncService
import com.openfinance360.banksync.BankTransaction
import com.openfinance360.banksync.WoobAccount
import com.openfinance360.banksync.WoobBridge
import com.openfinance360.banksync.WoobChoice
import com.openfinance360.banksync.WoobFetch
import com.openfinance360.banksync.WoobField
import com.openfinance360.banksync.WoobModule
import com.openfinance360.banksync.WoobPrompt
import com.openfinance360.banksync.WoobResult
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.simple.JdbcClient
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** In-memory Woob bridge: one bank that asks for an SMS code once, then trusts the session state. */
class FakeWoob : WoobBridge {
    var transactions: List<BankTransaction> = emptyList()
    var checking: List<BankTransaction> = emptyList()
    val requests = mutableListOf<WoobFetch>()
    override val configured = true
    override fun modules() = listOf(
        WoobModule("cragr", "Crédit Agricole", listOf(
            WoobField("website", "Caisse Régionale", false, true, null, listOf(WoobChoice("www.ca-paris.fr", "Ile-de-France")), null),
            WoobField("login", "Identifiant", false, false, "", null, null),
            WoobField("password", "Code personnel", true, false, "", null, null),
        )),
    )
    override fun fetch(req: WoobFetch): WoobResult {
        requests += req
        if (req.state == null && req.answers["code"] != "4242") {
            return if (req.interactive) WoobResult("NEED_INPUT", "CODE", "Code reçu par SMS", WoobPrompt("CODE", "Code reçu par SMS", listOf("code")), emptyList(), """{"step":"sms"}""")
            else WoobResult("ERROR", "NEED_INTERACTIVE", "Confirmation needed", null, emptyList(), null)
        }
        val accounts = listOf(
            WoobAccount("CC1", "Compte chèque", "CHECKING", "EUR", BigDecimal("812.50"), if ("CC1" in req.accounts) checking else null,
                iban = "FR76 3000 4000 0312 3456 7890 143", number = "XXXXXXX0143", owner = "M. JEAN DUPONT", ownership = "owner"),
            WoobAccount("LA1", "Livret A", "LIVRET_A", "EUR", BigDecimal("1162.34"), if ("LA1" in req.accounts) transactions.filter { req.since == null || !it.bookingDate.isBefore(req.since) } else null),
        )
        return WoobResult("OK", null, null, null, accounts, """{"trusted":true}""")
    }
}

@TestConfiguration(proxyBeanMethods = false)
class FakeWoobConfig {
    @Bean @Primary
    fun fakeWoob() = FakeWoob()
}

@Import(FakeWoobConfig::class)
class BankSyncIT : IntegrationTest() {
    @Autowired lateinit var bank: FakeWoob
    @Autowired lateinit var jdbc: JdbcClient
    @Autowired lateinit var service: BankSyncService

    private val login = mapOf("website" to "www.ca-paris.fr", "login" to "12345678901", "password" to "123456")

    @Test
    fun `connect with an SMS code, link, sync with matching, create an account from the bank`() {
        val admin = newWorkspace()
        val pos = position(admin, account(admin, "Livret A", "SAVINGS"), "LA", "SAVINGS")
        val d = { days: Long -> LocalDate.now().minusDays(days) }
        op(admin, pos, d(20).toString(), "DEPOSIT", "1000") // typed by hand; the bank books it the next day

        val first = post(admin, "/api/v1/bank-sync/connections", mapOf("module" to "cragr", "params" to login))
        assertEquals("CODE", first["prompt"]["kind"].asString())
        val pending = get(admin, "/api/v1/bank-sync/connections").single()
        assertEquals("PENDING", pending["status"].asString())
        assertEquals("Code reçu par SMS", pending["prompt"]["message"].asString())
        assertEquals("www.ca-paris.fr", pending["fields"]["website"].asString())
        assertTrue(pending["fields"]["password"] == null && pending["fields"]["login"] == null)
        val id = pending["bankConnectionId"].asLong()
        val stored = jdbc.sql("select secret from bank_connection where bank_connection_id = ?").param(id).query(ByteArray::class.java).single()
        assertTrue(String(stored).startsWith("v1:") && !String(stored).contains("123456"))

        val answered = post(admin, "/api/v1/bank-sync/connections/$id/sync", mapOf("answers" to mapOf("code" to "4242")))
        assertTrue(answered["prompt"]?.isNull ?: true)
        assertEquals("""{"step":"sms"}""", bank.requests.last().state)
        val connection = get(admin, "/api/v1/bank-sync/connections").single()
        assertEquals("OK", connection["status"].asString())
        assertTrue(connection["prompt"] == null || connection["prompt"].isNull)
        val livret = connection["accounts"].first { it["label"].asString() == "Livret A" }
        assertEquals("SAVINGS", livret["suggestedAccountType"].asString())
        assertEquals(0, BigDecimal("1162.34").compareTo(BigDecimal(livret["lastBalance"].asString())))

        put(admin, "/api/v1/bank-sync/accounts/${livret["externalAccountId"].asLong()}", mapOf("positionId" to pos), 204)
        bank.transactions = listOf(
            BankTransaction(null, BigDecimal("1000"), "EUR", d(19), d(19), "VIR SEPA LIVRET"),
            BankTransaction(null, BigDecimal("150"), "EUR", d(10), d(10), "VIR SEPA"),
            BankTransaction(null, BigDecimal("12.34"), "EUR", d(5), d(5), "INTERETS 2026"),
        )
        val sync = post(admin, "/api/v1/bank-sync/connections/$id/sync", null)
        assertEquals(2, sync["created"].asInt())
        assertEquals(1, sync["linked"].asInt())
        assertEquals("""{"trusted":true}""", bank.requests.last().state)
        val ops = get(admin, "/api/v1/operations?positionId=$pos")
        assertEquals(3, ops.size())
        assertTrue(ops.any { it["operationTypeCode"].asString() == "INTEREST" })

        // Same lines again: all known.
        val again = post(admin, "/api/v1/bank-sync/connections/$id/sync", null)
        assertEquals(0, again["created"].asInt())
        assertEquals(3, get(admin, "/api/v1/operations?positionId=$pos").size())

        // The current account does not exist in the app yet: create it from what the bank sent.
        val cc = get(admin, "/api/v1/bank-sync/connections").single()["accounts"].first { it["label"].asString() == "Compte chèque" }
        assertEquals("CASH", cc["suggestedAccountType"].asString())
        val holder = get(admin, "/api/v1/workspace/holders").first()["holderId"].asLong()
        val created = post(admin, "/api/v1/bank-sync/accounts/${cc["externalAccountId"].asLong()}/create", mapOf(
            "holderId" to holder, "name" to "Compte chèque CA", "accountTypeId" to listId(admin, "ACCOUNT_TYPE", "CASH"),
            "assetClassId" to listId(admin, "ASSET_CLASS", "CASH"), "institution" to "Crédit Agricole", "historyFrom" to d(200).toString(),
        ))["positionId"].asLong()
        var linked = get(admin, "/api/v1/bank-sync/connections").single()["accounts"].first { it["label"].asString() == "Compte chèque" }
        assertEquals(created, linked["positionId"].asLong())
        // Its first sync reads the lines since the chosen date (200 days ago: +100, -50 and +20, not the older -999);
        // the opening balance makes up the bank's 812.50.
        bank.checking = listOf(
            BankTransaction(null, BigDecimal("-50"), "EUR", d(3), d(3), "CB SUPERMARCHE"),
            BankTransaction(null, BigDecimal("20"), "EUR", d(2), d(2), "VIR"),
            BankTransaction(null, BigDecimal("100"), "EUR", d(150), d(150), "VIR ANCIEN"),
            BankTransaction(null, BigDecimal("-999"), "EUR", d(400), d(400), "TROP ANCIEN"),
        )
        post(admin, "/api/v1/bank-sync/connections/$id/sync", null)
        assertEquals(d(200), bank.requests.last().since)
        val ccOps = get(admin, "/api/v1/operations?positionId=$created")
        assertEquals(4, ccOps.size())
        val opening = ccOps.first { it["comment"].asString() == BankSyncService.OPENING_LABEL }
        assertEquals(0, BigDecimal("742.50").compareTo(BigDecimal(opening["amount"].asString())))
        assertEquals(d(151).toString(), opening["operationDate"].asString())
        // Running balance on each line, newest first: 812.50 after the last one, 742.50 after the opening balance.
        assertEquals(listOf("812.50", "792.50", "842.50", "742.50"), (0 until ccOps.size()).map { ccOps[it] }.map { BigDecimal(it["balance"].asString()).setScale(2).toPlainString() })
        // What identifies the bank account: masked IBAN, number, holder; also shown on the app's account.
        val identity = get(admin, "/api/v1/bank-sync/connections").single()["accounts"].first { it["label"].asString() == "Compte chèque" }["identity"]
        assertEquals("FR76 •••• 0143", identity["iban"].asString())
        assertEquals("M. JEAN DUPONT", identity["owner"].asString())
        val accountId = get(admin, "/api/v1/positions/$created")["position"]["accountId"].asLong()
        val onAccount = get(admin, "/api/v1/bank-sync/linked?accountId=$accountId").single()
        assertEquals("XXXXXXX0143", onAccount["identity"]["number"].asString())
        assertEquals("cragr", onAccount["module"].asString())
        linked = get(admin, "/api/v1/bank-sync/connections").single()["accounts"].first { it["label"].asString() == "Compte chèque" }
        assertEquals(0, BigDecimal("812.50").compareTo(BigDecimal(linked["appBalance"].asString())))
        // Once only: a later sync adds nothing; a manual reconcile with no gap adds nothing either.
        post(admin, "/api/v1/bank-sync/connections/$id/sync", null)
        assertEquals(4, get(admin, "/api/v1/operations?positionId=$created").size())
        assertEquals(0, BigDecimal.ZERO.compareTo(BigDecimal(post(admin, "/api/v1/bank-sync/accounts/${linked["externalAccountId"].asLong()}/reconcile", null)["amount"].asString())))
        assertTrue(get(admin, "/api/v1/accounts").any { it["account"]["name"].asString() == "Compte chèque CA" })

        // Changing only the password keeps the login and the regional bank.
        put(admin, "/api/v1/bank-sync/connections/$id/credentials", mapOf("params" to mapOf("password" to "654321")), 204)
        post(admin, "/api/v1/bank-sync/connections/$id/sync", mapOf("answers" to mapOf("code" to "4242")))
        assertEquals("12345678901", bank.requests.last().params["login"])
        assertEquals("654321", bank.requests.last().params["password"])
    }

    @Test
    fun `the daily sync waits for a person when the bank asks for a code`() {
        val admin = newWorkspace()
        post(admin, "/api/v1/bank-sync/connections", mapOf("module" to "cragr", "params" to login))
        val id = get(admin, "/api/v1/bank-sync/connections").single()["bankConnectionId"].asLong()
        // Simulate an expired trust: no state, status OK.
        jdbc.sql("update bank_connection set status = 'OK', state = null where bank_connection_id = ?").param(id).update()
        service.syncAll()
        val c = get(admin, "/api/v1/bank-sync/connections").single()
        assertEquals("TO_RENEW", c["status"].asString())
        assertNull(c["prompt"]?.takeIf { !it.isNull })
    }

    @Test
    fun `missing login, unknown bank and non-admins are refused`() {
        val admin = newWorkspace()
        post(admin, "/api/v1/bank-sync/connections", mapOf("module" to "cragr", "params" to mapOf("website" to "www.ca-paris.fr")), 400)
        post(admin, "/api/v1/bank-sync/connections", mapOf("module" to "cragr", "params" to login + ("website" to "nowhere")), 400)
        post(admin, "/api/v1/bank-sync/connections", mapOf("module" to "nope", "params" to login), 400)
        val user = memberOf(admin, com.openfinance360.workspace.Role.USER)
        get(user, "/api/v1/bank-sync/connections", 403)
        post(user, "/api/v1/bank-sync/connections", mapOf("module" to "cragr", "params" to login), 403)
    }
}
