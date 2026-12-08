package com.openfinance360.asset

import com.openfinance360.common.BadRequestException
import com.openfinance360.common.args
import com.openfinance360.security.Ws
import com.openfinance360.workspace.WorkspaceService
import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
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
                    prices.upsert(ws, asset.assetId, q.date, q.close, null, source, null, "system")
                    updated++
                }.onFailure { failed += asset.code }
                logFetch(ws, asset.assetId, r.isSuccess, r.exceptionOrNull()?.message)
            }
        }
        log.info("Price job: {} updated, {} failed", updated, failed.size)
        return PriceJobResult(updated, failed)
    }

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
