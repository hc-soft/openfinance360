package com.openfinance360.banksync

import com.openfinance360.common.AppProperties
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.math.BigDecimal
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.LocalDate

/** A line of a bank account, whatever the connector. Amounts are signed (debit negative). */
data class BankTransaction(
    val id: String?, val amount: BigDecimal, val currency: String?, val bookingDate: LocalDate, val valueDate: LocalDate?, val label: String?,
)

/** A login field of a Woob module (e.g. the regional bank, the login, the password). */
data class WoobField(
    val name: String, val label: String, val secret: Boolean, val required: Boolean, val default: String?,
    val choices: List<WoobChoice>?, val regexp: String?,
)
data class WoobChoice(val value: String, val label: String)
data class WoobModule(val name: String, val label: String, val fields: List<WoobField>)

data class WoobAccount(
    val id: String, val label: String, val type: String?, val currency: String?, val balance: BigDecimal?,
    /** Only for the accounts asked for. */
    val transactions: List<BankTransaction>?,
    val iban: String? = null,
    /** The number the bank shows, often masked (e.g. XXXXX7489). */
    val number: String? = null,
    /** Holders' names, as the bank gives them. */
    val owner: String? = null,
    /** owner, co-owner or attorney: the login's relationship to the account. */
    val ownership: String? = null,
    val openingDate: LocalDate? = null,
    /** Why its history could not be read; the other accounts are not affected. */
    val error: String? = null,
    /** Deferred debit cards: the id of the current account that pays the card, and the days of its statement. */
    val cardOf: String? = null,
    val cardCutoffDay: Int? = null,
    val cardDebitDay: Int? = null,
)

/** What the bank asks before going on: a code (SMS, e-mail) or a validation in its app. */
data class WoobPrompt(val kind: String, val message: String, val fields: List<String>)

data class WoobResult(
    /** OK, NEED_INPUT or ERROR. */
    val status: String,
    val kind: String?,
    val message: String?,
    val prompt: WoobPrompt?,
    val accounts: List<WoobAccount>,
    /** The website session to send back next time (cookies, 2FA trust), as JSON text. */
    val state: String?,
)

data class WoobFetch(
    val module: String,
    val params: Map<String, String>,
    val state: String?,
    /** True when a person is there to type a code; the daily job runs without. */
    val interactive: Boolean,
    val answers: Map<String, String> = emptyMap(),
    /** Woob account ids whose history is wanted, since [since]. */
    val accounts: List<String> = emptyList(),
    val since: LocalDate? = null,
)

class WoobException(message: String) : RuntimeException(message)

interface WoobBridge {
    val configured: Boolean
    fun modules(): List<WoobModule>
    fun fetch(req: WoobFetch): WoobResult
}

/** Calls the woob-bridge container (see woob-bridge/bridge.py). */
@Component
class HttpWoobBridge(props: AppProperties, private val mapper: ObjectMapper) : WoobBridge {
    private val cfg = props.bankSync.woob
    private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()
    @Volatile private var cachedModules: List<WoobModule>? = null

    override val configured get() = cfg.configured

    private fun call(method: String, path: String, body: Any?, timeout: Duration): JsonNode {
        if (!configured) throw WoobException("The Woob bridge is not configured (WOOB_URL)")
        val req = HttpRequest.newBuilder(URI.create(cfg.url.trimEnd('/') + path)).timeout(timeout)
            .header("Content-Type", "application/json")
            .apply { if (cfg.token.isNotBlank()) header("Authorization", "Bearer ${cfg.token}") }
            .method(method, body?.let { HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(it)) } ?: HttpRequest.BodyPublishers.noBody())
            .build()
        val res = try {
            http.send(req, HttpResponse.BodyHandlers.ofString())
        } catch (e: java.io.IOException) {
            throw WoobException("The Woob bridge does not answer: ${e.message ?: e.javaClass.simpleName}")
        }
        if (res.statusCode() !in 200..299) throw WoobException("Woob bridge error ${res.statusCode()}: ${res.body().take(300)}")
        return mapper.readTree(res.body())
    }

    override fun modules(): List<WoobModule> = cachedModules ?: call("GET", "/modules", null, Duration.ofSeconds(30)).items().map { m ->
        WoobModule(m["name"].asString(), m["label"].asString(), m["fields"].items().map { f ->
            WoobField(
                f["name"].asString(), f["label"].asString(), f["secret"].asBoolean(), f["required"].asBoolean(), f["default"].text(),
                f["choices"]?.takeIf { it.isArray }?.items()?.map { WoobChoice(it["value"].asString(), it["label"].asString()) }, f["regexp"].text(),
            )
        })
    }.also { cachedModules = it }

    override fun fetch(req: WoobFetch): WoobResult {
        val body = mapOf(
            "module" to req.module, "params" to req.params, "interactive" to req.interactive, "answers" to req.answers,
            "state" to req.state?.let { mapper.readTree(it) }, "accounts" to req.accounts, "since" to req.since?.toString(),
        )
        // A validation in the bank's app can keep the call open while the bridge polls the bank.
        val r = call("POST", "/fetch", body, Duration.ofMinutes(5))
        val status = r["status"].asString()
        return WoobResult(
            status, r["kind"].text(), r["message"].text(),
            if (status == "NEED_INPUT") WoobPrompt(r["kind"].text() ?: "CODE", r["message"].text() ?: "", r["fields"]?.items()?.map { it.asString() }.orEmpty()) else null,
            r["accounts"]?.items()?.map { a ->
                WoobAccount(
                    a["id"].asString(), a["label"].text() ?: a["id"].asString(), a["type"].text(), a["currency"].text(), a["balance"].decimal(),
                    a["transactions"]?.takeIf { it.isArray }?.items()?.mapNotNull { t ->
                        val amount = t["amount"].decimal() ?: return@mapNotNull null
                        val date = t["date"].text()?.let(LocalDate::parse) ?: return@mapNotNull null
                        BankTransaction(t["id"].text(), amount, a["currency"].text(), date, t["valueDate"].text()?.let(LocalDate::parse), t["label"].text())
                    },
                    a["iban"].text(), a["number"].text(), a["owner"].text(), a["ownership"].text(),
                    a["openingDate"].text()?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
                    a["error"].text(),
                    a["cardOf"].text(), a["cardCutoffDay"].text()?.toIntOrNull(), a["cardDebitDay"].text()?.toIntOrNull(),
                )
            }.orEmpty(),
            r["state"]?.takeIf { !it.isNull && !it.isMissingNode }?.let { mapper.writeValueAsString(it) },
        )
    }

    private fun JsonNode?.items(): List<JsonNode> = if (this == null || !isArray) emptyList() else (0 until size()).map { get(it) }
    private fun JsonNode?.text(): String? = if (this == null || isNull || isMissingNode) null else asString().ifEmpty { null }
    private fun JsonNode?.decimal(): BigDecimal? = text()?.let { runCatching { BigDecimal(it) }.getOrNull() }
}
