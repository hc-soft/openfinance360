package com.openfinance360.projection

import com.openfinance360.account.PositionService
import com.openfinance360.common.BadRequestException
import com.openfinance360.common.NotFoundException
import com.openfinance360.common.args
import com.openfinance360.common.date
import com.openfinance360.common.dateOrNull
import com.openfinance360.common.decimalOrNull
import com.openfinance360.common.longOrNull
import com.openfinance360.dashboard.DashboardService
import com.openfinance360.history.HistoryService
import com.openfinance360.security.Ws
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.math.BigDecimal
import java.math.RoundingMode
import java.sql.ResultSet
import java.time.LocalDate

// ------------------------------------------------------------------ API shapes

data class PropertyValue(val propertyValueId: Long, val valueDate: LocalDate, val value: BigDecimal, val comment: String?)
data class PropertyValueRequest(val valueDate: LocalDate, val value: BigDecimal, val comment: String? = null)

/** Yearly rental figures for the whole property, today. */
data class RentalFigures(
    val grossRent: BigDecimal, val vacancy: BigDecimal, val management: BigDecimal, val charges: BigDecimal, val netIncome: BigDecimal,
    /** Gross rent / current value. */
    val grossYield: BigDecimal?,
    /** Net income (after vacancy, management and charges, before income tax) / current value. */
    val netYield: BigDecimal?,
    /** Net income / (acquisition price + fees). */
    val netYieldOnCost: BigDecimal?,
    /** Net income minus the instalments and insurance of the loans of the property, over the next 12 months. */
    val cashFlow: BigDecimal?,
)

data class Property(
    val propertyId: Long,
    val name: String,
    val usage: PropertyUsage,
    val ownershipPct: BigDecimal,
    val positionId: Long?,
    val acquisitionDate: LocalDate?,
    val acquisitionPrice: BigDecimal?,
    val acquisitionFees: BigDecimal?,
    /** Yearly change of the value per scenario (null = default of the real estate class). */
    val growth: ScenarioRates,
    val defaultGrowth: ScenarioRates,
    val monthlyRent: BigDecimal?,
    val rentGrowth: BigDecimal?,
    val vacancyPct: BigDecimal?,
    val managementPct: BigDecimal?,
    val propertyTax: BigDecimal?,
    val condoFees: BigDecimal?,
    val insurance: BigDecimal?,
    val otherCharges: BigDecimal?,
    val incomePositionId: Long?,
    val comment: String?,
    val values: List<PropertyValue>,
    /** Whole property, today: the latest valuation, else the acquisition price, else the linked position's value. */
    val currentValue: BigDecimal?,
    val currentValueDate: LocalDate?,
    /** Share held of [currentValue]. */
    val heldValue: BigDecimal?,
    /** Capital still due today on the loans of the property (share borne). */
    val loanBalance: BigDecimal,
    val rental: RentalFigures?,
)

data class PropertyRequest(
    @field:NotBlank val name: String,
    val usage: PropertyUsage,
    val ownershipPct: BigDecimal = BigDecimal(100),
    val positionId: Long? = null,
    val acquisitionDate: LocalDate? = null,
    val acquisitionPrice: BigDecimal? = null,
    val acquisitionFees: BigDecimal? = null,
    val growth: ScenarioRates = ScenarioRates.NONE,
    val monthlyRent: BigDecimal? = null,
    val rentGrowth: BigDecimal? = null,
    val vacancyPct: BigDecimal? = null,
    val managementPct: BigDecimal? = null,
    val propertyTax: BigDecimal? = null,
    val condoFees: BigDecimal? = null,
    val insurance: BigDecimal? = null,
    val otherCharges: BigDecimal? = null,
    val incomePositionId: Long? = null,
    val comment: String? = null,
)

data class LoanPrepayment(val loanPrepaymentId: Long, val prepaymentDate: LocalDate, val amount: BigDecimal, val mode: PrepaymentMode, val fees: BigDecimal, val comment: String?)
data class LoanPrepaymentRequest(val prepaymentDate: LocalDate, val amount: BigDecimal, val mode: PrepaymentMode = PrepaymentMode.REDUCE_DURATION, val fees: BigDecimal = BigDecimal.ZERO, val comment: String? = null)

data class LoanChange(
    val loanChangeId: Long, val changeDate: LocalDate, val annualRate: BigDecimal?, val effect: LoanChangeEffect, val durationMonths: Int?,
    val instalment: BigDecimal?, val insuranceMonthly: BigDecimal?, val fees: BigDecimal, val comment: String?,
)
data class LoanChangeRequest(
    val changeDate: LocalDate, val annualRate: BigDecimal? = null, val effect: LoanChangeEffect = LoanChangeEffect.KEEP_END_DATE,
    val durationMonths: Int? = null, val instalment: BigDecimal? = null, val insuranceMonthly: BigDecimal? = null,
    val fees: BigDecimal = BigDecimal.ZERO, val comment: String? = null,
)

data class Loan(
    val loanId: Long,
    val name: String,
    val kind: LoanKind,
    val propertyId: Long?,
    val principal: BigDecimal,
    val annualRate: BigDecimal,
    val durationMonths: Int,
    val startDate: LocalDate,
    val insuranceMonthly: BigDecimal,
    val ownershipPct: BigDecimal,
    val paymentPositionId: Long?,
    val comment: String?,
    val prepayments: List<LoanPrepayment>,
    /** Dated changes of rate, duration, instalment or insurance. */
    val changes: List<LoanChange>,
    /** Instalment without insurance, at the start. */
    val instalment: BigDecimal,
    /** Instalment due now (after early repayments and changes). */
    val currentInstalment: BigDecimal,
    /** Rate and monthly insurance in force now (after changes). */
    val currentRate: BigDecimal,
    val currentInsurance: BigDecimal,
    /** Date of the last instalment, early repayments included. */
    val endDate: LocalDate,
    /** Capital still due today, for the whole loan. */
    val balance: BigDecimal,
    val totalInterest: BigDecimal,
    val totalInsurance: BigDecimal,
    /** Total cost: interest + insurance + early repayment fees. */
    val totalCost: BigDecimal,
    /** Present with GET /loans/{id}. */
    val schedule: List<ScheduleRow>? = null,
)

data class LoanRequest(
    @field:NotBlank val name: String,
    val kind: LoanKind,
    val propertyId: Long? = null,
    val principal: BigDecimal,
    val annualRate: BigDecimal,
    val durationMonths: Int,
    val startDate: LocalDate,
    val insuranceMonthly: BigDecimal = BigDecimal.ZERO,
    val ownershipPct: BigDecimal = BigDecimal(100),
    val paymentPositionId: Long? = null,
    val comment: String? = null,
)

// ------------------------------------------------------------------ service

@Service
class RealEstateService(
    private val jdbc: JdbcClient,
    private val positions: PositionService,
    private val dashboards: DashboardService,
    private val history: HistoryService,
) {
    private val hundred = BigDecimal(100)

    private fun growthOf(rs: ResultSet) =
        ScenarioRates(rs.getBigDecimal("growth_pessimistic"), rs.getBigDecimal("growth_prudent"), rs.getBigDecimal("growth_central"), rs.getBigDecimal("growth_optimistic"))

    /** Stored rows, without computed figures. */
    internal data class PropertyRow(
        val id: Long, val name: String, val usage: PropertyUsage, val ownershipPct: BigDecimal, val positionId: Long?,
        val acquisitionDate: LocalDate?, val acquisitionPrice: BigDecimal?, val acquisitionFees: BigDecimal?, val growth: ScenarioRates,
        val monthlyRent: BigDecimal?, val rentGrowth: BigDecimal?, val vacancyPct: BigDecimal?, val managementPct: BigDecimal?,
        val propertyTax: BigDecimal?, val condoFees: BigDecimal?, val insurance: BigDecimal?, val otherCharges: BigDecimal?,
        val incomePositionId: Long?, val comment: String?, val values: List<PropertyValue>,
    ) {
        val share get() = ownershipPct.toDouble() / 100
        val yearlyCharges get() = listOfNotNull(propertyTax, condoFees, insurance, otherCharges).sumOf { it.toDouble() }
        val effectiveGrowth get() = growth.toValues().orElse(ProjectionDefaults.of("REAL_ESTATE").growth)
        fun rental(yearsFromNow: Double = 0.0) = if (usage != PropertyUsage.RENTAL || monthlyRent == null) null else PropertyModel.rental(
            monthlyRent.toDouble(), vacancyPct?.toDouble() ?: 0.0, managementPct?.toDouble() ?: 0.0, yearlyCharges, rentGrowth?.toDouble() ?: 0.0, yearsFromNow,
        )
    }

    internal data class LoanRow(
        val id: Long, val name: String, val kind: LoanKind, val propertyId: Long?, val principal: BigDecimal, val annualRate: BigDecimal,
        val months: Int, val start: LocalDate, val insuranceMonthly: BigDecimal, val ownershipPct: BigDecimal, val paymentPositionId: Long?,
        val comment: String?, val prepayments: List<LoanPrepayment>, val changes: List<LoanChange> = emptyList(),
    ) {
        val share get() = ownershipPct.toDouble() / 100
        fun computeSchedule(strict: Boolean): List<ScheduleRow> = LoanSchedule.schedule(
            principal, annualRate, months, start, insuranceMonthly, prepayments.map { Prepayment(it.prepaymentDate, it.amount, it.mode, it.fees) },
            changes.map { LoanTermsChange(it.changeDate, it.annualRate, it.effect, it.durationMonths, it.instalment, it.insuranceMonthly, it.fees) }, strict,
        )
        val schedule: List<ScheduleRow> by lazy { computeSchedule(false) }
        fun balanceOn(d: LocalDate) = LoanSchedule.balanceOn(d, start, principal, schedule)
    }

    internal fun propertyRows(workspaceId: Long): List<PropertyRow> {
        val values = jdbc.sql("select * from property_value where workspace_id = ? order by value_date").param(workspaceId).query { rs, _ ->
            rs.getLong("property_id") to PropertyValue(rs.getLong("property_value_id"), rs.date("value_date"), rs.getBigDecimal("value"), rs.getString("comment"))
        }.list().groupBy({ it.first }, { it.second })
        return jdbc.sql("select * from property where workspace_id = ? order by name").param(workspaceId).query { rs, _ ->
            val id = rs.getLong("property_id")
            PropertyRow(
                id, rs.getString("name"), PropertyUsage.valueOf(rs.getString("usage")), rs.getBigDecimal("ownership_pct"), rs.longOrNull("position_id"),
                rs.dateOrNull("acquisition_date"), rs.decimalOrNull("acquisition_price"), rs.decimalOrNull("acquisition_fees"), growthOf(rs),
                rs.decimalOrNull("monthly_rent"), rs.decimalOrNull("rent_growth"), rs.decimalOrNull("vacancy_pct"), rs.decimalOrNull("management_pct"),
                rs.decimalOrNull("property_tax"), rs.decimalOrNull("condo_fees"), rs.decimalOrNull("insurance"), rs.decimalOrNull("other_charges"),
                rs.longOrNull("income_position_id"), rs.getString("comment"), values[id].orEmpty(),
            )
        }.list()
    }

    internal fun loanRows(workspaceId: Long): List<LoanRow> {
        val pre = jdbc.sql("select * from loan_prepayment where workspace_id = ? order by prepayment_date").param(workspaceId).query { rs, _ ->
            rs.getLong("loan_id") to LoanPrepayment(
                rs.getLong("loan_prepayment_id"), rs.date("prepayment_date"), rs.getBigDecimal("amount"), PrepaymentMode.valueOf(rs.getString("mode")),
                rs.getBigDecimal("fees"), rs.getString("comment"),
            )
        }.list().groupBy({ it.first }, { it.second })
        val changes = jdbc.sql("select * from loan_change where workspace_id = ? order by change_date").param(workspaceId).query { rs, _ ->
            rs.getLong("loan_id") to LoanChange(
                rs.getLong("loan_change_id"), rs.date("change_date"), rs.decimalOrNull("annual_rate"), LoanChangeEffect.valueOf(rs.getString("effect")),
                rs.getInt("duration_months").takeUnless { rs.wasNull() }, rs.decimalOrNull("instalment"), rs.decimalOrNull("insurance_monthly"),
                rs.getBigDecimal("fees"), rs.getString("comment"),
            )
        }.list().groupBy({ it.first }, { it.second })
        return jdbc.sql("select * from loan where workspace_id = ? order by start_date, name").param(workspaceId).query { rs, _ ->
            val id = rs.getLong("loan_id")
            LoanRow(
                id, rs.getString("name"), LoanKind.valueOf(rs.getString("kind")), rs.longOrNull("property_id"), rs.getBigDecimal("principal"),
                rs.getBigDecimal("annual_rate"), rs.getInt("duration_months"), rs.date("start_date"), rs.getBigDecimal("insurance_monthly"),
                rs.getBigDecimal("ownership_pct"), rs.longOrNull("payment_position_id"), rs.getString("comment"), pre[id].orEmpty(), changes[id].orEmpty(),
            )
        }.list()
    }

    /** Valuations used for the projection: those entered, else the acquisition price, else the linked position's value today. */
    internal fun valuations(p: PropertyRow, today: LocalDate, positionValues: Map<Long, BigDecimal>): List<Valuation> {
        if (p.values.isNotEmpty()) return p.values.map { Valuation(it.valueDate, it.value.toDouble()) }
        if (p.acquisitionPrice != null) return listOf(Valuation(p.acquisitionDate ?: today, p.acquisitionPrice.toDouble()))
        val v = p.positionId?.let { positionValues[it] } ?: return emptyList()
        return listOf(Valuation(today, v.toDouble()))
    }

    private fun positionValues(ws: Ws): Map<Long, BigDecimal> =
        dashboards.positionLines(ws, com.openfinance360.dashboard.Scope()).associate { it.positionId to it.value }

    private fun ratio(a: Double, b: Double?) = if (b == null || b <= 0) null else BigDecimal(a / b).setScale(6, RoundingMode.HALF_EVEN)
    private fun money(d: Double) = BigDecimal(d).setScale(2, RoundingMode.HALF_EVEN)

    private fun toProperty(p: PropertyRow, today: LocalDate, loans: List<LoanRow>, positionValues: Map<Long, BigDecimal>): Property {
        val vals = valuations(p, today, positionValues)
        val current = vals.filter { !it.date.isAfter(today) }.maxByOrNull { it.date }
        val own = loans.filter { it.propertyId == p.id }
        val loanBalance = own.sumOf { it.balanceOn(today).toDouble() * it.share }
        val rental = p.rental()?.let { r ->
            val cost = p.acquisitionPrice?.let { it.toDouble() + (p.acquisitionFees?.toDouble() ?: 0.0) }
            val until = today.plusYears(1)
            val loanCash = own.sumOf { l -> l.schedule.filter { it.date.isAfter(today) && !it.date.isAfter(until) }.sumOf { (it.instalment + it.insurance).toDouble() } * l.share / p.share }
            RentalFigures(
                money(r.grossRent), money(r.vacancy), money(r.management), money(r.charges), money(r.net),
                ratio(r.grossRent, current?.value), ratio(r.net, current?.value), ratio(r.net, cost),
                if (own.isEmpty()) null else money(r.net - loanCash),
            )
        }
        return Property(
            p.id, p.name, p.usage, p.ownershipPct, p.positionId, p.acquisitionDate, p.acquisitionPrice, p.acquisitionFees, p.growth,
            ScenarioRates.of(ProjectionDefaults.of("REAL_ESTATE").growth.resolved()), p.monthlyRent, p.rentGrowth, p.vacancyPct, p.managementPct,
            p.propertyTax, p.condoFees, p.insurance, p.otherCharges, p.incomePositionId, p.comment, p.values,
            current?.let { money(it.value) }, current?.date, current?.let { money(it.value * p.share) }, money(loanBalance), rental,
        )
    }

    private fun toLoan(l: LoanRow, today: LocalDate, withSchedule: Boolean): Loan {
        val s = l.schedule
        val first = LoanSchedule.instalment(l.principal, l.annualRate, l.months)
        val currentRow = s.firstOrNull { it.date.isAfter(today) } ?: s.lastOrNull()
        val current = currentRow?.instalment ?: first
        val interest = s.sumOf { it.interest }
        val insurance = s.sumOf { it.insurance }
        return Loan(
            l.id, l.name, l.kind, l.propertyId, l.principal, l.annualRate, l.months, l.start, l.insuranceMonthly, l.ownershipPct, l.paymentPositionId,
            l.comment, l.prepayments, l.changes, first, current, currentRow?.rate ?: l.annualRate, currentRow?.insurance ?: l.insuranceMonthly, s.lastOrNull()?.date ?: l.start.plusMonths(l.months.toLong()), l.balanceOn(today),
            interest, insurance, interest + insurance + s.sumOf { it.fees }, if (withSchedule) s else null,
        )
    }

    fun properties(ws: Ws): List<Property> {
        val today = history.today(ws.workspaceId)
        val loans = loanRows(ws.workspaceId)
        val values = positionValues(ws)
        return propertyRows(ws.workspaceId).map { toProperty(it, today, loans, values) }
    }

    fun property(ws: Ws, id: Long): Property = properties(ws).firstOrNull { it.propertyId == id } ?: throw NotFoundException("Property")

    fun loans(ws: Ws): List<Loan> {
        val today = history.today(ws.workspaceId)
        return loanRows(ws.workspaceId).map { toLoan(it, today, false) }
    }

    fun loan(ws: Ws, id: Long): Loan {
        val row = loanRows(ws.workspaceId).firstOrNull { it.id == id } ?: throw NotFoundException("Loan")
        return toLoan(row, history.today(ws.workspaceId), true)
    }

    // ---------------------------------------------------------------- writes
    private fun checkPosition(ws: Ws, id: Long?) { if (id != null) positions.find(ws.workspaceId, id) }

    private fun checkPct(v: BigDecimal?, field: String, max: BigDecimal = hundred) {
        if (v != null && (v.signum() < 0 || v > max)) throw BadRequestException("invalid_$field", "$field must be between 0 and $max")
    }

    private fun checkAmount(v: BigDecimal?, field: String) {
        if (v != null && v.signum() < 0) throw BadRequestException("invalid_$field", "$field cannot be negative")
    }

    private fun duplicate(e: Exception): Nothing = throw BadRequestException("duplicate_name", "This name is already used").also { it.initCause(e) }

    @Transactional
    fun saveProperty(ws: Ws, id: Long?, req: PropertyRequest): Property {
        ws.requireNotReader()
        if (req.ownershipPct.signum() <= 0 || req.ownershipPct > hundred) throw BadRequestException("invalid_ownership", "Share held must be between 0 and 100 %")
        listOf(req.vacancyPct to "vacancyPct", req.managementPct to "managementPct").forEach { (v, f) -> checkPct(v, f) }
        listOf(
            req.acquisitionPrice to "acquisitionPrice", req.acquisitionFees to "acquisitionFees", req.monthlyRent to "monthlyRent",
            req.propertyTax to "propertyTax", req.condoFees to "condoFees", req.insurance to "insurance", req.otherCharges to "otherCharges",
        ).forEach { (v, f) -> checkAmount(v, f) }
        req.growth.all().forEach { if (it != null && (it < BigDecimal("-0.9") || it > BigDecimal.ONE)) throw BadRequestException("invalid_rate", "Rates must be between -90 % and 100 %") }
        checkPosition(ws, req.positionId)
        checkPosition(ws, req.incomePositionId)
        val rental = req.usage == PropertyUsage.RENTAL
        fun r(v: Any?) = if (rental) v else null
        val values = arrayOf<Any?>(
            req.name.trim(), req.usage.name, req.ownershipPct, req.positionId, req.acquisitionDate, req.acquisitionPrice, req.acquisitionFees,
            req.growth.pessimistic, req.growth.prudent, req.growth.central, req.growth.optimistic,
            r(req.monthlyRent), r(req.rentGrowth), r(req.vacancyPct), r(req.managementPct), r(req.propertyTax), r(req.condoFees), r(req.insurance),
            r(req.otherCharges), r(req.incomePositionId), req.comment?.ifBlank { null }, ws.actor,
        )
        val cols = "name, usage, ownership_pct, position_id, acquisition_date, acquisition_price, acquisition_fees, growth_pessimistic, growth_prudent, " +
            "growth_central, growth_optimistic, monthly_rent, rent_growth, vacancy_pct, management_pct, property_tax, condo_fees, insurance, " +
            "other_charges, income_position_id, comment"
        val newId = try {
            if (id == null) {
                jdbc.sql("insert into property (workspace_id, $cols, created_by, updated_by) values (?, ${List(21) { "?" }.joinToString()}, ?, ?) returning property_id")
                    .args(ws.workspaceId, *values, ws.actor).query(Long::class.java).single()
            } else {
                val set = cols.split(", ").joinToString { "$it = ?" }
                val n = jdbc.sql("update property set $set, updated_by = ?, updated_at = now() where property_id = ? and workspace_id = ?")
                    .args(*values, id, ws.workspaceId).update()
                if (n == 0) throw NotFoundException("Property")
                id
            }
        } catch (e: org.springframework.dao.DuplicateKeyException) { duplicate(e) }
        return property(ws, newId)
    }

    @Transactional
    fun deleteProperty(ws: Ws, id: Long) {
        ws.requireNotReader()
        if (jdbc.sql("delete from property where property_id = ? and workspace_id = ?").args(id, ws.workspaceId).update() == 0) throw NotFoundException("Property")
    }

    private fun requireProperty(ws: Ws, id: Long) {
        jdbc.sql("select 1 from property where property_id = ? and workspace_id = ?").args(id, ws.workspaceId).query(Int::class.java).optional()
            .orElseThrow { NotFoundException("Property") }
    }

    @Transactional
    fun saveValue(ws: Ws, propertyId: Long, valueId: Long?, req: PropertyValueRequest): Property {
        ws.requireNotReader()
        requireProperty(ws, propertyId)
        checkAmount(req.value, "value")
        try {
            if (valueId == null) {
                jdbc.sql("insert into property_value (workspace_id, property_id, value_date, value, comment, created_by, updated_by) values (?, ?, ?, ?, ?, ?, ?)")
                    .args(ws.workspaceId, propertyId, req.valueDate, req.value, req.comment?.ifBlank { null }, ws.actor, ws.actor).update()
            } else {
                val n = jdbc.sql(
                    "update property_value set value_date = ?, value = ?, comment = ?, updated_at = now(), updated_by = ? where property_value_id = ? and property_id = ? and workspace_id = ?",
                ).args(req.valueDate, req.value, req.comment?.ifBlank { null }, ws.actor, valueId, propertyId, ws.workspaceId).update()
                if (n == 0) throw NotFoundException("Value")
            }
        } catch (e: org.springframework.dao.DuplicateKeyException) {
            throw BadRequestException("duplicate_value", "A value already exists on that date").also { it.initCause(e) }
        }
        return property(ws, propertyId)
    }

    @Transactional
    fun deleteValue(ws: Ws, propertyId: Long, valueId: Long) {
        ws.requireNotReader()
        val n = jdbc.sql("delete from property_value where property_value_id = ? and property_id = ? and workspace_id = ?").args(valueId, propertyId, ws.workspaceId).update()
        if (n == 0) throw NotFoundException("Value")
    }

    @Transactional
    fun saveLoan(ws: Ws, id: Long?, req: LoanRequest): Loan {
        ws.requireNotReader()
        if (req.principal.signum() <= 0) throw BadRequestException("invalid_principal", "The amount borrowed must be positive")
        if (req.annualRate.signum() < 0 || req.annualRate >= BigDecimal.ONE) throw BadRequestException("invalid_rate", "The rate must be between 0 and 100 %")
        if (req.durationMonths !in 1..600) throw BadRequestException("invalid_duration", "The duration must be between 1 and 600 months")
        if (req.ownershipPct.signum() <= 0 || req.ownershipPct > hundred) throw BadRequestException("invalid_ownership", "Share borne must be between 0 and 100 %")
        checkAmount(req.insuranceMonthly, "insuranceMonthly")
        req.propertyId?.let { requireProperty(ws, it) }
        checkPosition(ws, req.paymentPositionId)
        val values = arrayOf<Any?>(
            req.name.trim(), req.kind.name, req.propertyId, req.principal, req.annualRate, req.durationMonths, req.startDate, req.insuranceMonthly,
            req.ownershipPct, req.paymentPositionId, req.comment?.ifBlank { null }, ws.actor,
        )
        val cols = "name, kind, property_id, principal, annual_rate, duration_months, start_date, insurance_monthly, ownership_pct, payment_position_id, comment"
        val newId = try {
            if (id == null) {
                jdbc.sql("insert into loan (workspace_id, $cols, created_by, updated_by) values (?, ${List(11) { "?" }.joinToString()}, ?, ?) returning loan_id")
                    .args(ws.workspaceId, *values, ws.actor).query(Long::class.java).single()
            } else {
                val set = cols.split(", ").joinToString { "$it = ?" }
                val n = jdbc.sql("update loan set $set, updated_by = ?, updated_at = now() where loan_id = ? and workspace_id = ?").args(*values, id, ws.workspaceId).update()
                if (n == 0) throw NotFoundException("Loan")
                id
            }
        } catch (e: org.springframework.dao.DuplicateKeyException) { duplicate(e) }
        checkSchedule(ws, newId)
        return loan(ws, newId)
    }

    /** Rejects (and so rolls back) what would make a dated change impossible: a duration over 600 months, an instalment below the interest. */
    private fun checkSchedule(ws: Ws, loanId: Long, changeDate: LocalDate? = null) {
        val l = loanRows(ws.workspaceId).firstOrNull { it.id == loanId } ?: throw NotFoundException("Loan")
        val rows = try { l.computeSchedule(strict = true) } catch (e: LoanChangeException) { throw BadRequestException(e.code, e.message ?: e.code).also { it.initCause(e) } }
        val end = rows.lastOrNull()?.date
        if (changeDate != null && end != null && changeDate.isAfter(end)) throw BadRequestException("invalid_date", "The loan is repaid on $end, before the change")
    }

    @Transactional
    fun saveChange(ws: Ws, loanId: Long, changeId: Long?, req: LoanChangeRequest): Loan {
        ws.requireNotReader()
        val l = loanRows(ws.workspaceId).firstOrNull { it.id == loanId } ?: throw NotFoundException("Loan")
        if (!req.changeDate.isAfter(l.start)) throw BadRequestException("invalid_date", "A change comes after the start of the loan")
        req.annualRate?.let { if (it.signum() < 0 || it >= BigDecimal.ONE) throw BadRequestException("invalid_rate", "The rate must be between 0 and 100 %") }
        req.insuranceMonthly?.let { checkAmount(it, "insuranceMonthly") }
        checkAmount(req.fees, "fees")
        val duration = if (req.effect == LoanChangeEffect.SET_DURATION) {
            req.durationMonths?.takeIf { it in 1..LoanSchedule.MAX_MONTHS } ?: throw BadRequestException("invalid_duration", "The duration must be between 1 and 600 months")
        } else null
        val instalment = if (req.effect == LoanChangeEffect.SET_INSTALMENT) {
            req.instalment?.takeIf { it.signum() > 0 } ?: throw BadRequestException("invalid_instalment", "The instalment must be positive")
        } else null
        if (req.annualRate == null && req.insuranceMonthly == null && req.effect in setOf(LoanChangeEffect.KEEP_END_DATE, LoanChangeEffect.KEEP_INSTALMENT)) {
            throw BadRequestException("empty_change", "Give a new rate, duration, instalment or insurance")
        }
        val args = arrayOf<Any?>(req.changeDate, req.annualRate, req.effect.name, duration, instalment, req.insuranceMonthly, req.fees, req.comment?.ifBlank { null })
        try {
            if (changeId == null) {
                jdbc.sql(
                    "insert into loan_change (workspace_id, loan_id, change_date, annual_rate, effect, duration_months, instalment, insurance_monthly, fees, comment, created_by, updated_by) " +
                        "values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                ).args(ws.workspaceId, loanId, *args, ws.actor, ws.actor).update()
            } else {
                val n = jdbc.sql(
                    "update loan_change set change_date = ?, annual_rate = ?, effect = ?, duration_months = ?, instalment = ?, insurance_monthly = ?, fees = ?, comment = ?, " +
                        "updated_at = now(), updated_by = ? where loan_change_id = ? and loan_id = ? and workspace_id = ?",
                ).args(*args, ws.actor, changeId, loanId, ws.workspaceId).update()
                if (n == 0) throw NotFoundException("Change")
            }
        } catch (e: org.springframework.dao.DuplicateKeyException) {
            throw BadRequestException("duplicate_change", "A change already exists on that date").also { it.initCause(e) }
        }
        checkSchedule(ws, loanId, req.changeDate)
        return loan(ws, loanId)
    }

    @Transactional
    fun deleteChange(ws: Ws, loanId: Long, changeId: Long) {
        ws.requireNotReader()
        val n = jdbc.sql("delete from loan_change where loan_change_id = ? and loan_id = ? and workspace_id = ?").args(changeId, loanId, ws.workspaceId).update()
        if (n == 0) throw NotFoundException("Change")
    }

    @Transactional
    fun deleteLoan(ws: Ws, id: Long) {
        ws.requireNotReader()
        if (jdbc.sql("delete from loan where loan_id = ? and workspace_id = ?").args(id, ws.workspaceId).update() == 0) throw NotFoundException("Loan")
    }

    @Transactional
    fun savePrepayment(ws: Ws, loanId: Long, prepaymentId: Long?, req: LoanPrepaymentRequest): Loan {
        ws.requireNotReader()
        val l = loanRows(ws.workspaceId).firstOrNull { it.id == loanId } ?: throw NotFoundException("Loan")
        if (req.amount.signum() <= 0) throw BadRequestException("invalid_amount", "The amount must be positive")
        checkAmount(req.fees, "fees")
        if (!req.prepaymentDate.isAfter(l.start)) throw BadRequestException("invalid_date", "An early repayment comes after the start of the loan")
        try {
            if (prepaymentId == null) {
                jdbc.sql("insert into loan_prepayment (workspace_id, loan_id, prepayment_date, amount, mode, fees, comment, created_by, updated_by) values (?, ?, ?, ?, ?, ?, ?, ?, ?)")
                    .args(ws.workspaceId, loanId, req.prepaymentDate, req.amount, req.mode.name, req.fees, req.comment?.ifBlank { null }, ws.actor, ws.actor).update()
            } else {
                val n = jdbc.sql(
                    "update loan_prepayment set prepayment_date = ?, amount = ?, mode = ?, fees = ?, comment = ?, updated_at = now(), updated_by = ? where loan_prepayment_id = ? and loan_id = ? and workspace_id = ?",
                ).args(req.prepaymentDate, req.amount, req.mode.name, req.fees, req.comment?.ifBlank { null }, ws.actor, prepaymentId, loanId, ws.workspaceId).update()
                if (n == 0) throw NotFoundException("Early repayment")
            }
        } catch (e: org.springframework.dao.DuplicateKeyException) {
            throw BadRequestException("duplicate_prepayment", "An early repayment already exists on that date").also { it.initCause(e) }
        }
        return loan(ws, loanId)
    }

    @Transactional
    fun deletePrepayment(ws: Ws, loanId: Long, prepaymentId: Long) {
        ws.requireNotReader()
        val n = jdbc.sql("delete from loan_prepayment where loan_prepayment_id = ? and loan_id = ? and workspace_id = ?").args(prepaymentId, loanId, ws.workspaceId).update()
        if (n == 0) throw NotFoundException("Early repayment")
    }

    // ---------------------------------------------------------------- projection inputs

    /** Properties and loans as the projection uses them. */
    internal data class Holdings(val properties: List<PropertyRow>, val loans: List<LoanRow>)

    internal fun holdings(workspaceId: Long) = Holdings(propertyRows(workspaceId), loanRows(workspaceId))
}

// ------------------------------------------------------------------ controller

@RestController
class RealEstateController(private val service: RealEstateService) {
    @GetMapping("/api/v1/properties")
    fun properties(ws: Ws) = service.properties(ws)

    @GetMapping("/api/v1/properties/{id}")
    fun property(ws: Ws, @PathVariable id: Long) = service.property(ws, id)

    @PostMapping("/api/v1/properties")
    @ResponseStatus(HttpStatus.CREATED)
    fun createProperty(ws: Ws, @Valid @RequestBody req: PropertyRequest) = service.saveProperty(ws, null, req)

    @PutMapping("/api/v1/properties/{id}")
    fun updateProperty(ws: Ws, @PathVariable id: Long, @Valid @RequestBody req: PropertyRequest) = service.saveProperty(ws, id, req)

    @DeleteMapping("/api/v1/properties/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteProperty(ws: Ws, @PathVariable id: Long) = service.deleteProperty(ws, id)

    @PostMapping("/api/v1/properties/{id}/values")
    @ResponseStatus(HttpStatus.CREATED)
    fun addValue(ws: Ws, @PathVariable id: Long, @RequestBody req: PropertyValueRequest) = service.saveValue(ws, id, null, req)

    @PutMapping("/api/v1/properties/{id}/values/{valueId}")
    fun updateValue(ws: Ws, @PathVariable id: Long, @PathVariable valueId: Long, @RequestBody req: PropertyValueRequest) = service.saveValue(ws, id, valueId, req)

    @DeleteMapping("/api/v1/properties/{id}/values/{valueId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteValue(ws: Ws, @PathVariable id: Long, @PathVariable valueId: Long) = service.deleteValue(ws, id, valueId)

    @GetMapping("/api/v1/loans")
    fun loans(ws: Ws) = service.loans(ws)

    @GetMapping("/api/v1/loans/{id}")
    fun loan(ws: Ws, @PathVariable id: Long) = service.loan(ws, id)

    @PostMapping("/api/v1/loans")
    @ResponseStatus(HttpStatus.CREATED)
    fun createLoan(ws: Ws, @Valid @RequestBody req: LoanRequest) = service.saveLoan(ws, null, req)

    @PutMapping("/api/v1/loans/{id}")
    fun updateLoan(ws: Ws, @PathVariable id: Long, @Valid @RequestBody req: LoanRequest) = service.saveLoan(ws, id, req)

    @DeleteMapping("/api/v1/loans/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteLoan(ws: Ws, @PathVariable id: Long) = service.deleteLoan(ws, id)

    @PostMapping("/api/v1/loans/{id}/prepayments")
    @ResponseStatus(HttpStatus.CREATED)
    fun addPrepayment(ws: Ws, @PathVariable id: Long, @RequestBody req: LoanPrepaymentRequest) = service.savePrepayment(ws, id, null, req)

    @PutMapping("/api/v1/loans/{id}/prepayments/{prepaymentId}")
    fun updatePrepayment(ws: Ws, @PathVariable id: Long, @PathVariable prepaymentId: Long, @RequestBody req: LoanPrepaymentRequest) =
        service.savePrepayment(ws, id, prepaymentId, req)

    @DeleteMapping("/api/v1/loans/{id}/prepayments/{prepaymentId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deletePrepayment(ws: Ws, @PathVariable id: Long, @PathVariable prepaymentId: Long) = service.deletePrepayment(ws, id, prepaymentId)

    @PostMapping("/api/v1/loans/{id}/changes")
    @ResponseStatus(HttpStatus.CREATED)
    fun addChange(ws: Ws, @PathVariable id: Long, @RequestBody req: LoanChangeRequest) = service.saveChange(ws, id, null, req)

    @PutMapping("/api/v1/loans/{id}/changes/{changeId}")
    fun updateChange(ws: Ws, @PathVariable id: Long, @PathVariable changeId: Long, @RequestBody req: LoanChangeRequest) = service.saveChange(ws, id, changeId, req)

    @DeleteMapping("/api/v1/loans/{id}/changes/{changeId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteChange(ws: Ws, @PathVariable id: Long, @PathVariable changeId: Long) = service.deleteChange(ws, id, changeId)
}
