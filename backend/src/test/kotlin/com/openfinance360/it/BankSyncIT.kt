package com.openfinance360.it

import com.openfinance360.banksync.BankSyncService
import com.openfinance360.banksync.EbAccount
import com.openfinance360.banksync.EbAspsp
import com.openfinance360.banksync.EbBalance
import com.openfinance360.banksync.EbCredentials
import com.openfinance360.banksync.EbSession
import com.openfinance360.banksync.EbTransaction
import com.openfinance360.banksync.EnableBankingApi
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders
import java.math.BigDecimal
import java.security.KeyPairGenerator
import java.util.Base64
import java.time.LocalDate
import java.time.OffsetDateTime
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** In-memory Enable Banking: one bank, one savings account, the transactions a test sets. */
class FakeEnableBanking : EnableBankingApi {
    var transactions: List<EbTransaction> = emptyList()
    var lastState: String? = null
    val deleted = mutableListOf<String>()
    /** The application id of every call, in order. */
    val appIds = mutableListOf<String>()
    private var sessions = 0
    override fun aspsps(cred: EbCredentials, country: String) = listOf(EbAspsp("Crédit Agricole", country, null, 180)).also { appIds += cred.appId }
    override fun startAuth(cred: EbCredentials, aspsp: String, country: String, state: String, redirectUrl: String, validUntil: OffsetDateTime): String {
        appIds += cred.appId
        lastState = state
        return "https://bank.example/consent?state=$state"
    }
    override fun createSession(cred: EbCredentials, code: String) = EbSession(
        "S${++sessions}",
        listOf(EbAccount("uid-$sessions", "hash-livret", "Livret A", "FR7630004000031234567890143", "EUR", "SVGS")),
        LocalDate.now().plusDays(180),
    )
    override fun balances(cred: EbCredentials, uid: String) = listOf(EbBalance(BigDecimal("1162.34"), LocalDate.now()))
    override fun transactions(cred: EbCredentials, uid: String, from: LocalDate) =
        transactions.filter { !it.bookingDate.isBefore(from) }.also { appIds += cred.appId }
    override fun deleteSession(cred: EbCredentials, sessionId: String) { deleted += sessionId }
}

/** A fresh RSA private key in PKCS#8 PEM, like the one Enable Banking's control panel gives. */
fun testPrivateKeyPem(): String {
    val der = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair().private.encoded
    return "-----BEGIN PRIVATE KEY-----\n" + Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(der) + "\n-----END PRIVATE KEY-----\n"
}

@TestConfiguration(proxyBeanMethods = false)
class FakeEnableBankingConfig {
    @Bean @Primary
    fun fakeEnableBanking() = FakeEnableBanking()
}

@Import(FakeEnableBankingConfig::class)
class BankSyncIT : IntegrationTest() {
    @Autowired lateinit var bank: FakeEnableBanking
    @Autowired lateinit var jdbc: org.springframework.jdbc.core.simple.JdbcClient

    private val pem by lazy { testPrivateKeyPem() }

    /** No server-wide application in tests: each workspace sets its own. */
    private fun configure(admin: Caller, appId: String = "11111111-2222-3333-4444-555555555555") =
        put(admin, "/api/v1/bank-sync/settings", mapOf("appId" to appId, "privateKey" to pem))

    private fun callback(code: String?, state: String?): String =
        mvc.perform(
            MockMvcRequestBuilders.get(BankSyncService.CALLBACK_PATH).apply {
                code?.let { param("code", it) }
                state?.let { param("state", it) }
            },
        ).andReturn().response.also { assertEquals(302, it.status) }.getHeader("Location")!!

    private fun connect(admin: Caller, connectionId: Long? = null): String {
        val url = post(admin, "/api/v1/bank-sync/enable-banking/start", mapOf("aspsp" to "Crédit Agricole", "connectionId" to connectionId))["url"].asString()
        assertTrue(url.startsWith("https://bank.example/consent"))
        return callback("code-1", bank.lastState)
    }

    @Test
    fun `consent, account link, sync with matching, and renewal`() {
        val admin = newWorkspace()
        configure(admin)
        val pos = position(admin, account(admin, "Livret A", "SAVINGS"), "LA", "SAVINGS")
        val d = { days: Long -> LocalDate.now().minusDays(days) }
        op(admin, pos, d(20).toString(), "DEPOSIT", "1000") // typed by hand; the bank books it the next day

        val location = connect(admin)
        assertTrue(location.contains("/bank-connections?connected="), location)
        val connection = get(admin, "/api/v1/bank-sync/connections").single()
        assertEquals("OK", connection["status"].asString())
        val account = connection["accounts"].single()
        assertEquals("Livret A · FR76 …0143", account["label"].asString())

        put(admin, "/api/v1/bank-sync/accounts/${account["externalAccountId"].asLong()}", mapOf("positionId" to pos), 204)
        bank.transactions = listOf(
            EbTransaction("T1", BigDecimal("1000"), "EUR", d(19), d(19), "VIR SEPA LIVRET"),
            EbTransaction("T2", BigDecimal("150"), "EUR", d(10), d(10), "VIR SEPA"),
            EbTransaction(null, BigDecimal("12.34"), "EUR", d(5), d(5), "INTERETS 2026"),
        )
        val id = connection["bankConnectionId"].asLong()
        val first = post(admin, "/api/v1/bank-sync/connections/$id/sync", null)
        assertEquals(2, first["created"].asInt())
        assertEquals(1, first["linked"].asInt())
        val ops = get(admin, "/api/v1/operations?positionId=$pos")
        assertEquals(3, ops.size())
        assertTrue(ops.any { it["operationTypeCode"].asString() == "INTEREST" && BigDecimal(it["amount"].asString()).compareTo(BigDecimal("12.34")) == 0 })

        // Same lines again: all known, nothing created or linked.
        val again = post(admin, "/api/v1/bank-sync/connections/$id/sync", null)
        assertEquals(0, again["created"].asInt())
        assertEquals(0, again["linked"].asInt())
        assertEquals(3, get(admin, "/api/v1/operations?positionId=$pos").size())
        assertTrue(get(admin, "/api/v1/bank-sync/runs").size() >= 2)

        // Renewal keeps the account link and ends the old session.
        connect(admin, id)
        assertEquals(listOf("S1"), bank.deleted)
        val renewed = get(admin, "/api/v1/bank-sync/connections").single()
        assertEquals(pos, renewed["accounts"].single()["positionId"].asLong())
    }

    @Test
    fun `callback with an unknown state, and non-admins, are refused`() {
        assertTrue(callback("x", "nope").endsWith("error=unknown_state"))
        val admin = newWorkspace()
        val user = memberOf(admin, com.openfinance360.workspace.Role.USER)
        get(user, "/api/v1/bank-sync/connections", 403)
    }

    @Test
    fun `workspace settings store the key encrypted and are used for the calls`() {
        val admin = newWorkspace()
        val empty = get(admin, "/api/v1/bank-sync/settings")
        assertEquals("NONE", empty["source"].asString())
        assertEquals(false, get(admin, "/api/v1/bank-sync/status")["enableBankingConfigured"].asBoolean())
        post(admin, "/api/v1/bank-sync/enable-banking/start", mapOf("aspsp" to "Crédit Agricole"), 400)

        put(admin, "/api/v1/bank-sync/settings", mapOf("appId" to "aaaaaaaa-1111", "privateKey" to "not a key"), 400)
        put(admin, "/api/v1/bank-sync/settings", mapOf("appId" to "aaaaaaaa-1111", "privateKey" to "-----BEGIN RSA PRIVATE KEY-----\nAAAA\n-----END RSA PRIVATE KEY-----"), 400)
        val saved = configure(admin, "aaaaaaaa-1111")
        assertEquals("WORKSPACE", saved["source"].asString())
        assertEquals(true, saved["keySet"].asBoolean())
        assertTrue(saved["privateKey"] == null || saved["privateKey"].isNull)
        val stored = jdbc.sql("select enable_banking_key_enc from bank_sync_settings where enable_banking_app_id = 'aaaaaaaa-1111'")
            .query(String::class.java).single()
        assertTrue(stored.startsWith("v1:") && !stored.contains("PRIVATE KEY"))

        // Changing the id or country keeps the key (privateKey omitted); the country becomes the default.
        val kept = put(admin, "/api/v1/bank-sync/settings", mapOf("appId" to "bbbbbbbb-2222", "country" to "be"))
        assertEquals(true, kept["keySet"].asBoolean())
        assertEquals("BE", get(admin, "/api/v1/bank-sync/status")["defaultCountry"].asString())
        bank.appIds.clear()
        get(admin, "/api/v1/bank-sync/enable-banking/aspsps")
        assertEquals(listOf("bbbbbbbb-2222"), bank.appIds)

        // Removing the key falls back to the server (not configured in tests).
        val removed = put(admin, "/api/v1/bank-sync/settings", mapOf("appId" to "bbbbbbbb-2222", "privateKey" to ""))
        assertEquals(false, removed["keySet"].asBoolean())
        assertEquals("NONE", removed["source"].asString())

        val user = memberOf(admin, com.openfinance360.workspace.Role.USER)
        get(user, "/api/v1/bank-sync/settings", 403)
        put(user, "/api/v1/bank-sync/settings", mapOf("appId" to "cccccccc-3333"), 403)
    }
}
