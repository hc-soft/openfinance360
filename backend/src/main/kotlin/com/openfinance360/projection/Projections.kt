package com.openfinance360.projection

import com.openfinance360.account.Position
import com.openfinance360.account.PositionService
import com.openfinance360.asset.AssetService
import com.openfinance360.asset.PriceJob
import com.openfinance360.asset.PriceService
import com.openfinance360.calc.OpType
import com.openfinance360.calc.ValuationMode
import com.openfinance360.common.BadRequestException
import com.openfinance360.common.NotFoundException
import com.openfinance360.common.args
import com.openfinance360.common.date
import com.openfinance360.common.dateOrNull
import com.openfinance360.dashboard.DashboardService
import com.openfinance360.dashboard.Scope
import com.openfinance360.history.HistoryService
import com.openfinance360.history.RecomputeQueue
import com.openfinance360.list.ListService
import com.openfinance360.operation.monthsOf
import com.openfinance360.operation.RecurringService
import com.openfinance360.security.Ws
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.math.RoundingMode
import java.sql.ResultSet
import java.time.LocalDate
import jakarta.validation.constraints.NotBlank
import java.time.temporal.ChronoUnit
import kotlin.math.pow

/** Pessimistic (P10) / prudent (P25) / central (P50) / optimistic (P75) values; rates as fractions (0.05 = 5 %). */
data class ScenarioRates(val pessimistic: BigDecimal? = null, val prudent: BigDecimal? = null, val central: BigDecimal? = null, val optimistic: BigDecimal? = null) {
    fun toValues() = ScenarioValues(pessimistic?.toDouble(), prudent?.toDouble(), central?.toDouble(), optimistic?.toDouble())
    fun all() = listOf(pessimistic, prudent, central, optimistic)

    companion object {
        val NONE = ScenarioRates()
        fun of(t: ScenarioValues) = ScenarioRates(t.pessimistic?.let(::dec6), t.prudent?.let(::dec6), t.central?.let(::dec6), t.optimistic?.let(::dec6))
        private fun dec6(d: Double) = BigDecimal(d).setScale(6, RoundingMode.HALF_EVEN)
    }
}

/** A dated rate of an asset or of an asset type ([ownerId]). */
data class ProjectionRate(val projectionRateId: Long, val ownerId: Long, val annualRate: BigDecimal, val effectiveDate: LocalDate, val endDate: LocalDate?, val comment: String?)
data class ProjectionRateRequest(val annualRate: BigDecimal, val effectiveDate: LocalDate, val endDate: LocalDate? = null, val comment: String? = null)

/**
 * The projection assumptions of an asset or of an asset type: its own values (null = follow the default)
 * and what an empty value follows: for an asset, its type's value, else the default of its class; for a type, the class default.
 */
data class AssetProjection(
    val assetId: Long?,
    val assetTypeId: Long?,
    val assetTypeName: String?,
    val kind: ProjectionKind,
    val growth: ScenarioRates,
    val yield: ScenarioRates,
    val defaultGrowth: ScenarioRates,
    val defaultYield: ScenarioRates,
    val comment: String?,
    val rates: List<ProjectionRate>,
    /** Asset: the dated rates of its type, which apply too (the asset's own rate wins on the same start date). */
    val typeRates: List<ProjectionRate> = emptyList(),
)

data class AssetProjectionRequest(
    val growth: ScenarioRates = ScenarioRates.NONE,
    val yield: ScenarioRates = ScenarioRates.NONE,
    val comment: String? = null,
)

data class AssetRef(val assetId: Long, val name: String, val code: String)

/** An asset type (e.g. "Livret A", "LDD", "ETF World"): projection assumptions entered once for all the assets that follow it. */
data class AssetType(
    val assetTypeId: Long,
    val name: String,
    val assetClassId: Long,
    val assetClassCode: String,
    val kind: ProjectionKind,
    val growth: ScenarioRates,
    val yield: ScenarioRates,
    val comment: String?,
    val rates: List<ProjectionRate>,
    val assets: List<AssetRef>,
    /** Tax and social charges withheld on interest (0.314 = 31.4 %); null = the workspace rate. An asset's own rate wins. */
    val socialChargesRate: BigDecimal?,
)

data class AssetTypeRequest(
    @field:NotBlank val name: String,
    val assetClassId: Long,
    /** The assets that follow this type; null keeps the current ones. */
    val assetIds: List<Long>? = null,
    val socialChargesRate: BigDecimal? = null,
)

/** Annualised price change over the available history (up to 30 years). */
data class HistoricalReturn(val from: LocalDate, val to: LocalDate, val years: BigDecimal, val annualReturn: BigDecimal, val source: String)

/**
 * Wealth on a date. [total] is the gross wealth: financial positions plus real estate (properties, share held, and positions
 * of the real estate class); [realEstate] its real estate part; [debt] the capital still due on loans (share borne);
 * [net] = total - debt; [exRealEstate] = total - realEstate. [byClass] is keyed by asset class id, plus
 * [ProjectionService.PROPERTIES] for the properties and [ProjectionService.RENTAL_CASH] for rents kept as cash.
 */
data class ProjectionPoint(
    val date: LocalDate, val total: BigDecimal, val contributions: BigDecimal, val byClass: Map<String, BigDecimal>,
    val realEstate: BigDecimal = BigDecimal.ZERO, val debt: BigDecimal = BigDecimal.ZERO,
    val net: BigDecimal = total, val exRealEstate: BigDecimal = total,
)
data class ScenarioResult(val scenario: Scenario, val points: List<ProjectionPoint>)

data class PositionProjection(
    val positionId: Long, val accountName: String, val assetId: Long, val assetName: String, val assetCode: String, val assetClassId: Long,
    val kind: ProjectionKind, val value: BigDecimal,
    /** Value per scenario at each horizon (same order as [ProjectionResult.horizons]). */
    val atHorizons: Map<Scenario, List<BigDecimal>>,
    /** Rate (RATE) or yearly price change (MARKET) used now, per scenario. */
    val growth: ScenarioRates,
    val yield: ScenarioRates,
    val customised: Boolean,
    val assetTypeName: String? = null,
    /** Yearly fees deducted (account management fee on units of account + ongoing charges), 0.0075 = 0.75 %. */
    val feeRate: BigDecimal = BigDecimal.ZERO,
)

/**
 * A future flow: [source] RECURRING (recurring operation, DCA plan), MONTHLY (extra monthly amount), SIMULATION (DCA simulation),
 * DCA_YEAR (DCA per year on a support, [label] its name), EVENT (one-off income or expense, [label] its label),
 * RENT (net rental income of a property, [label] its name) or LOAN (instalments and insurance of a loan, [label] its name).
 */
data class ProjectedFlowLine(
    val positionId: Long?, val fromPositionId: Long?, val amount: BigDecimal, val months: Int, val next: LocalDate, val source: String,
    val until: LocalDate? = null, val label: String? = null,
    /** Years left out: a DCA per year replaces this plan then. */
    val skipYears: List<Int> = emptyList(),
    /** EVENT with no position: spread over the wealth in proportion to the value of each position ([amount] is signed). */
    val prorata: Boolean = false,
) {
    val paidIn get() = source != "RENT" && source != "LOAN"
}

/** A property in the projection: value of the share held today and at each horizon, per scenario. */
data class PropertyProjection(
    val propertyId: Long, val name: String, val usage: PropertyUsage, val ownershipPct: BigDecimal, val value: BigDecimal,
    val atHorizons: Map<Scenario, List<BigDecimal>>, val growth: ScenarioRates, val yearlyNetIncome: BigDecimal?,
)

/** A loan in the projection: capital due (share borne) today and at each horizon. */
data class LoanProjection(
    val loanId: Long, val name: String, val kind: LoanKind, val balance: BigDecimal, val atHorizons: List<BigDecimal>,
    val monthlyPayment: BigDecimal, val endDate: LocalDate?,
)

/**
 * A DCA simulation: [amount] paid in at each payment, every [frequency], into the selected positions of an asset class
 * ([target] CLASS, [id] its list value) or of an asset (ASSET), split by current value.
 */
data class DcaSimulation(val target: String, val id: Long, val amount: BigDecimal, val frequency: String = "MONTHLY") {
    companion object {
        /** Parses "CLASS:12:100:MONTHLY" (100 a month). */
        fun parse(text: String): DcaSimulation {
            val parts = text.split(':')
            val sim = runCatching {
                DcaSimulation(parts[0].uppercase(), parts[1].toLong(), BigDecimal(parts[2]), parts.getOrNull(3)?.uppercase() ?: "MONTHLY")
            }.getOrNull()
            if (sim == null || sim.target !in setOf("CLASS", "ASSET") || sim.frequency !in FREQUENCIES || sim.amount.signum() <= 0) {
                throw BadRequestException("invalid_simulation", "Invalid DCA simulation: $text")
            }
            return sim
        }
        val FREQUENCIES = setOf("MONTHLY", "QUARTERLY", "SEMIANNUAL", "YEARLY")
    }
}

data class ProjectionResult(
    val asOf: LocalDate,
    val currency: String,
    val years: Int,
    val horizons: List<Int>,
    val startValue: BigDecimal,
    val scenarios: List<ScenarioResult>,
    val positions: List<PositionProjection>,
    val flows: List<ProjectedFlowLine>,
    val otherCurrencies: List<String>,
    /** With DCA simulations: the central scenario without them, to show their effect. */
    val baseline: List<ProjectionPoint>? = null,
    /** Indexes of the simulations that match no selected position. */
    val unmatchedSimulations: List<Int> = emptyList(),
    /**
     * Average annualised return of each scenario over [years]: that of the current holdings alone (no payment in or out),
     * net of social charges and fees, so it is weighted by the composition of the wealth and follows its dated rates.
     */
    val averageReturns: List<ScenarioReturn> = emptyList(),
    val properties: List<PropertyProjection> = emptyList(),
    val loans: List<LoanProjection> = emptyList(),
)

data class ScenarioReturn(val scenario: Scenario, val percentile: Int, val annualReturn: BigDecimal?)

data class ProjectionParams(
    val years: Int = 15,
    val recurring: Boolean = true,
    val monthlyAmount: BigDecimal? = null,
    val monthlyPositionId: Long? = null,
    val simulations: List<DcaSimulation> = emptyList(),
    /** Include the properties and loans (Real estate and loans page). */
    val realEstate: Boolean = true,
    /** Include the DCA per year and the one-off events. */
    val plan: Boolean = true,
)

@Service
class ProjectionService(
    private val jdbc: JdbcClient,
    private val assets: AssetService,
    private val positions: PositionService,
    private val dashboards: DashboardService,
    private val recurring: RecurringService,
    private val history: HistoryService,
    private val prices: PriceService,
    private val priceJob: PriceJob,
    private val lists: ListService,
    private val queue: RecomputeQueue,
    private val realEstate: RealEstateService,
    private val planService: ProjectionPlanService,
) {
    // ---------------------------------------------------------------- assumptions
    private fun kindOf(mode: ValuationMode) = if (mode == ValuationMode.BALANCE) ProjectionKind.RATE else ProjectionKind.MARKET

    private data class Stored(val growth: ScenarioRates, val yield: ScenarioRates, val comment: String?) {
        fun growth() = growth.toValues()
        fun yield() = yield.toValues()
    }

    private fun storedOf(rs: ResultSet) = Stored(
        ScenarioRates(rs.getBigDecimal("growth_pessimistic"), rs.getBigDecimal("growth_prudent"), rs.getBigDecimal("growth_central"), rs.getBigDecimal("growth_optimistic")),
        ScenarioRates(rs.getBigDecimal("yield_pessimistic"), rs.getBigDecimal("yield_prudent"), rs.getBigDecimal("yield_central"), rs.getBigDecimal("yield_optimistic")),
        rs.getString("comment"),
    )

    /** Own values of the assets that have some. */
    private fun stored(workspaceId: Long): Map<Long, Stored> =
        jdbc.sql("select * from asset_projection where workspace_id = ?").param(workspaceId)
            .query { rs, _ -> rs.getLong("asset_id") to storedOf(rs) }.list().toMap()

    /** Where dated rates and values are kept: on assets or on asset types. */
    private enum class Owner(val rateTable: String, val rateId: String, val ownerColumn: String) {
        ASSET("asset_projection_rate", "asset_projection_rate_id", "asset_id"),
        TYPE("asset_type_rate", "asset_type_rate_id", "asset_type_id"),
    }

    private fun rates(workspaceId: Long, owner: Owner = Owner.ASSET): Map<Long, List<ProjectionRate>> =
        jdbc.sql("select * from ${owner.rateTable} where workspace_id = ? order by effective_date").param(workspaceId).query { rs, _ ->
            ProjectionRate(
                rs.getLong(owner.rateId), rs.getLong(owner.ownerColumn), rs.getBigDecimal("annual_rate"), rs.date("effective_date"),
                rs.dateOrNull("end_date"), rs.getString("comment"),
            )
        }.list().groupBy { it.ownerId }

    private data class TypeRow(val id: Long, val name: String, val classId: Long, val classCode: String, val mode: ValuationMode, val values: Stored, val socialChargesRate: BigDecimal?)

    private fun typeRows(workspaceId: Long): Map<Long, TypeRow> =
        jdbc.sql(
            """select t.*, c.code as class_code, c.attributes ->> 'valuation_mode' as mode
               from asset_type t join list_value c on c.list_value_id = t.asset_class_id where t.workspace_id = ? order by t.name""",
        ).param(workspaceId).query { rs, _ ->
            TypeRow(
                rs.getLong("asset_type_id"), rs.getString("name"), rs.getLong("asset_class_id"), rs.getString("class_code"),
                ValuationMode.valueOf(rs.getString("mode") ?: "BALANCE"), storedOf(rs), rs.getBigDecimal("social_charges_rate"),
            )
        }.list().associateBy { it.id }

    private fun typeRow(workspaceId: Long, id: Long) = typeRows(workspaceId)[id] ?: throw NotFoundException("Asset type")

    fun get(workspaceId: Long, assetId: Long): AssetProjection {
        val asset = assets.get(workspaceId, assetId)
        val s = stored(workspaceId)[assetId]
        val d = ProjectionDefaults.of(asset.assetClassCode)
        val type = asset.assetTypeId?.let { typeRows(workspaceId)[it] }
        val inheritedGrowth = (type?.values?.growth() ?: ScenarioValues.NONE).orElse(d.growth)
        val inheritedYield = (type?.values?.yield() ?: ScenarioValues.NONE).orElse(d.yield)
        return AssetProjection(
            assetId, type?.id, type?.name, kindOf(asset.valuationMode),
            s?.growth ?: ScenarioRates.NONE, s?.yield ?: ScenarioRates.NONE,
            ScenarioRates.of(inheritedGrowth), ScenarioRates.of(inheritedYield), s?.comment, rates(workspaceId)[assetId].orEmpty(),
            type?.let { rates(workspaceId, Owner.TYPE)[it.id] }.orEmpty(),
        )
    }

    private fun checkRate(r: BigDecimal?) {
        if (r != null && (r < BigDecimal("-0.9") || r > BigDecimal.ONE)) throw BadRequestException("invalid_rate", "Rates must be between -90 % and 100 %")
    }

    private fun checkValues(req: AssetProjectionRequest) =
        listOf(req.growth, req.yield).forEach { it.all().forEach(::checkRate) }

    @Transactional
    fun save(ws: Ws, assetId: Long, req: AssetProjectionRequest): AssetProjection {
        ws.requireNotReader()
        assets.get(ws.workspaceId, assetId)
        checkValues(req)
        jdbc.sql(
            """insert into asset_projection (workspace_id, asset_id, growth_pessimistic, growth_prudent, growth_central, growth_optimistic,
                 yield_pessimistic, yield_prudent, yield_central, yield_optimistic, comment, created_by, updated_by)
               values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
               on conflict (asset_id) do update set growth_pessimistic = excluded.growth_pessimistic, yield_pessimistic = excluded.yield_pessimistic,
                 growth_prudent = excluded.growth_prudent, growth_central = excluded.growth_central,
                 growth_optimistic = excluded.growth_optimistic, yield_prudent = excluded.yield_prudent, yield_central = excluded.yield_central,
                 yield_optimistic = excluded.yield_optimistic, comment = excluded.comment, updated_at = now(), updated_by = excluded.updated_by""",
        ).args(
            ws.workspaceId, assetId, req.growth.pessimistic, req.growth.prudent, req.growth.central, req.growth.optimistic,
            req.yield.pessimistic, req.yield.prudent, req.yield.central, req.yield.optimistic, req.comment?.ifBlank { null }, ws.actor, ws.actor,
        ).update()
        return get(ws.workspaceId, assetId)
    }

    /** Saves a dated rate; returns the first date whose interest changes. */
    private fun saveRate(ws: Ws, owner: Owner, ownerId: Long, rateId: Long?, req: ProjectionRateRequest): LocalDate {
        checkRate(req.annualRate)
        if (req.endDate != null && req.endDate.isBefore(req.effectiveDate)) throw BadRequestException("invalid_dates", "End date before effective date")
        val existing = rates(ws.workspaceId, owner)[ownerId].orEmpty()
        val clash = existing.any { it.effectiveDate == req.effectiveDate && it.projectionRateId != rateId }
        if (clash) throw BadRequestException("duplicate_rate", "A rate already starts on that date")
        if (rateId == null) {
            jdbc.sql(
                """insert into ${owner.rateTable} (workspace_id, ${owner.ownerColumn}, annual_rate, effective_date, end_date, comment, created_by, updated_by)
                   values (?, ?, ?, ?, ?, ?, ?, ?)""",
            ).args(ws.workspaceId, ownerId, req.annualRate, req.effectiveDate, req.endDate, req.comment?.ifBlank { null }, ws.actor, ws.actor).update()
        } else {
            val n = jdbc.sql(
                """update ${owner.rateTable} set annual_rate = ?, effective_date = ?, end_date = ?, comment = ?, updated_at = now(), updated_by = ?
                   where ${owner.rateId} = ? and ${owner.ownerColumn} = ? and workspace_id = ?""",
            ).args(req.annualRate, req.effectiveDate, req.endDate, req.comment?.ifBlank { null }, ws.actor, rateId, ownerId, ws.workspaceId).update()
            if (n == 0) throw NotFoundException("Rate")
        }
        return listOfNotNull(req.effectiveDate, existing.firstOrNull { it.projectionRateId == rateId }?.effectiveDate).min()
    }

    /** Deletes a dated rate; returns its start date. */
    private fun deleteRate(ws: Ws, owner: Owner, ownerId: Long, rateId: Long): LocalDate {
        ws.requireNotReader()
        val old = rates(ws.workspaceId, owner)[ownerId].orEmpty().firstOrNull { it.projectionRateId == rateId } ?: throw NotFoundException("Rate")
        val n = jdbc.sql("delete from ${owner.rateTable} where ${owner.rateId} = ? and ${owner.ownerColumn} = ? and workspace_id = ?")
            .args(rateId, ownerId, ws.workspaceId).update()
        if (n == 0) throw NotFoundException("Rate")
        return old.effectiveDate
    }

    /** Dated rates of assets and types also drive the real interest of the positions: recompute them from [from]. */
    private fun recomputeType(ws: Ws, typeId: Long, from: LocalDate?) =
        assets.list(ws.workspaceId).filter { it.assetTypeId == typeId }.forEach { queue.enqueueAsset(ws.workspaceId, it.assetId, from) }

    @Transactional
    fun saveRate(ws: Ws, assetId: Long, rateId: Long?, req: ProjectionRateRequest): AssetProjection {
        ws.requireNotReader()
        assets.get(ws.workspaceId, assetId)
        queue.enqueueAsset(ws.workspaceId, assetId, saveRate(ws, Owner.ASSET, assetId, rateId, req))
        return get(ws.workspaceId, assetId)
    }

    @Transactional
    fun deleteRate(ws: Ws, assetId: Long, rateId: Long) = queue.enqueueAsset(ws.workspaceId, assetId, deleteRate(ws, Owner.ASSET, assetId, rateId))

    // ---------------------------------------------------------------- asset types
    fun types(ws: Ws): List<AssetType> {
        val rates = rates(ws.workspaceId, Owner.TYPE)
        val members = assets.list(ws.workspaceId).filter { it.assetTypeId != null }.groupBy { it.assetTypeId!! }
        return typeRows(ws.workspaceId).values.map { t ->
            AssetType(
                t.id, t.name, t.classId, t.classCode, kindOf(t.mode), t.values.growth, t.values.yield, t.values.comment,
                rates[t.id].orEmpty(), members[t.id].orEmpty().map { AssetRef(it.assetId, it.name, it.code) }, t.socialChargesRate,
            )
        }
    }

    fun type(ws: Ws, id: Long): AssetType = types(ws).firstOrNull { it.assetTypeId == id } ?: throw NotFoundException("Asset type")

    @Transactional
    fun saveType(ws: Ws, id: Long?, req: AssetTypeRequest): AssetType {
        ws.requireNotReader()
        lists.requireOf(ws.workspaceId, "ASSET_CLASS", req.assetClassId)
        val name = req.name.trim()
        if (typeRows(ws.workspaceId).values.any { it.name.equals(name, ignoreCase = true) && it.id != id }) {
            throw BadRequestException("duplicate_name", "An asset type already has this name")
        }
        req.socialChargesRate?.let {
            if (it.signum() < 0 || it > BigDecimal.ONE) throw BadRequestException("invalid_social_charges_rate", "The social charges rate is between 0 and 1")
        }
        val typeId = if (id == null) {
            jdbc.sql("insert into asset_type (workspace_id, name, asset_class_id, social_charges_rate, created_by, updated_by) values (?, ?, ?, ?, ?, ?) returning asset_type_id")
                .args(ws.workspaceId, name, req.assetClassId, req.socialChargesRate, ws.actor, ws.actor).query(Long::class.java).single()
        } else {
            typeRow(ws.workspaceId, id)
            jdbc.sql("update asset_type set name = ?, asset_class_id = ?, social_charges_rate = ?, updated_at = now(), updated_by = ? where asset_type_id = ? and workspace_id = ?")
                .args(name, req.assetClassId, req.socialChargesRate, ws.actor, id, ws.workspaceId).update()
            id
        }
        req.assetIds?.let { ids ->
            val all = assets.list(ws.workspaceId)
            val known = all.map { it.assetId }.toSet()
            if (!known.containsAll(ids)) throw NotFoundException("Asset")
            // Assets joining or leaving the type: their positions' interest follows other dated rates.
            val before = all.filter { it.assetTypeId == typeId }.map { it.assetId }.toSet()
            val firstRate = rates(ws.workspaceId, Owner.TYPE)[typeId].orEmpty().minOfOrNull { it.effectiveDate }
            val leaving = all.filter { it.assetId in ids && it.assetTypeId != null && it.assetTypeId != typeId }
            ((before - ids.toSet()) + (ids.toSet() - before)).forEach { queue.enqueueAsset(ws.workspaceId, it, firstRate) }
            leaving.forEach { queue.enqueueAsset(ws.workspaceId, it.assetId, null) }
            jdbc.sql("update asset set asset_type_id = null, updated_at = now(), updated_by = ? where asset_type_id = ? and workspace_id = ?")
                .args(ws.actor, typeId, ws.workspaceId).update()
            if (ids.isNotEmpty()) {
                jdbc.sql("update asset set asset_type_id = ?, updated_at = now(), updated_by = ? where workspace_id = ? and asset_id = any(?)")
                    .args(typeId, ws.actor, ws.workspaceId, ids.toTypedArray()).update()
            }
        }
        return type(ws, typeId)
    }

    @Transactional
    fun deleteType(ws: Ws, id: Long) {
        ws.requireNotReader()
        rates(ws.workspaceId, Owner.TYPE)[id].orEmpty().minOfOrNull { it.effectiveDate }?.let { recomputeType(ws, id, it) }
        val n = jdbc.sql("delete from asset_type where asset_type_id = ? and workspace_id = ?").args(id, ws.workspaceId).update()
        if (n == 0) throw NotFoundException("Asset type")
    }

    /** The assumptions of a type, in the same shape as an asset's (the defaults are those of its class). */
    fun typeProjection(ws: Ws, id: Long): AssetProjection {
        val t = typeRow(ws.workspaceId, id)
        val d = ProjectionDefaults.of(t.classCode)
        return AssetProjection(
            null, t.id, t.name, kindOf(t.mode), t.values.growth, t.values.yield, ScenarioRates.of(d.growth), ScenarioRates.of(d.yield),
            t.values.comment, rates(ws.workspaceId, Owner.TYPE)[t.id].orEmpty(),
        )
    }

    @Transactional
    fun saveTypeProjection(ws: Ws, id: Long, req: AssetProjectionRequest): AssetProjection {
        ws.requireNotReader()
        typeRow(ws.workspaceId, id)
        checkValues(req)
        jdbc.sql(
            """update asset_type set growth_pessimistic = ?, yield_pessimistic = ?, growth_prudent = ?, growth_central = ?, growth_optimistic = ?, yield_prudent = ?, yield_central = ?,
                 yield_optimistic = ?, comment = ?, updated_at = now(), updated_by = ? where asset_type_id = ? and workspace_id = ?""",
        ).args(
            req.growth.pessimistic, req.yield.pessimistic, req.growth.prudent, req.growth.central, req.growth.optimistic, req.yield.prudent, req.yield.central, req.yield.optimistic,
            req.comment?.ifBlank { null }, ws.actor, id, ws.workspaceId,
        ).update()
        return typeProjection(ws, id)
    }

    @Transactional
    fun saveTypeRate(ws: Ws, id: Long, rateId: Long?, req: ProjectionRateRequest): AssetProjection {
        ws.requireNotReader()
        typeRow(ws.workspaceId, id)
        recomputeType(ws, id, saveRate(ws, Owner.TYPE, id, rateId, req))
        return typeProjection(ws, id)
    }

    @Transactional
    fun deleteTypeRate(ws: Ws, id: Long, rateId: Long) = recomputeType(ws, id, deleteRate(ws, Owner.TYPE, id, rateId))

    /**
     * Annualised price change of the asset over up to 30 years: from its price source when it has one
     * (Yahoo: the fund's whole life if younger), else from the prices stored in the application.
     */
    fun historicalReturn(ws: Ws, assetId: Long): HistoricalReturn {
        val asset = assets.get(ws.workspaceId, assetId)
        val today = history.today(ws.workspaceId)
        val from = today.minusYears(30)
        val connector = priceJob.connector(asset.priceSource)
        val (series, source) = if (connector != null && asset.priceKey != null) {
            runCatching { connector.fetchHistory(asset.priceKey, from, today).map { it.date to it.close } to connector.name }
                .getOrElse { throw BadRequestException("fetch_failed", "Price source error: ${it.message}") }
        } else {
            prices.series(assetId).filterKeys { !it.isBefore(from) }.toList() to "STORED"
        }
        return annualised(series.filter { it.second.signum() > 0 }.sortedBy { it.first }, source)
            ?: throw BadRequestException("history_too_short", "At least one year of prices is needed")
    }

    // ---------------------------------------------------------------- projection
    fun project(ws: Ws, scope: Scope, p: ProjectionParams): ProjectionResult {
        val years = p.years.coerceIn(1, MAX_YEARS)
        val today = history.today(ws.workspaceId)
        val currency = dashboards.currency(ws, scope)
        val lines = dashboards.positionLines(ws, scope)
        val byId = positions.visible(ws).associateBy { it.positionId }
        val held = if (p.realEstate) realEstate.holdings(ws.workspaceId) else RealEstateService.Holdings(emptyList(), emptyList())
        // A position recording a property is replaced by the property.
        val replaced = held.properties.mapNotNull { it.positionId }.toSet()
        val selected = lines.filter { it.positionId !in replaced }.mapNotNull { l -> byId[l.positionId]?.let { it to l } }
        val ids = selected.map { it.first.positionId }.toSet()
        val own = stored(ws.workspaceId)
        val assetRates = rates(ws.workspaceId)
        val typeRates = rates(ws.workspaceId, Owner.TYPE)
        val types = typeRows(ws.workspaceId)
        val typeOf = assets.list(ws.workspaceId).filter { it.assetTypeId != null }.associate { it.assetId to types[it.assetTypeId] }

        val inputs = selected.map { (pos, line) ->
            val d = ProjectionDefaults.of(pos.assetClassCode)
            val s = own[pos.assetId]
            val type = typeOf[pos.assetId]
            val kind = kindOf(pos.valuationMode)
            // On the same start date the position's rate wins over the asset's, and the asset's over its type's.
            val steps = if (kind == ProjectionKind.RATE) {
                (positions.rates(ws.workspaceId, pos.positionId).map { RateStep(it.effectiveDate, it.endDate, it.annualRate.toDouble()) } +
                    assetRates[pos.assetId].orEmpty().map { RateStep(it.effectiveDate, it.endDate, it.annualRate.toDouble()) } +
                    type?.let { typeRates[it.id] }.orEmpty().map { RateStep(it.effectiveDate, it.endDate, it.annualRate.toDouble()) })
            } else emptyList()
            // The value already includes the estimated interest: it is taken out of the capital, not added again.
            val accrued = if (kind == ProjectionKind.RATE) line.accruedInterestNet.toDouble() else 0.0
            ProjectedPosition(
                pos.positionId, pos.assetClassId.toString(), kind, line.value.toDouble() - accrued,
                accrued = accrued,
                steps = steps,
                growth = (s?.growth() ?: ScenarioValues.NONE).orElse(type?.values?.growth() ?: ScenarioValues.NONE).orElse(d.growth),
                yield = (s?.yield() ?: ScenarioValues.NONE).orElse(type?.values?.yield() ?: ScenarioValues.NONE).orElse(d.yield),
                chargesRate = pos.socialChargesRate.toDouble(),
                incomeDestinationId = pos.incomeDestinationPositionId?.takeIf { it in ids },
                feeRate = pos.feeRate.toDouble(),
            )
        }
        val (baseFlows, unmatched) = flows(ws, p, selected.map { it.first }, selected.associate { it.first.positionId to it.second.value }, today)
        val flows = planFlows(ws, p, baseFlows, selected.map { it.first }, selected.associate { it.first.positionId to it.second.value }, today, years) +
            realEstateFlows(held, ids, today, years)
        // Rents with no position to receive them are kept as cash, without interest.
        val withCash = if (flows.any { it.source == "RENT" && it.positionId == RENTAL_CASH_ID }) {
            inputs + ProjectedPosition(RENTAL_CASH_ID, RENTAL_CASH, ProjectionKind.RATE, 0.0)
        } else inputs
        fun engineFlows(f: List<ProjectedFlowLine>) =
            f.map {
                ProjectedFlow(it.positionId, it.fromPositionId, it.amount.toDouble(), it.months, it.next, it.until, it.paidIn, it.skipYears.toSet(), it.prorata)
            }
        val runs = Scenario.entries.associateWith { ProjectionEngine.run(today, years, it, withCash, engineFlows(flows)) }
        val lineValues = lines.associate { it.positionId to it.value }
        val valuations = held.properties.associate { it.id to realEstate.valuations(it, today, lineValues) }
        val realEstateClasses = selected.filter { it.first.assetClassCode == "REAL_ESTATE" }.map { it.first.assetClassId.toString() }.toSet()
        fun propertyValue(pr: RealEstateService.PropertyRow, d: LocalDate, sc: Scenario) =
            PropertyModel.valueOn(d, today, pr.acquisitionDate, valuations.getValue(pr.id), pr.effectiveGrowth.of(sc) ?: 0.0) * pr.share
        fun debtOn(d: LocalDate) = held.loans.sumOf { it.balanceOn(d).toDouble() * it.share }
        fun point(y: YearPoint, sc: Scenario): ProjectionPoint {
            val props = held.properties.sumOf { propertyValue(it, y.date, sc) }
            val byClass = y.byGroup.toMutableMap()
            if (held.properties.isNotEmpty()) byClass[PROPERTIES] = props
            val gross = y.total + props
            val re = props + realEstateClasses.sumOf { y.byGroup[it] ?: 0.0 }
            val debt = debtOn(y.date)
            return ProjectionPoint(
                y.date, money(gross), money(y.contributions), byClass.mapValues { (_, v) -> money(v) },
                money(re), money(debt), money(gross - debt), money(gross - re),
            )
        }
        val baseline = if (flows.any { it.source == "SIMULATION" }) {
            ProjectionEngine.run(today, years, Scenario.CENTRAL, withCash, engineFlows(flows.filter { it.source != "SIMULATION" })).map { point(it, Scenario.CENTRAL) }
        } else null
        val start0 = inputs.sumOf { it.value + it.accrued }
        val averageReturns = Scenario.entries.map { sc ->
            val end = ProjectionEngine.run(today, years, sc, inputs, emptyList()).last().total
            val rate = if (start0 > 0 && end > 0) (end / start0).pow(1.0 / years) - 1 else null
            ScenarioReturn(sc, sc.percentile, rate?.let { BigDecimal(it).setScale(6, RoundingMode.HALF_EVEN) })
        }
        val horizons = (listOf(5, 10, 15, 20, 25, 30, 40, 50).filter { it < years } + years).distinct()
        val points = runs.mapValues { (sc, pts) -> pts.map { point(it, sc) } }
        val horizonDates = horizons.map { today.plusYears(it.toLong()) }
        return ProjectionResult(
            asOf = today,
            currency = currency,
            years = years,
            horizons = horizons,
            startValue = points.getValue(Scenario.CENTRAL).first().total,
            scenarios = points.map { (s, pts) -> ScenarioResult(s, pts) },
            positions = selected.zip(inputs).map { (pl, input) ->
                val (pos, line) = pl
                val nowRate = if (input.kind == ProjectionKind.RATE) ProjectionEngine.rateOn(today, input.steps) else null
                PositionProjection(
                    pos.positionId, pos.accountName, pos.assetId, pos.assetName, pos.assetCode, pos.assetClassId, input.kind, line.value,
                    runs.mapValues { (_, pts) -> horizons.map { h -> money(pts[h].byPosition.getValue(pos.positionId)) } },
                    if (nowRate != null) ScenarioRates.of(ScenarioValues.same(nowRate)) else ScenarioRates.of(input.growth.resolved()),
                    ScenarioRates.of(input.yield.resolved()),
                    own.containsKey(pos.assetId) || assetRates.containsKey(pos.assetId) || typeOf[pos.assetId] != null,
                    typeOf[pos.assetId]?.name,
                    pos.feeRate,
                )
            }.sortedByDescending { it.value },
            flows = flows,
            otherCurrencies = dashboards.selected(ws, scope).map { it.currency }.filter { it != currency }.distinct().sorted(),
            baseline = baseline,
            unmatchedSimulations = unmatched,
            averageReturns = averageReturns,
            properties = held.properties.map { pr ->
                PropertyProjection(
                    pr.id, pr.name, pr.usage, pr.ownershipPct, money(propertyValue(pr, today, Scenario.CENTRAL)),
                    Scenario.entries.associateWith { sc -> horizonDates.map { money(propertyValue(pr, it, sc)) } },
                    ScenarioRates.of(pr.effectiveGrowth.resolved()), pr.rental()?.let { money(it.net * pr.share) },
                )
            },
            loans = held.loans.map { l ->
                val next = l.schedule.firstOrNull { it.date.isAfter(today) }
                LoanProjection(
                    l.id, l.name, l.kind, money(l.balanceOn(today).toDouble() * l.share), horizonDates.map { money(l.balanceOn(it).toDouble() * l.share) },
                    BigDecimal((next?.let { it.instalment + it.insurance } ?: BigDecimal.ZERO).toDouble() * l.share).setScale(2, RoundingMode.HALF_EVEN),
                    l.schedule.lastOrNull()?.date,
                )
            },
        )
    }

    /**
     * The DCA per year (split over the selected positions of the support by value, evenly when nothing is held) replaces the
     * recurring deposits and buys of those positions during its years; one-off events go into or out of their position, else
     * are spread pro rata over the wealth.
     */
    private fun planFlows(
        ws: Ws, p: ProjectionParams, base: List<ProjectedFlowLine>, selected: List<Position>, values: Map<Long, BigDecimal>, today: LocalDate, years: Int,
    ): List<ProjectedFlowLine> {
        if (!p.plan) return base
        val plan = planService.plan(ws.workspaceId)
        val end = today.plusYears(years.toLong())
        val assetOf = selected.associate { it.positionId to it.assetId }
        val dcaYears = plan.dcaYears.groupBy { it.assetId }.mapValues { (_, l) -> l.map { it.year }.toSet() }
        val out = base.map { f ->
            val skip = if (f.source == "RECURRING" && f.positionId != null && f.fromPositionId == null) dcaYears[assetOf[f.positionId]] else null
            if (skip.isNullOrEmpty()) f else f.copy(skipYears = skip.sorted())
        }.toMutableList()
        for (d in plan.dcaYears) {
            if (d.year < today.year || d.year > end.year || d.amount.signum() == 0) continue
            val targets = selected.filter { !it.closed && it.assetId == d.assetId }
            if (targets.isEmpty()) continue
            val months = monthsOf(d.frequency)
            var first = LocalDate.of(d.year, 1, minOf(today.dayOfMonth, 28))
            while (!first.isAfter(today)) first = first.plusMonths(months.toLong())
            val until = LocalDate.of(d.year, 12, 31)
            if (first.isAfter(until)) continue
            val perOccurrence = d.amount.toDouble()
            val weights = targets.map { (values[it.positionId]?.toDouble() ?: 0.0).coerceAtLeast(0.0) }
            val total = weights.sum()
            targets.forEachIndexed { k, t ->
                val share = if (total > 0) weights[k] / total else 1.0 / targets.size
                if (share > 0) {
                    out += ProjectedFlowLine(t.positionId, null, BigDecimal(perOccurrence * share).setScale(2, RoundingMode.HALF_EVEN), months, first, "DCA_YEAR", until, d.assetName)
                }
            }
        }
        val ids = selected.map { it.positionId }.toSet()
        for (e in plan.events) {
            if (!e.eventDate.isAfter(today) || e.eventDate.isAfter(end)) continue
            val pos = e.positionId?.takeIf { it in ids }
            out += when {
                pos == null -> ProjectedFlowLine(null, null, e.amount, 12, e.eventDate, "EVENT", e.eventDate, e.label, prorata = true)
                e.amount.signum() > 0 -> ProjectedFlowLine(pos, null, e.amount, 12, e.eventDate, "EVENT", e.eventDate, e.label)
                else -> ProjectedFlowLine(null, pos, e.amount.negate(), 12, e.eventDate, "EVENT", e.eventDate, e.label)
            }
        }
        return out
    }

    /**
     * Net rents of the rental properties, paid monthly into their income position (else kept as cash), indexed each year;
     * instalments, insurance and early repayments of the loans paid from a selected position (else from income, outside).
     */
    private fun realEstateFlows(held: RealEstateService.Holdings, ids: Set<Long>, today: LocalDate, years: Int): List<ProjectedFlowLine> {
        val out = mutableListOf<ProjectedFlowLine>()
        val end = today.plusYears(years.toLong())
        for (pr in held.properties) {
            if (pr.rental() == null) continue
            val dest = pr.incomePositionId?.takeIf { it in ids } ?: RENTAL_CASH_ID
            for (y in 0 until years) {
                val from = today.plusMonths(12L * y + 1)
                val until = today.plusMonths(12L * y + 12)
                var next = from
                while (pr.acquisitionDate != null && next.isBefore(pr.acquisitionDate) && !next.isAfter(until)) next = next.plusMonths(1)
                if (next.isAfter(until)) continue
                val monthly = pr.rental(y.toDouble())!!.net / 12 * pr.share
                if (monthly == 0.0) continue
                out += ProjectedFlowLine(dest, null, BigDecimal(monthly).setScale(2, RoundingMode.HALF_EVEN), 1, next, "RENT", until, pr.name)
            }
        }
        for (l in held.loans) {
            val from = l.paymentPositionId?.takeIf { it in ids } ?: continue
            // Consecutive months paying the same amount make one flow.
            val rows = l.schedule.filter { it.date.isAfter(today) && !it.date.isAfter(end) }
            var i = 0
            while (i < rows.size) {
                val cash = rows[i].cash
                var j = i
                while (j + 1 < rows.size && rows[j + 1].cash == cash && rows[j + 1].date == rows[j].date.plusMonths(1)) j++
                val amount = BigDecimal(cash.toDouble() * l.share).setScale(2, RoundingMode.HALF_EVEN)
                if (amount.signum() > 0) out += ProjectedFlowLine(null, from, amount, 1, rows[i].date, "LOAN", rows[j].date, l.name)
                i = j + 1
            }
        }
        return out
    }

    /**
     * Future flows: the active recurring templates of the selected positions (DCA plans, transfers), an optional
     * monthly amount, and the DCA simulations; with the indexes of the simulations that match no selected position.
     */
    private fun flows(ws: Ws, p: ProjectionParams, selected: List<Position>, values: Map<Long, BigDecimal>, today: LocalDate): Pair<List<ProjectedFlowLine>, List<Int>> {
        val ids = selected.map { it.positionId }.toSet()
        val out = mutableListOf<ProjectedFlowLine>()
        if (p.recurring) {
            for (t in recurring.list(ws).filter { it.active }) {
                val months = t.months
                val a = t.amount.abs()
                val flow = when (t.operationTypeCode) {
                    OpType.DEPOSIT, OpType.BUY -> ProjectedFlowLine(t.positionId, null, a, months, t.nextDate, "RECURRING", t.endDate)
                    OpType.WITHDRAWAL, OpType.SELL -> ProjectedFlowLine(null, t.positionId, a, months, t.nextDate, "RECURRING", t.endDate)
                    // Confirming a recurring transfer pays into the template's position, out of its destination.
                    OpType.TRANSFER -> ProjectedFlowLine(t.positionId, t.destinationPositionId, a, months, t.nextDate, "RECURRING", t.endDate)
                    // Interest and dividends come from the rates and yields; fees and taxes are left out.
                    else -> null
                } ?: continue
                if (flow.positionId in ids || flow.fromPositionId in ids) {
                    val next = rollForward(flow.next, months, today)
                    if (flow.until == null || !next.isAfter(flow.until)) out += flow.copy(next = next)
                }
            }
        }
        val monthly = p.monthlyAmount?.takeIf { it.signum() > 0 }
        if (monthly != null) {
            val target = p.monthlyPositionId ?: throw BadRequestException("position_required", "Choose where the monthly amount goes")
            if (target !in ids) throw BadRequestException("invalid_position", "This position is not in the selection")
            out += ProjectedFlowLine(target, null, monthly, 1, today.plusMonths(1), "MONTHLY")
        }
        val unmatched = mutableListOf<Int>()
        p.simulations.forEachIndexed { i, sim ->
            val targets = selected.filter { !it.closed && if (sim.target == "CLASS") it.assetClassId == sim.id else it.assetId == sim.id }
            if (targets.isEmpty()) { unmatched += i; return@forEachIndexed }
            val months = monthsOf(sim.frequency)
            val perOccurrence = sim.amount.toDouble()
            // Split by current value, evenly when nothing is held yet.
            val weights = targets.map { (values[it.positionId]?.toDouble() ?: 0.0).coerceAtLeast(0.0) }
            val total = weights.sum()
            targets.forEachIndexed { k, t ->
                val share = if (total > 0) weights[k] / total else 1.0 / targets.size
                if (share > 0) out += ProjectedFlowLine(t.positionId, null, BigDecimal(perOccurrence * share).setScale(2, RoundingMode.HALF_EVEN), months, today.plusMonths(1), "SIMULATION")
            }
        }
        return out to unmatched
    }

    /** An occurrence already due is counted from the next month. */
    private fun rollForward(next: LocalDate, months: Int, today: LocalDate): LocalDate {
        var d = next
        while (!d.isAfter(today)) d = d.plusMonths(months.toLong())
        return d
    }

    companion object {
        const val MAX_YEARS = 50
        /** byClass key of the properties. */
        const val PROPERTIES = "PROPERTIES"
        /** byClass key of the rents kept as cash. */
        const val RENTAL_CASH = "RENTAL_CASH"
        private const val RENTAL_CASH_ID = -1L

        fun money(d: Double): BigDecimal = BigDecimal(d).setScale(0, RoundingMode.HALF_EVEN)

        fun annualised(series: List<Pair<LocalDate, BigDecimal>>, source: String): HistoricalReturn? {
            if (series.size < 2) return null
            val (d0, p0) = series.first()
            val (d1, p1) = series.last()
            val years = ChronoUnit.DAYS.between(d0, d1) / 365.25
            if (years < 1) return null
            val r = (p1.toDouble() / p0.toDouble()).pow(1 / years) - 1
            return HistoricalReturn(d0, d1, BigDecimal(years).setScale(1, RoundingMode.HALF_EVEN), BigDecimal(r).setScale(6, RoundingMode.HALF_EVEN), source)
        }
    }
}
