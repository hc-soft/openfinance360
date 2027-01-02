package com.openfinance360.account

import com.openfinance360.asset.AssetRequest
import com.openfinance360.asset.AssetService
import com.openfinance360.asset.CategoryService
import com.openfinance360.calc.InterestMethod
import com.openfinance360.calc.ValuationMode
import com.openfinance360.common.BadRequestException
import com.openfinance360.common.NotFoundException
import com.openfinance360.common.args
import com.openfinance360.common.date
import com.openfinance360.common.dateOrNull
import com.openfinance360.common.longArray
import com.openfinance360.common.longOrNull
import com.openfinance360.history.RecomputeQueue
import com.openfinance360.security.PermissionService
import com.openfinance360.security.Ws
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.sql.ResultSet
import java.time.LocalDate

data class Position(
    val positionId: Long,
    val accountId: Long,
    val accountName: String,
    val assetId: Long,
    val assetName: String,
    val assetCode: String,
    val assetClassId: Long,
    val assetClassCode: String,
    val familyId: Long?,
    val currency: String,
    val valuationMode: ValuationMode,
    /** Effective interest method (position override, else asset). */
    val interestMethod: InterestMethod,
    val interestMethodOverride: InterestMethod?,
    val rateCycle: String,
    val incomeDestinationPositionId: Long?,
    val closed: Boolean,
    /** Effective category values: the position's own, else its asset's, per dimension. */
    val categoryTagIds: List<Long> = emptyList(),
    /** Category values set on the position itself, overriding the asset's. */
    val categoryOverrideIds: List<Long> = emptyList(),
    /** Effective tax and social charges rate on interest: the asset's, else its type's, else the workspace's. */
    val socialChargesRate: BigDecimal = BigDecimal.ZERO,
    /** Its account's type allows operation categories (current accounts, savings; not investment wrappers). */
    val categoriesEnabled: Boolean = false,
    /**
     * Yearly fees on the value used by projections: the asset's ongoing charges, plus the account's management fee
     * for a market-priced line (a unit of account; a euro fund's rate is already net of it).
     */
    val feeRate: BigDecimal = BigDecimal.ZERO,
) {
    val displayName get() = "$accountName › $assetCode"
}

data class PositionRequest(
    val assetId: Long? = null,
    /** Creates the asset in place when assetId is null. */
    val newAsset: AssetRequest? = null,
    val interestMethod: InterestMethod? = null,
    val rateCycle: String? = null,
    val incomeDestinationPositionId: Long? = null,
    val closed: Boolean = false,
    /** Category values overriding the asset's; null keeps the current ones. */
    val categoryOverrideIds: List<Long>? = null,
)

data class PositionRate(
    val positionRateId: Long, val positionId: Long, val annualRate: BigDecimal, val effectiveDate: LocalDate, val endDate: LocalDate?, val comment: String?,
)
/** A dated rate a position inherits from its asset or the asset's type ([source] ASSET or TYPE, [ownerName] its name). */
data class InheritedRate(val source: String, val ownerName: String, val annualRate: BigDecimal, val effectiveDate: LocalDate, val endDate: LocalDate?, val comment: String?)
data class RateRequest(val annualRate: BigDecimal, val effectiveDate: LocalDate, val endDate: LocalDate? = null, val comment: String? = null)

@Service
class PositionService(
    private val jdbc: JdbcClient,
    private val permissions: PermissionService,
    private val assets: AssetService,
    private val queue: RecomputeQueue,
    private val categories: CategoryService,
) {
    private val select = """
        select p.*, ${CategoryService.POSITION_TAGS} as category_tag_ids, ${CategoryService.POSITION_OVERRIDES} as category_override_ids, ac.name as account_name, ac.currency as account_currency, a.name as asset_name, a.code as asset_code,
               a.asset_class_id, c.code as class_code, a.family_id, a.currency as asset_currency, a.valuation_mode,
               a.interest_method as asset_interest_method, a.capitalisation,
               coalesce(a.social_charges_rate, aty.social_charges_rate, w.social_charges_rate) as effective_social_charges_rate,
               coalesce((at.attributes ->> 'categories')::boolean, false) as categories_enabled,
               coalesce(a.ongoing_charges_rate, 0) + case when a.valuation_mode = 'MARKET_PRICE' then coalesce(ac.management_fee_rate, 0) else 0 end as fee_rate
        from position p join account ac on ac.account_id = p.account_id join asset a on a.asset_id = p.asset_id
        join list_value at on at.list_value_id = ac.account_type_id
        join workspace w on w.workspace_id = p.workspace_id
        join list_value c on c.list_value_id = a.asset_class_id
        left join asset_type aty on aty.asset_type_id = a.asset_type_id"""

    private fun map(rs: ResultSet, @Suppress("UNUSED_PARAMETER") n: Int): Position {
        val override = rs.getString("interest_method")?.let { InterestMethod.valueOf(it) }
        return Position(
            rs.getLong("position_id"), rs.getLong("account_id"), rs.getString("account_name"), rs.getLong("asset_id"),
            rs.getString("asset_name"), rs.getString("asset_code"), rs.getLong("asset_class_id"), rs.getString("class_code"),
            rs.longOrNull("family_id"), rs.getString("asset_currency"), ValuationMode.valueOf(rs.getString("valuation_mode")),
            override ?: InterestMethod.valueOf(rs.getString("asset_interest_method")), override,
            rs.getString("rate_cycle") ?: rs.getString("capitalisation"), rs.longOrNull("income_destination_position_id"), rs.getBoolean("closed"),
            rs.longArray("category_tag_ids"), rs.longArray("category_override_ids"), rs.getBigDecimal("effective_social_charges_rate"),
            rs.getBoolean("categories_enabled"), rs.getBigDecimal("fee_rate"),
        )
    }

    /** Internal use (jobs, calculations): no permission check. */
    fun all(workspaceId: Long): List<Position> =
        jdbc.sql("$select where p.workspace_id = ? order by ac.name, a.code").param(workspaceId).query(::map).list()

    fun find(workspaceId: Long, id: Long): Position =
        jdbc.sql("$select where p.workspace_id = ? and p.position_id = ?").args(workspaceId, id).query(::map).optional()
            .orElseThrow { NotFoundException("Position") }

    fun visible(ws: Ws): List<Position> {
        val ids = permissions.visibleAccountIds(ws)
        return all(ws.workspaceId).filter { it.accountId in ids }
    }

    fun byAccount(ws: Ws, accountId: Long): List<Position> {
        permissions.requireRead(ws, accountId)
        return all(ws.workspaceId).filter { it.accountId == accountId }
    }

    fun get(ws: Ws, id: Long): Position {
        permissions.requireReadPosition(ws, id)
        return find(ws.workspaceId, id)
    }

    private fun checkDestination(ws: Ws, dest: Long?, self: Long?) {
        if (dest == null) return
        if (dest == self) throw BadRequestException("invalid_destination", "A position cannot pay income to itself")
        permissions.requireReadPosition(ws, dest)
    }

    @Transactional
    fun create(ws: Ws, accountId: Long, req: PositionRequest): Position {
        permissions.requireWrite(ws, accountId)
        val assetId = req.assetId?.also { assets.get(ws.workspaceId, it) }
            ?: req.newAsset?.let { assets.create(ws, it).assetId }
            ?: throw BadRequestException("asset_required", "Choose an asset or create one")
        checkDestination(ws, req.incomeDestinationPositionId, null)
        val id = jdbc.sql(
            """insert into position (workspace_id, account_id, asset_id, interest_method, rate_cycle, income_destination_position_id, closed, created_by, updated_by)
               values (?, ?, ?, ?, ?, ?, ?, ?, ?) returning position_id""",
        ).args(ws.workspaceId, accountId, assetId, req.interestMethod?.name, req.rateCycle, req.incomeDestinationPositionId, req.closed, ws.actor, ws.actor)
            .query(Long::class.java).single()
        req.categoryOverrideIds?.let { categories.setPositionTags(ws, id, it) }
        return find(ws.workspaceId, id)
    }

    @Transactional
    fun update(ws: Ws, id: Long, req: PositionRequest): Position {
        permissions.requireWritePosition(ws, id)
        val before = find(ws.workspaceId, id)
        checkDestination(ws, req.incomeDestinationPositionId, id)
        jdbc.sql(
            """update position set interest_method = ?, rate_cycle = ?, income_destination_position_id = ?, closed = ?, updated_at = now(), updated_by = ?
               where position_id = ? and workspace_id = ?""",
        ).args(req.interestMethod?.name, req.rateCycle, req.incomeDestinationPositionId, req.closed, ws.actor, id, ws.workspaceId).update()
        req.categoryOverrideIds?.let { categories.setPositionTags(ws, id, it) }
        val after = find(ws.workspaceId, id)
        if (after.interestMethod != before.interestMethod) queue.enqueuePosition(ws.workspaceId, id, null)
        return after
    }

    @Transactional
    fun delete(ws: Ws, id: Long) {
        permissions.requireWritePosition(ws, id)
        val ops = jdbc.sql("select count(*) from operation where position_id = ?").param(id).query(Int::class.java).single()
        if (ops > 0) throw BadRequestException("position_has_operations", "Delete its operations first, or close the position")
        jdbc.sql("delete from position where position_id = ? and workspace_id = ?").args(id, ws.workspaceId).update()
    }

    // ---------------------------------------------------------------- rates
    fun rates(workspaceId: Long, positionId: Long): List<PositionRate> =
        jdbc.sql("select * from position_rate where position_id = ? and workspace_id = ? order by effective_date").args(positionId, workspaceId)
            .query { rs, _ ->
                PositionRate(rs.getLong("position_rate_id"), positionId, rs.getBigDecimal("annual_rate"), rs.date("effective_date"), rs.dateOrNull("end_date"), rs.getString("comment"))
            }.list()

    /**
     * Dated rates a position inherits: those of its asset and of the asset's type (e.g. Livret A 1.7 % from
     * 2026-02-01), entered once for every position. [InheritedRate.source] is ASSET or TYPE.
     */
    fun inheritedRates(workspaceId: Long, assetId: Long): List<InheritedRate> =
        jdbc.sql(
            """select 'TYPE' as source, t.name as owner_name, r.annual_rate, r.effective_date, r.end_date, r.comment
               from asset a join asset_type t on t.asset_type_id = a.asset_type_id join asset_type_rate r on r.asset_type_id = t.asset_type_id
               where a.asset_id = ? and a.workspace_id = ?
               union all
               select 'ASSET', a.name, r.annual_rate, r.effective_date, r.end_date, r.comment
               from asset a join asset_projection_rate r on r.asset_id = a.asset_id where a.asset_id = ? and a.workspace_id = ?
               order by effective_date""",
        ).args(assetId, workspaceId, assetId, workspaceId).query { rs, _ ->
            InheritedRate(rs.getString("source"), rs.getString("owner_name"), rs.getBigDecimal("annual_rate"), rs.date("effective_date"), rs.dateOrNull("end_date"), rs.getString("comment"))
        }.list()

    fun ratesOf(ws: Ws, positionId: Long): List<PositionRate> {
        permissions.requireReadPosition(ws, positionId)
        return rates(ws.workspaceId, positionId)
    }

    @Transactional
    fun saveRate(ws: Ws, positionId: Long, rateId: Long?, req: RateRequest): List<PositionRate> {
        permissions.requireWritePosition(ws, positionId)
        if (req.endDate != null && req.endDate.isBefore(req.effectiveDate)) throw BadRequestException("invalid_dates", "End date before effective date")
        var from = req.effectiveDate
        if (rateId == null) {
            jdbc.sql(
                """insert into position_rate (workspace_id, position_id, annual_rate, effective_date, end_date, comment, created_by, updated_by)
                   values (?, ?, ?, ?, ?, ?, ?, ?)""",
            ).args(ws.workspaceId, positionId, req.annualRate, req.effectiveDate, req.endDate, req.comment, ws.actor, ws.actor).update()
        } else {
            val old = rates(ws.workspaceId, positionId).firstOrNull { it.positionRateId == rateId } ?: throw NotFoundException("Rate")
            from = minOf(from, old.effectiveDate)
            jdbc.sql(
                """update position_rate set annual_rate = ?, effective_date = ?, end_date = ?, comment = ?, updated_at = now(), updated_by = ?
                   where position_rate_id = ? and workspace_id = ?""",
            ).args(req.annualRate, req.effectiveDate, req.endDate, req.comment, ws.actor, rateId, ws.workspaceId).update()
        }
        queue.enqueuePosition(ws.workspaceId, positionId, from)
        return rates(ws.workspaceId, positionId)
    }

    @Transactional
    fun deleteRate(ws: Ws, positionId: Long, rateId: Long) {
        permissions.requireWritePosition(ws, positionId)
        val old = rates(ws.workspaceId, positionId).firstOrNull { it.positionRateId == rateId } ?: throw NotFoundException("Rate")
        jdbc.sql("delete from position_rate where position_rate_id = ?").param(rateId).update()
        queue.enqueuePosition(ws.workspaceId, positionId, old.effectiveDate)
    }
}
