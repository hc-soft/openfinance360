package com.openfinance360.asset

import com.openfinance360.common.AppProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper
import java.math.BigDecimal
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class Quote(val date: LocalDate, val close: BigDecimal)

/** A source of prices. New sites are added by implementing this interface as a Spring bean. */
interface PriceConnector {
    /** Name stored in asset.price_source and asset_price.source. */
    val name: String

    /** Latest daily close for each key (missing keys failed). */
    fun fetchLatest(keys: Collection<String>): Map<String, Result<Quote>>

    fun fetchHistory(key: String, from: LocalDate, to: LocalDate): List<Quote>
}

/**
 * Yahoo Finance chart endpoint (no official API): isolated here, throttled, and never allowed to
 * block the application: every failure is returned, not thrown.
 */
@Component
class YahooConnector(private val props: AppProperties, private val mapper: ObjectMapper) : PriceConnector {
    private val log = LoggerFactory.getLogger(javaClass)
    override val name = "YAHOO"
    private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NORMAL).build()
    @Volatile private var lastCall = 0L
    var throttleMillis = 1500L

    @Synchronized
    private fun throttle() {
        val wait = lastCall + throttleMillis - System.currentTimeMillis()
        if (wait > 0) Thread.sleep(wait)
        lastCall = System.currentTimeMillis()
    }

    private fun chart(key: String, query: String): List<Quote> {
        throttle()
        val url = "${props.prices.yahooBaseUrl}/v8/finance/chart/${URLEncoder.encode(key, Charsets.UTF_8)}?interval=1d&$query"
        val req = HttpRequest.newBuilder(URI(url)).timeout(Duration.ofSeconds(20))
            .header("User-Agent", "Mozilla/5.0 (compatible; OpenFinance360)").GET().build()
        val res = http.send(req, HttpResponse.BodyHandlers.ofString())
        if (res.statusCode() != 200) error("Yahoo returned HTTP ${res.statusCode()} for $key")
        return parse(res.body())
    }

    fun parse(body: String): List<Quote> {
        val result = mapper.readTree(body).path("chart").path("result").path(0)
        if (result.isMissingNode) error("No data")
        val tz = ZoneId.of(result.path("meta").path("exchangeTimezoneName").asString("UTC").ifBlank { "UTC" })
        val ts = result.path("timestamp")
        val adj = result.path("indicators").path("quote").path(0).path("close")
        val out = LinkedHashMap<LocalDate, Quote>()
        for (i in 0 until ts.size()) {
            val close = adj.path(i)
            if (close.isNull || close.isMissingNode) continue
            val date = Instant.ofEpochSecond(ts.path(i).asLong()).atZone(tz).toLocalDate()
            out[date] = Quote(date, close.decimalValue())
        }
        return out.values.toList()
    }

    override fun fetchLatest(keys: Collection<String>): Map<String, Result<Quote>> = keys.associateWith { key ->
        runCatching { chart(key, "range=5d").lastOrNull() ?: error("No price") }
            .onFailure { log.warn("Price fetch failed for {}: {}", key, it.message) }
    }

    override fun fetchHistory(key: String, from: LocalDate, to: LocalDate): List<Quote> {
        val p1 = from.atStartOfDay(ZoneId.of("UTC")).toEpochSecond()
        val p2 = to.plusDays(1).atStartOfDay(ZoneId.of("UTC")).toEpochSecond()
        return chart(key, "period1=$p1&period2=$p2").filter { !it.date.isBefore(from) && !it.date.isAfter(to) }
    }
}
