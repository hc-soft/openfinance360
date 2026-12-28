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
    var peaError: String? = null
    var pea: List<BankTransaction> = emptyList()
    var cards: List<WoobAccount> = emptyList()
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
            WoobAccount("PEA1", "PEA DUPONT", "PEA", "EUR", BigDecimal("2100"), if ("PEA1" in req.accounts && peaError == null) pea else null, error = peaError),
        )
        return WoobResult("OK", null, null, null, accounts + cards, """{"trusted":true}""")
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
    @Autowired lateinit var operations: com.openfinance360.operation.OperationService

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
        // The bank's label is the payee.
        assertTrue(ops.any { it["payee"]?.asString() == "INTERETS 2026" })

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
        val opening = ccOps.first { it["comment"]?.asString() == BankSyncService.OPENING_LABEL }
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
    fun `a card of the bank is paid by the account its current account is linked to`() {
        val admin = newWorkspace()
        bank.cards = listOf(
            WoobAccount("CARD-CC1-1234", "Carte 1234", "CARD", "EUR", BigDecimal("-34.50"), null, cardOf = "CC1", cardCutoffDay = 18, cardDebitDay = 31),
        )
        try {
            post(admin, "/api/v1/bank-sync/connections", mapOf("module" to "cragr", "params" to login))
            val id = get(admin, "/api/v1/bank-sync/connections").single()["bankConnectionId"].asLong()
            post(admin, "/api/v1/bank-sync/connections/$id/sync", mapOf("answers" to mapOf("code" to "4242")))
            fun external(label: String) = get(admin, "/api/v1/bank-sync/connections").single()["accounts"].first { it["label"].asString() == label }
            val checking = account(admin, "Compte chèque", "CASH")
            position(admin, checking, "CC", "CASH")
            put(admin, "/api/v1/bank-sync/accounts/${external("Compte chèque")["externalAccountId"].asLong()}", mapOf("accountId" to checking), 204)
            val card = external("Carte 1234")
            assertEquals("DEFERRED_CARD", card["suggestedAccountType"].asString())
            val holder = get(admin, "/api/v1/workspace/holders").first()["holderId"].asLong()
            val created = post(admin, "/api/v1/bank-sync/accounts/${card["externalAccountId"].asLong()}/create", mapOf(
                "holderId" to holder, "name" to "Carte 1234", "accountTypeId" to listId(admin, "ACCOUNT_TYPE", "DEFERRED_CARD"),
                "assetClassId" to listId(admin, "ASSET_CLASS", "CASH"),
            ))["accountId"].asLong()
            val overview = get(admin, "/api/v1/accounts/$created/card")
            assertEquals(checking, overview["settlementAccountId"].asLong())
            val saved = get(admin, "/api/v1/accounts").first { it["account"]["accountId"].asLong() == created }["account"]
            assertEquals(18, saved["cardCutoffDay"].asInt())
            assertEquals(31, saved["cardDebitDay"].asInt())
        } finally {
            bank.cards = emptyList()
        }
    }

    @Test
    fun `estimated interest is not a gap with the bank, and the opening balance is a single operation`() {
        val admin = newWorkspace()
        val pos = position(admin, account(admin, "Livret A", "SAVINGS"), "LA", "SAVINGS", interest = "DAILY")
        val d = { days: Long -> LocalDate.now().minusDays(days) }
        post(admin, "/api/v1/positions/$pos/rates", mapOf("annualRate" to "0.03", "effectiveDate" to d(300).toString()), 201)
        op(admin, pos, d(200).toString(), "DEPOSIT", "1162.34") // the bank's balance, to the cent
        post(admin, "/api/v1/bank-sync/connections", mapOf("module" to "cragr", "params" to login))
        val id = get(admin, "/api/v1/bank-sync/connections").single()["bankConnectionId"].asLong()
        post(admin, "/api/v1/bank-sync/connections/$id/sync", mapOf("answers" to mapOf("code" to "4242")))
        fun livret() = get(admin, "/api/v1/bank-sync/connections").single()["accounts"].first { it["label"].asString() == "Livret A" }
        val ext = livret()["externalAccountId"].asLong()
        put(admin, "/api/v1/bank-sync/accounts/$ext", mapOf("positionId" to pos), 204)
        fun openings() = get(admin, "/api/v1/operations?positionId=$pos").filter { it["comment"]?.asString() == BankSyncService.OPENING_LABEL }
        fun reconcile() = BigDecimal(post(admin, "/api/v1/bank-sync/accounts/$ext/reconcile", null)["amount"].asString())

        // About 19 of interest is estimated since the deposit: the app's value has it, the comparison does not.
        val summary = get(admin, "/api/v1/positions/$pos")["summary"]
        assertTrue(BigDecimal(summary["accruedInterest"].asString()) > BigDecimal.TEN)
        assertEquals(0, BigDecimal("1162.34").compareTo(BigDecimal(livret()["appBalance"].asString())))
        assertEquals(0, reconcile().signum())
        assertEquals(0, openings().size)

        // Withdrawals added by the former comparison are merged, then removed as nothing is missing.
        val ws = com.openfinance360.security.Ws(admin.workspaceId!!, com.openfinance360.security.CurrentUser(admin.userId, admin.email, false), com.openfinance360.workspace.Role.ADMIN)
        for (days in listOf(201L, 202L)) operations.create(ws, com.openfinance360.operation.OperationRequest(
            pos, d(days), d(days), listId(admin, "OPERATION_TYPE", "WITHDRAWAL"), BigDecimal("-1"), comment = BankSyncService.OPENING_LABEL), "SYNC")
        assertEquals(0, BigDecimal("2").compareTo(reconcile()))
        assertEquals(0, openings().size)

        // A real gap: one opening balance, changed by later corrections.
        jdbc.sql("update external_account set last_balance = 1262.34 where external_account_id = ?").param(ext).update()
        assertEquals(0, BigDecimal("100").compareTo(reconcile()))
        jdbc.sql("update external_account set last_balance = 1112.34 where external_account_id = ?").param(ext).update()
        assertEquals(0, BigDecimal("-150").compareTo(reconcile()))
        val opening = openings().single()
        assertEquals(0, BigDecimal("-50").compareTo(BigDecimal(opening["amount"].asString())))
        assertEquals("WITHDRAWAL", opening["operationTypeCode"].asString())
        assertEquals(d(201).toString(), opening["operationDate"].asString())
    }

    /** A connection signed in to the fake bank; returns its id. */
    private fun connect(admin: Caller): Long {
        post(admin, "/api/v1/bank-sync/connections", mapOf("module" to "cragr", "params" to login))
        val id = get(admin, "/api/v1/bank-sync/connections").single()["bankConnectionId"].asLong()
        post(admin, "/api/v1/bank-sync/connections/$id/sync", mapOf("answers" to mapOf("code" to "4242")))
        return id
    }

    private fun bankAccount(admin: Caller, label: String) =
        get(admin, "/api/v1/bank-sync/connections").single()["accounts"].first { it["label"].asString() == label }

    @Test
    fun `an account with several positions is linked as a whole, its transactions go to the position chosen`() {
        val admin = newWorkspace()
        val d = { days: Long -> LocalDate.now().minusDays(days) }
        val acc = account(admin, "PEA", "PEA")
        val etf = position(admin, acc, "ETF", "ETF_EQUITY")
        val cash = position(admin, acc, "ESPECES", "CASH")
        val other = position(admin, account(admin, "Livret", "SAVINGS"), "LIV", "SAVINGS")
        op(admin, cash, d(30).toString(), "DEPOSIT", "600")
        val id = connect(admin)
        val ext = bankAccount(admin, "PEA DUPONT")["externalAccountId"].asLong()
        val path = "/api/v1/bank-sync/accounts/$ext"
        fun ops(position: Long) = get(admin, "/api/v1/operations?positionId=$position")
        fun sync() = post(admin, "/api/v1/bank-sync/connections/$id/sync", null)
        bank.pea = listOf(
            BankTransaction("P1", BigDecimal("500"), "EUR", d(5), d(5), "VIREMENT"),
            BankTransaction(null, BigDecimal("-400"), "EUR", d(4), d(4), "ACHAT COMPTANT"),
        )

        // Linked to the account alone: the balances are compared, nothing is recorded nor even read.
        put(admin, path, mapOf("accountId" to acc), 204)
        assertEquals(0, sync()["created"].asInt())
        assertTrue("PEA1" !in bank.requests.last().accounts)
        val linked = bankAccount(admin, "PEA DUPONT")
        assertEquals(acc, linked["accountId"].asLong())
        assertTrue(linked["positionId"]?.isNull ?: true)
        assertEquals(false, linked["canReconcile"].asBoolean())
        assertEquals(0, BigDecimal("600").compareTo(BigDecimal(linked["appBalance"].asString())))
        assertEquals("PEA DUPONT", get(admin, "/api/v1/bank-sync/linked?accountId=$acc").single()["label"].asString())

        // Only a balance position of that account can receive the transactions.
        assertEquals("not_balance", put(admin, path, mapOf("accountId" to acc, "positionId" to etf), 400)["code"].asString())
        assertEquals("invalid_position", put(admin, path, mapOf("accountId" to acc, "positionId" to other), 400)["code"].asString())
        put(admin, path, mapOf("accountId" to acc, "positionId" to cash), 204)
        assertEquals(2, sync()["created"].asInt())
        assertEquals(3, ops(cash).size())
        // The bank's balance is the whole account's: it says nothing of the cash position alone.
        assertEquals("several_positions", post(admin, "$path/reconcile", null, 400)["code"].asString())

        // Lines moved to another position of the account, by id or by fingerprint, do not come back.
        jdbc.sql("update operation set position_id = ? where position_id = ? and source = 'SYNC'").param(etf).param(cash).update()
        assertEquals(0, sync()["created"].asInt())
        assertEquals(1, ops(cash).size())

        // A history the bridge could not read is reported, without failing the others.
        bank.peaError = "AttributeError: page not read"
        try { assertEquals("PEA DUPONT: AttributeError: page not read", sync()["errors"].single().asString()) } finally { bank.peaError = null }

        put(admin, path, mapOf("ignored" to false), 204)
        assertTrue(bankAccount(admin, "PEA DUPONT")["accountId"]?.isNull ?: true)
    }

    @Test
    fun `linking an account with a single balance position records its transactions there`() {
        val admin = newWorkspace()
        val acc = account(admin, "Joint", "CASH")
        val pos = position(admin, acc, "CC", "CASH")
        connect(admin)
        put(admin, "/api/v1/bank-sync/accounts/${bankAccount(admin, "Compte chèque")["externalAccountId"].asLong()}", mapOf("accountId" to acc), 204)
        val linked = bankAccount(admin, "Compte chèque")
        assertEquals(pos, linked["positionId"].asLong())
        assertEquals(true, linked["canReconcile"].asBoolean())
    }

    @Test
    fun `create an account without a position from the bank`() {
        val admin = newWorkspace()
        connect(admin)
        val holder = get(admin, "/api/v1/workspace/holders").first()["holderId"].asLong()
        val created = post(admin, "/api/v1/bank-sync/accounts/${bankAccount(admin, "PEA DUPONT")["externalAccountId"].asLong()}/create", mapOf(
            "holderId" to holder, "name" to "PEA Bourso", "accountTypeId" to listId(admin, "ACCOUNT_TYPE", "PEA"), "withoutAsset" to true,
        ))
        assertTrue(created["positionId"]?.isNull ?: true)
        assertEquals(0, get(admin, "/api/v1/accounts/${created["accountId"].asLong()}/positions").size())
        assertEquals(created["accountId"].asLong(), bankAccount(admin, "PEA DUPONT")["accountId"].asLong())
    }

    @Test
    fun `the sync tells how many lines it read, and names an account the bank no longer returns`() {
        val admin = newWorkspace()
        val pos = position(admin, account(admin, "Joint", "CASH"), "CC", "CASH")
        post(admin, "/api/v1/bank-sync/connections", mapOf("module" to "cragr", "params" to login))
        val id = get(admin, "/api/v1/bank-sync/connections").single()["bankConnectionId"].asLong()
        post(admin, "/api/v1/bank-sync/connections/$id/sync", mapOf("answers" to mapOf("code" to "4242")))
        val ext = get(admin, "/api/v1/bank-sync/connections").single()["accounts"].first { it["label"].asString() == "Compte chèque" }["externalAccountId"].asLong()
        put(admin, "/api/v1/bank-sync/accounts/$ext", mapOf("positionId" to pos), 204)
        bank.checking = listOf(BankTransaction("T1", BigDecimal("-50"), "EUR", LocalDate.now().minusDays(1), null, "CB"))
        val first = post(admin, "/api/v1/bank-sync/connections/$id/sync", null)
        assertEquals(1 to 1, first["read"].asInt() to first["created"].asInt())
        val again = post(admin, "/api/v1/bank-sync/connections/$id/sync", null)
        assertEquals(1 to 0, again["read"].asInt() to again["created"].asInt())

        jdbc.sql("update external_account set external_id = 'GONE', label = 'Ancien compte' where external_account_id = ?").param(ext).update()
        val gone = post(admin, "/api/v1/bank-sync/connections/$id/sync", null)
        assertTrue(gone["errors"].single().asString().startsWith("Ancien compte"))
        assertEquals("ERROR", get(admin, "/api/v1/bank-sync/connections").single()["status"].asString())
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
