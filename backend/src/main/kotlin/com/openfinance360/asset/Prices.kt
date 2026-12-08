package com.openfinance360.asset

import com.openfinance360.common.BadRequestException
import com.openfinance360.common.NotFoundException
import com.openfinance360.common.args
import com.openfinance360.common.date
import com.openfinance360.history.RecomputeQueue
import com.openfinance360.security.Ws
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.LocalDate

data class AssetPrice(
    val assetPriceId: Long,
    val assetId: Long,
    val assetCode: String,
    val isin: String?,
    val priceKey: String?,
    val priceDate: LocalDate,
    val price: BigDecimal,
    val subscriptionPrice: BigDecimal?,
    val source: String,
    val comment: String?,
)

data class PriceRequest(
    val assetId: Long,
    val priceDate: LocalDate,
    val price: BigDecimal,
    val subscriptionPrice: BigDecimal? = null,
    val comment: String? = null,
)

data class PriceFilter(
    val assetId: Long? = null,
    val isin: String? = null,
    val priceKey: String? = null,
    val source: String? = null,
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    val limit: Int = 500,
)

@Service
class PriceService(private val jdbc: JdbcClient, private val assets: AssetService, private val queue: RecomputeQueue) {
    fun list(workspaceId: Long, f: PriceFilter): List<AssetPrice> = jdbc.sql(
        """select p.*, a.code as asset_code, a.isin, a.price_key from asset_price p join asset a on a.asset_id = p.asset_id
           where p.workspace_id = ? and (?::bigint is null or p.asset_id = ?) and (?::text is null or a.isin ilike ?)
             and (?::text is null or a.price_key ilike ?) and (?::text is null or p.source = ?)
             and (?::date is null or p.price_date >= ?) and (?::date is null or p.price_date <= ?)
           order by p.price_date desc, a.code limit ?""",
    ).args(
        workspaceId, f.assetId, f.assetId, f.isin, f.isin?.let { "%$it%" }, f.priceKey, f.priceKey?.let { "%$it%" },
        f.source, f.source, f.from, f.from, f.to, f.to, f.limit.coerceIn(1, 5000),
    ).query { rs, _ ->
        AssetPrice(
            rs.getLong("asset_price_id"), rs.getLong("asset_id"), rs.getString("asset_code"), rs.getString("isin"), rs.getString("price_key"),
            rs.date("price_date"), rs.getBigDecimal("price"), rs.getBigDecimal("subscription_price"), rs.getString("source"), rs.getString("comment"),
        )
    }.list()

    /** All prices of an asset, for the calculation engine. */
    fun series(assetId: Long): Map<LocalDate, BigDecimal> =
        jdbc.sql("select price_date, price from asset_price where asset_id = ? order by price_date").param(assetId)
            .query { rs, _ -> rs.date("price_date") to rs.getBigDecimal("price") }.list().toMap()

    @Transactional
    fun saveManual(ws: Ws, id: Long?, req: PriceRequest): AssetPrice {
        ws.requireNotReader()
        assets.get(ws.workspaceId, req.assetId)
        if (req.price.signum() < 0) throw BadRequestException("invalid_price", "The price must be positive")
        val priceId = if (id == null) {
            upsert(ws.workspaceId, req.assetId, req.priceDate, req.price, req.subscriptionPrice, "MANUAL", req.comment, ws.actor)
        } else {
            val old = jdbc.sql("select price_date from asset_price where asset_price_id = ? and workspace_id = ?").args(id, ws.workspaceId)
                .query(LocalDate::class.java).optional().orElseThrow { NotFoundException("Price") }
            jdbc.sql(
                """update asset_price set price_date = ?, price = ?, subscription_price = ?, source = 'MANUAL', comment = ?,
                   updated_at = now(), updated_by = ? where asset_price_id = ? and workspace_id = ?""",
            ).args(req.priceDate, req.price, req.subscriptionPrice, req.comment, ws.actor, id, ws.workspaceId).update()
            queue.enqueueAsset(ws.workspaceId, req.assetId, minOf(old, req.priceDate))
            id
        }
        return list(ws.workspaceId, PriceFilter(assetId = req.assetId, limit = 5000)).first { it.assetPriceId == priceId }
    }

    /** Inserts or replaces the price of a day. Returns its id and queues the history recompute. */
    fun upsert(
        workspaceId: Long, assetId: Long, date: LocalDate, price: BigDecimal, subscriptionPrice: BigDecimal?,
        source: String, comment: String?, actor: String,
    ): Long {
        val id = jdbc.sql(
            """insert into asset_price (workspace_id, asset_id, price_date, price, subscription_price, source, comment, created_by, updated_by)
               values (?, ?, ?, ?, ?, ?, ?, ?, ?)
               on conflict (asset_id, price_date) do update set price = excluded.price,
                 subscription_price = coalesce(excluded.subscription_price, asset_price.subscription_price),
                 source = excluded.source, comment = coalesce(excluded.comment, asset_price.comment),
                 updated_at = now(), updated_by = excluded.updated_by
               returning asset_price_id""",
        ).args(workspaceId, assetId, date, price, subscriptionPrice, source, comment, actor, actor).query(Long::class.java).single()
        queue.enqueueAsset(workspaceId, assetId, date)
        return id
    }

    fun delete(ws: Ws, id: Long) {
        ws.requireNotReader()
        val row = jdbc.sql("select asset_id, price_date from asset_price where asset_price_id = ? and workspace_id = ?").args(id, ws.workspaceId)
            .query { rs, _ -> rs.getLong(1) to rs.date("price_date") }.optional().orElseThrow { NotFoundException("Price") }
        jdbc.sql("delete from asset_price where asset_price_id = ?").param(id).update()
        queue.enqueueAsset(ws.workspaceId, row.first, row.second)
    }
}
