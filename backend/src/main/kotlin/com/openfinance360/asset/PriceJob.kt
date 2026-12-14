package com.openfinance360.asset

import com.openfinance360.common.BadRequestException
import com.openfinance360.common.args
import com.openfinance360.security.Ws
import com.openfinance360.workspace.WorkspaceService
import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate

data class PriceJobResult(val updated: Int, val failed: List<String>)

/** Fetches prices from the connectors. Idempotent: a price per asset and day is replaced, never duplicated. */
@Service
class PriceJob(
    private val jdbc: JdbcClient,
    private val assets: AssetService,
    private val prices: PriceService,
    private val connectors: List<PriceConnector>,
    private val workspaces: WorkspaceService,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun connector(name: String): PriceConnector? = connectors.firstOrNull { it.name == name }

    /** Latest prices for every automatic asset (optionally one workspace). On failure the last known price stays. */
    fun run(workspaceId: Long? = null): PriceJobResult {
        val enabled = workspaces.all().associate { it.workspaceId to it.enabledPriceConnectors.toSet() }
        val targets = assets.automatic().filter { (ws, a) -> (workspaceId == null || ws == workspaceId) && a.priceSource in (enabled[ws] ?: emptySet()) }
        var updated = 0
        val failed = mutableListOf<String>()
        for ((source, group) in targets.groupBy { it.second.priceSource }) {
            val connector = connector(source) ?: continue
            val keys = group.mapNotNull { it.second.priceKey }.distinct()
            val results = runCatching { connector.fetchLatest(keys) }.getOrElse { e -> keys.associateWith { Result.failure(e) } }
            for ((ws, asset) in group) {
                val r = results[asset.priceKey] ?: Result.failure(IllegalStateException("No result"))
                r.onSuccess { q ->
                    updated += fillGap(ws, asset, connector, q.date)
                    prices.upsert(ws, asset.assetId, q.date, q.close, null, source, null, "system")
                    updated++
                }.onFailure { failed += asset.code }
                logFetch(ws, asset.assetId, r.isSuccess, r.exceptionOrNull()?.message)
            }
        }
        log.info("Price job: {} updated, {} failed", updated, failed.size)
        return PriceJobResult(updated, failed)
    }

    /**
     * Fetches the trading days missed between the last stored price and [latest] (e.g. while the
     * server was off). Best effort: a failure keeps the gap and the latest price is still stored.
     */
    private fun fillGap(workspaceId: Long, asset: Asset, connector: PriceConnector, latest: LocalDate): Int {
        val last = jdbc.sql("select max(price_date) from asset_price where asset_id = ? and price_date < ?")
            .args(asset.assetId, latest).query(LocalDate::class.java).optional().orElse(null) ?: return 0
        if (!missesWeekday(last, latest)) return 0
        val quotes = runCatching { connector.fetchHistory(asset.priceKey!!, last.plusDays(1), latest.minusDays(1)) }
            .onFailure { log.warn("Gap fill failed for {}: {}", asset.code, it.message) }.getOrDefault(emptyList())
        quotes.forEach { prices.upsert(workspaceId, asset.assetId, it.date, it.close, null, connector.name, null, "system") }
        return quotes.size
    }

    /** Last successful automatic fetch, any workspace (null if none). */
    fun lastSuccess(): Instant? =
        jdbc.sql("select max(fetched_at) from price_fetch_log where success").query(java.sql.Timestamp::class.java)
            .optional().orElse(null)?.toInstant()

    /** Recomputes missing or old prices of an asset over a date range. */
    fun backfill(ws: Ws, assetId: Long, from: LocalDate, to: LocalDate): Int {
        ws.requireNotReader()
        val asset = assets.get(ws.workspaceId, assetId)
        val connector = connector(asset.priceSource) ?: throw BadRequestException("manual_prices", "This asset has manual prices")
        val key = asset.priceKey ?: throw BadRequestException("price_key_required", "No price key")
        if (from.isAfter(to)) throw BadRequestException("invalid_dates", "Invalid date range")
        val quotes = runCatching { connector.fetchHistory(key, from, to) }.getOrElse {
            logFetch(ws.workspaceId, assetId, false, it.message)
            throw BadRequestException("fetch_failed", "Price source error: ${it.message}")
        }
        quotes.forEach { prices.upsert(ws.workspaceId, assetId, it.date, it.close, null, connector.name, null, ws.actor) }
        logFetch(ws.workspaceId, assetId, true, "backfill ${quotes.size}")
        return quotes.size
    }

    private fun logFetch(workspaceId: Long, assetId: Long, success: Boolean, message: String?) {
        jdbc.sql("insert into price_fetch_log (workspace_id, asset_id, success, message) values (?, ?, ?, ?)")
            .args(workspaceId, assetId, success, message?.take(500)).update()
        jdbc.sql("delete from price_fetch_log where asset_id = ? and fetched_at < now() - interval '60 days'").param(assetId).update()
    }

    /** Assets whose last automatic fetch failed (warnings in the UI and the e-mail). */
    fun failures(workspaceId: Long): List<Asset> = assets.list(workspaceId).filter { it.lastFetchFailed && it.priceSource != "MANUAL" }
}

/** True when a weekday lies strictly between [last] and [latest] (a trading day was probably missed). */
fun missesWeekday(last: LocalDate, latest: LocalDate): Boolean =
    generateSequence(last.plusDays(1)) { it.plusDays(1) }.takeWhile { it.isBefore(latest) }
        .any { it.dayOfWeek != DayOfWeek.SATURDAY && it.dayOfWeek != DayOfWeek.SUNDAY }
