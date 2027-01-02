package com.openfinance360.asset

import com.openfinance360.account.MAX_FEE_RATE
import com.openfinance360.calc.InterestMethod
import com.openfinance360.calc.ValuationMode
import com.openfinance360.common.BadRequestException
import com.openfinance360.common.NotFoundException
import com.openfinance360.common.args
import com.openfinance360.common.dateOrNull
import com.openfinance360.common.longArray
import com.openfinance360.common.longOrNull
import com.openfinance360.common.stringArray
import com.openfinance360.history.RecomputeQueue
import com.openfinance360.list.ListService
import com.openfinance360.security.Ws
import com.openfinance360.workspace.TrendMode
import jakarta.validation.constraints.NotBlank
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.sql.ResultSet
import java.time.LocalDate

data class Asset(
    val assetId: Long,
    val name: String,
    val code: String,
    val isin: String?,
    val priceKey: String?,
    val assetClassId: Long,
    val assetClassCode: String,
    val valuationMode: ValuationMode,
    val priceSource: String,
    val currency: String,
    val familyId: Long?,
    val tags: List<String>,
    val url: String?,
    val interestMethod: InterestMethod,
    val capitalisation: String,
    /** Social charges rate on interest (0.172 = 17.2 %); null = the rate of its type, else the workspace rate. */
    val socialChargesRate: BigDecimal?,
    /** Yearly ongoing charges of a fund or ETF (0.002 = 0.20 %), deducted in projections; null = none. */
    val ongoingChargesRate: BigDecimal?,
    val lastPrice: BigDecimal?,
    val lastPriceDate: LocalDate?,
    val lastFetchFailed: Boolean,
    val positionCount: Int,
    /** Category values (TAG list), at most one per dimension. */
    val categoryTagIds: List<Long> = emptyList(),
    /** Asset type (e.g. "Livret A", "ETF World") whose projection assumptions the asset follows. */
    val assetTypeId: Long? = null,
    val assetTypeName: String? = null,
    /** Trend line of its price chart; null = as the workspace. */
    val trendMode: TrendMode? = null,
)

data class AssetRequest(
    @field:NotBlank val name: String,
    @field:NotBlank val code: String,
    val isin: String? = null,
    val priceKey: String? = null,
    val assetClassId: Long,
    val valuationMode: ValuationMode? = null,
    val priceSource: String = "MANUAL",
    val currency: String? = null,
    val familyId: Long? = null,
    val tags: List<String> = emptyList(),
    val url: String? = null,
    val interestMethod: InterestMethod = InterestMethod.NONE,
    val capitalisation: String = "YEAR_END",
    /** Social charges rate on interest, 0 to 1; null = the rate of its type, else the workspace rate. */
    val socialChargesRate: BigDecimal? = null,
    /** Yearly ongoing charges (TER), 0 to 0.2; null = none. */
    val ongoingChargesRate: BigDecimal? = null,
    /** Category values (TAG list), one per dimension at most; null keeps the current ones. */
    val categoryTagIds: List<Long>? = null,
    /** Asset type whose projection assumptions the asset follows; null = none. */
    val assetTypeId: Long? = null,
    /** Trend line of its price chart; null = as the workspace. */
    val trendMode: TrendMode? = null,
)

val PRICE_SOURCES = listOf("MANUAL", "YAHOO")

@Service
class AssetService(
    private val jdbc: JdbcClient,
    private val lists: ListService,
    private val workspaces: com.openfinance360.workspace.WorkspaceService,
    private val queue: RecomputeQueue,
    private val categories: CategoryService,
) {
    private val select = """
        select a.*, c.code as class_code, ${CategoryService.ASSET_TAGS} as category_tag_ids, lp.price as last_price, lp.price_date as last_price_date,
               coalesce(fl.success = false, false) as last_failed,
               (select count(*) from position p where p.asset_id = a.asset_id) as position_count, at.name as asset_type_name
        from asset a
        left join asset_type at on at.asset_type_id = a.asset_type_id
        join list_value c on c.list_value_id = a.asset_class_id
        left join lateral (select price, price_date from asset_price ap where ap.asset_id = a.asset_id order by price_date desc limit 1) lp on true
        left join lateral (select success from price_fetch_log l where l.asset_id = a.asset_id order by fetched_at desc limit 1) fl on true
    """

    private fun map(rs: ResultSet, @Suppress("UNUSED_PARAMETER") n: Int) = Asset(
        rs.getLong("asset_id"), rs.getString("name"), rs.getString("code"), rs.getString("isin"), rs.getString("price_key"),
        rs.getLong("asset_class_id"), rs.getString("class_code"), ValuationMode.valueOf(rs.getString("valuation_mode")),
        rs.getString("price_source"), rs.getString("currency"), rs.longOrNull("family_id"), rs.stringArray("tags"),
        rs.getString("url"), InterestMethod.valueOf(rs.getString("interest_method")), rs.getString("capitalisation"),
        rs.getBigDecimal("social_charges_rate"), rs.getBigDecimal("ongoing_charges_rate"), rs.getBigDecimal("last_price"), rs.dateOrNull("last_price_date"), rs.getBoolean("last_failed"), rs.getInt("position_count"),
        rs.longArray("category_tag_ids"), rs.longOrNull("asset_type_id"), rs.getString("asset_type_name"),
        rs.getString("trend_mode")?.let(TrendMode::valueOf),
    )

    fun list(workspaceId: Long): List<Asset> =
        jdbc.sql("$select where a.workspace_id = ? order by a.name").param(workspaceId).query(::map).list()

    fun get(workspaceId: Long, id: Long): Asset =
        jdbc.sql("$select where a.workspace_id = ? and a.asset_id = ?").args(workspaceId, id).query(::map).optional()
            .orElseThrow { NotFoundException("Asset") }

    /** Assets with an automatic price source, across all workspaces (price job). */
    fun automatic(): List<Pair<Long, Asset>> =
        jdbc.sql("$select where a.price_source <> 'MANUAL' and a.price_key is not null order by a.workspace_id")
            .query { rs, n -> rs.getLong("workspace_id") to map(rs, n) }.list()

    private fun validate(ws: Ws, req: AssetRequest): Pair<ValuationMode, String> {
        lists.requireOf(ws.workspaceId, "ASSET_CLASS", req.assetClassId)
        req.familyId?.let { lists.requireOf(ws.workspaceId, "FAMILY", it) }
        if (req.priceSource !in PRICE_SOURCES) throw BadRequestException("invalid_price_source", "Unknown price source")
        if (req.priceSource != "MANUAL" && req.priceKey.isNullOrBlank()) throw BadRequestException("price_key_required", "A price key is required for automatic prices")
        if (req.capitalisation !in listOf("YEAR_END", "ANNIVERSARY")) throw BadRequestException("invalid_capitalisation", "Invalid capitalisation")
        req.categoryTagIds?.let { categories.validate(ws.workspaceId, it) }
        req.assetTypeId?.let {
            val n = jdbc.sql("select count(*) from asset_type where asset_type_id = ? and workspace_id = ?").args(it, ws.workspaceId).query(Long::class.java).single()
            if (n == 0L) throw BadRequestException("invalid_asset_type", "Unknown asset type")
        }
        req.socialChargesRate?.let {
            if (it.signum() < 0 || it > BigDecimal.ONE) throw BadRequestException("invalid_social_charges_rate", "The social charges rate must be between 0 and 100 %")
        }
        req.ongoingChargesRate?.let {
            if (it.signum() < 0 || it > MAX_FEE_RATE) throw BadRequestException("invalid_ongoing_charges_rate", "Ongoing charges must be between 0 and 20 %")
        }
        val currency = req.currency ?: workspaces.get(ws.workspaceId).defaultCurrency
        lists.requireCurrency(ws.workspaceId, currency)
        val classValue = lists.get(ws.workspaceId, req.assetClassId)
        val mode = req.valuationMode ?: ValuationMode.valueOf(classValue.attributes["valuation_mode"] as? String ?: "BALANCE")
        if (mode == ValuationMode.MARKET_PRICE && req.interestMethod != InterestMethod.NONE) {
            throw BadRequestException("interest_on_market_price", "Interest applies to balance assets only")
        }
        return mode to currency
    }

    @Transactional
    fun create(ws: Ws, req: AssetRequest): Asset {
        ws.requireNotReader()
        val (mode, currency) = validate(ws, req)
        val id = jdbc.sql(
            """insert into asset (workspace_id, name, code, isin, price_key, asset_class_id, valuation_mode, price_source, currency,
               family_id, tags, url, interest_method, capitalisation, social_charges_rate, ongoing_charges_rate, asset_type_id, trend_mode, created_by, updated_by)
               values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) returning asset_id""",
        ).args(
            ws.workspaceId, req.name.trim(), req.code.trim(), req.isin?.trim()?.ifBlank { null }, req.priceKey?.trim()?.ifBlank { null },
            req.assetClassId, mode.name, req.priceSource, currency, req.familyId, req.tags.toTypedArray(), req.url?.ifBlank { null },
            req.interestMethod.name, req.capitalisation, req.socialChargesRate, req.ongoingChargesRate, req.assetTypeId, req.trendMode?.name, ws.actor, ws.actor,
        ).query(Long::class.java).single()
        req.categoryTagIds?.let { categories.setAssetTags(ws, id, it) }
        return get(ws.workspaceId, id)
    }

    @Transactional
    fun update(ws: Ws, id: Long, req: AssetRequest): Asset {
        ws.requireNotReader()
        val before = get(ws.workspaceId, id)
        val (mode, currency) = validate(ws, req)
        jdbc.sql(
            """update asset set name = ?, code = ?, isin = ?, price_key = ?, asset_class_id = ?, valuation_mode = ?, price_source = ?,
               currency = ?, family_id = ?, tags = ?, url = ?, interest_method = ?, capitalisation = ?, social_charges_rate = ?, ongoing_charges_rate = ?, asset_type_id = ?, trend_mode = ?, updated_at = now(), updated_by = ?
               where asset_id = ? and workspace_id = ?""",
        ).args(
            req.name.trim(), req.code.trim(), req.isin?.trim()?.ifBlank { null }, req.priceKey?.trim()?.ifBlank { null }, req.assetClassId,
            mode.name, req.priceSource, currency, req.familyId, req.tags.toTypedArray(), req.url?.ifBlank { null },
            req.interestMethod.name, req.capitalisation, req.socialChargesRate, req.ongoingChargesRate, req.assetTypeId, req.trendMode?.name, ws.actor, id, ws.workspaceId,
        ).update()
        req.categoryTagIds?.let { categories.setAssetTags(ws, id, it) }
        // A new asset type brings other dated rates, used by the interest of its positions.
        if (before.valuationMode != mode || before.interestMethod != req.interestMethod || before.assetTypeId != req.assetTypeId) {
            queue.enqueueAsset(ws.workspaceId, id, null)
        }
        return get(ws.workspaceId, id)
    }

    fun delete(ws: Ws, id: Long) {
        ws.requireAdmin()
        if (get(ws.workspaceId, id).positionCount > 0) throw BadRequestException("asset_in_use", "This asset is held in positions")
        jdbc.sql("delete from asset where asset_id = ? and workspace_id = ?").args(id, ws.workspaceId).update()
    }
}
