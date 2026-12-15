package com.openfinance360.banksync

import com.openfinance360.common.AppProperties
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.math.BigDecimal
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.Base64

/** An Enable Banking application: its id and its private key (PKCS#8 PEM text). */
data class EbCredentials(val appId: String, val keyPem: String) {
    override fun toString() = "EbCredentials(appId=$appId)"
}

/** A bank offered by Enable Banking. */
data class EbAspsp(val name: String, val country: String, val logo: String?, val maxConsentDays: Int?)

/** An account the user consented to share. [stableId] survives a new consent; [uid] is valid for one session. */
data class EbAccount(val uid: String, val stableId: String, val name: String?, val iban: String?, val currency: String?, val kind: String?)

data class EbSession(val sessionId: String, val accounts: List<EbAccount>, val validUntil: LocalDate?)

/** A booked transaction, amount signed from the account's point of view (+ in, − out). */
data class EbTransaction(
    val id: String?, val amount: BigDecimal, val currency: String?, val bookingDate: LocalDate, val valueDate: LocalDate?, val label: String?,
)

data class EbBalance(val amount: BigDecimal, val date: LocalDate?)

/** Errors returned by Enable Banking; [expired] means the consent must be given again. */
class EnableBankingException(message: String, val status: Int, val expired: Boolean = false) : RuntimeException(message)

/** The Enable Banking API, behind an interface so tests can replace it. */
interface EnableBankingApi {
    fun aspsps(cred: EbCredentials, country: String): List<EbAspsp>
    /** Starts the consent: returns the bank's URL to send the user to. */
    fun startAuth(cred: EbCredentials, aspsp: String, country: String, state: String, redirectUrl: String, validUntil: OffsetDateTime): String
    fun createSession(cred: EbCredentials, code: String): EbSession
    fun balances(cred: EbCredentials, uid: String): List<EbBalance>
    /** Every booked transaction from [from] (all pages). */
    fun transactions(cred: EbCredentials, uid: String, from: LocalDate): List<EbTransaction>
    fun deleteSession(cred: EbCredentials, sessionId: String)
}

/**
 * HTTP client for https://api.enablebanking.com. Each call is signed with a short-lived JWT (RS256, kid =
 * application id) made from the application's private key.
 */
@Component
class HttpEnableBankingApi(props: AppProperties, private val mapper: ObjectMapper) : EnableBankingApi {
    private val baseUrl = props.bankSync.enableBanking.baseUrl
    private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build()
    private val keys = java.util.concurrent.ConcurrentHashMap<String, PrivateKey>()

    private fun jwt(cred: EbCredentials): String {
        val k = keys.computeIfAbsent(cred.keyPem) { parseKey(it) }
        val b64 = Base64.getUrlEncoder().withoutPadding()
        val now = Instant.now().epochSecond
        val header = mapper.writeValueAsBytes(mapOf("typ" to "JWT", "alg" to "RS256", "kid" to cred.appId))
        val body = mapper.writeValueAsBytes(mapOf("iss" to "enablebanking.com", "aud" to "api.enablebanking.com", "iat" to now, "exp" to now + 3600))
        val unsigned = b64.encodeToString(header) + "." + b64.encodeToString(body)
        val sig = Signature.getInstance("SHA256withRSA").apply { initSign(k); update(unsigned.toByteArray()) }.sign()
        return unsigned + "." + b64.encodeToString(sig)
    }

    private fun call(cred: EbCredentials, method: String, path: String, body: Any? = null): JsonNode {
        val req = HttpRequest.newBuilder(URI.create(baseUrl.trimEnd('/') + path))
            .timeout(Duration.ofSeconds(60))
            .header("Authorization", "Bearer " + jwt(cred))
            .header("Content-Type", "application/json")
            .method(method, body?.let { HttpRequest.BodyPublishers.ofByteArray(mapper.writeValueAsBytes(it)) } ?: HttpRequest.BodyPublishers.noBody())
            .build()
        val res = http.send(req, HttpResponse.BodyHandlers.ofString())
        if (res.statusCode() !in 200..299) {
            val detail = runCatching { mapper.readTree(res.body()) }.getOrNull()
            val message = detail?.get("message")?.asString() ?: detail?.get("detail")?.toString() ?: res.body().take(300)
            val code = detail?.get("error")?.asString() ?: ""
            val expired = res.statusCode() == 401 && path.startsWith("/accounts") ||
                code in setOf("EXPIRED_SESSION", "CLOSED_SESSION", "REVOKED_SESSION", "ACCOUNT_DOES_NOT_EXIST")
            throw EnableBankingException("Enable Banking ${res.statusCode()} on $path: $message", res.statusCode(), expired)
        }
        return if (res.body().isBlank()) mapper.createObjectNode() else mapper.readTree(res.body())
    }

    private fun JsonNode?.text(): String? = this?.takeIf { !it.isNull && !it.isMissingNode }?.asString()?.ifBlank { null }
    private fun JsonNode?.items(): List<JsonNode> = this?.takeIf { it.isArray }?.let { n -> (n as Iterable<JsonNode>).toList() } ?: emptyList()
    private fun enc(s: String) = URLEncoder.encode(s, Charsets.UTF_8)

    override fun aspsps(cred: EbCredentials, country: String): List<EbAspsp> =
        call(cred, "GET", "/aspsps?country=${enc(country)}&psu_type=personal")["aspsps"].items().map { a ->
            EbAspsp(a["name"].asString(), a["country"].asString(), a["logo"].text(), a["maximum_consent_validity"]?.takeIf { it.isNumber }?.asLong()?.let { (it / 86400).toInt() })
        }

    override fun startAuth(cred: EbCredentials, aspsp: String, country: String, state: String, redirectUrl: String, validUntil: OffsetDateTime): String =
        call(
            cred, "POST", "/auth",
            mapOf(
                "access" to mapOf("valid_until" to validUntil.toString()),
                "aspsp" to mapOf("name" to aspsp, "country" to country),
                "state" to state, "redirect_url" to redirectUrl, "psu_type" to "personal",
            ),
        )["url"].asString()

    override fun createSession(cred: EbCredentials, code: String): EbSession {
        val s = call(cred, "POST", "/sessions", mapOf("code" to code))
        return EbSession(
            s["session_id"].asString(),
            s["accounts"].items().map { a ->
                val iban = a["account_id"]?.get("iban").text()
                EbAccount(
                    uid = a["uid"].asString(),
                    stableId = a["identification_hash"].text() ?: iban ?: a["uid"].asString(),
                    name = a["name"].text() ?: a["product"].text() ?: a["details"].text(),
                    iban = iban, currency = a["currency"].text(), kind = a["cash_account_type"].text(),
                )
            },
            s["access"]?.get("valid_until").text()?.let { OffsetDateTime.parse(it).toLocalDate() },
        )
    }

    override fun balances(cred: EbCredentials, uid: String): List<EbBalance> =
        call(cred, "GET", "/accounts/${enc(uid)}/balances")["balances"].items().map { b ->
            EbBalance(BigDecimal(b["balance_amount"]["amount"].asString()), b["reference_date"].text()?.let(LocalDate::parse))
        }

    override fun transactions(cred: EbCredentials, uid: String, from: LocalDate): List<EbTransaction> {
        val out = mutableListOf<EbTransaction>()
        var continuation: String? = null
        var pages = 0
        do {
            val q = "date_from=$from&transaction_status=BOOK" + (continuation?.let { "&continuation_key=" + enc(it) } ?: "")
            val page = call(cred, "GET", "/accounts/${enc(uid)}/transactions?$q")
            page["transactions"].items().forEach { t -> parseTransaction(t)?.let(out::add) }
            continuation = page["continuation_key"].text()
        } while (continuation != null && ++pages < 100)
        return out
    }

    private fun parseTransaction(t: JsonNode): EbTransaction? {
        val raw = BigDecimal(t["transaction_amount"]?.get("amount")?.asString() ?: return null)
        val amount = if (t["credit_debit_indicator"].text() == "DBIT") raw.abs().negate() else raw.abs()
        val date = (t["booking_date"].text() ?: t["value_date"].text() ?: t["transaction_date"].text())?.let(LocalDate::parse) ?: return null
        val remittance = t["remittance_information"].items().mapNotNull { it.text() }
        val party = if (amount.signum() < 0) t["creditor"]?.get("name").text() else t["debtor"]?.get("name").text()
        val label = (remittance.ifEmpty { listOfNotNull(party) }).joinToString(" ").ifBlank { null }
        return EbTransaction(
            t["transaction_id"].text() ?: t["entry_reference"].text(), amount, t["transaction_amount"]?.get("currency").text(),
            date, t["value_date"].text()?.let(LocalDate::parse), label,
        )
    }

    override fun deleteSession(cred: EbCredentials, sessionId: String) {
        call(cred, "DELETE", "/sessions/${enc(sessionId)}")
    }

    companion object {
        /** Reads a PKCS#8 RSA private key (-----BEGIN PRIVATE KEY-----), as Enable Banking's control panel generates. */
        fun parseKey(pem: String): PrivateKey {
            require(!pem.contains("BEGIN RSA PRIVATE KEY")) {
                "This is a PKCS#1 key: convert it with `openssl pkcs8 -topk8 -nocrypt -in old.pem -out new.pem`"
            }
            require(pem.contains("BEGIN PRIVATE KEY")) { "Not a private key in PEM format (-----BEGIN PRIVATE KEY-----)" }
            val der = Base64.getMimeDecoder().decode(pem.replace(Regex("-----[A-Z ]+-----"), "").trim())
            return KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(der))
        }

        fun readKey(path: Path): String = Files.readString(path)
    }
}
