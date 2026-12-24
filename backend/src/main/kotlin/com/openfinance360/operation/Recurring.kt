package com.openfinance360.operation

import com.openfinance360.account.PositionService
import com.openfinance360.asset.PriceService
import com.openfinance360.calc.OpType
import com.openfinance360.calc.ValuationMode
import com.openfinance360.common.ApiException
import com.openfinance360.common.BadRequestException
import com.openfinance360.common.NotFoundException
import com.openfinance360.common.args
import com.openfinance360.common.date
import com.openfinance360.common.dateOrNull
import com.openfinance360.common.longOrNull
import com.openfinance360.list.ListService
import com.openfinance360.security.PermissionService
import com.openfinance360.security.Ws
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.LocalDate
import java.util.TreeMap
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

data class RecurringTemplate(
    val recurringTemplateId: Long, val positionId: Long, val operationTypeId: Long, val operationTypeCode: String,
    val destinationPositionId: Long?, val amount: BigDecimal, val frequency: String, val nextDate: LocalDate,
    val comment: String?, val active: Boolean,
    /** Last date an occurrence may fall on (end of a DCA plan); null = no end. */
    val endDate: LocalDate? = null,
) {
    /** Months between two occurrences. */
    val months: Int get() = monthsOf(frequency)
}

/** Months between two occurrences of a frequency. */
fun monthsOf(frequency: String) = when (frequency) { "MONTHLY" -> 1; "SEMIANNUAL" -> 6; "YEARLY" -> 12; else -> 3 }

data class RecurringRequest(
    val positionId: Long, val operationTypeId: Long, val destinationPositionId: Long? = null, val amount: BigDecimal,
    val frequency: String = "QUARTERLY", val nextDate: LocalDate, val comment: String? = null, val active: Boolean = true,
    val endDate: LocalDate? = null,
)

/**
 * Confirmation of one occurrence: the user can adjust date and amount. On a market-priced position
 * (ETF, stock...) the units bought or sold are [quantity], else amount / [unitPrice], else amount / the
 * asset's last known price on that date.
 */
data class ConfirmRequest(
    /** The occurrence being confirmed (the template's next date as displayed): refused if it is already recorded. */
    val occurrence: LocalDate? = null,
    val operationDate: LocalDate? = null,
    val amount: BigDecimal? = null,
    val quantity: BigDecimal? = null,
    val unitPrice: BigDecimal? = null,
)

/** Recurring operation templates (e.g. quarterly SCPI rent): they pre-fill, the user confirms each occurrence. */
@Service
class RecurringService(
    private val jdbc: JdbcClient,
    private val permissions: PermissionService,
    private val lists: ListService,
    private val operations: OperationService,
    private val positions: PositionService,
    private val prices: PriceService,
) {
    private val frequencies = setOf("MONTHLY", "QUARTERLY", "SEMIANNUAL", "YEARLY")

    fun list(ws: Ws): List<RecurringTemplate> {
        val visible = permissions.visibleAccountIds(ws)
        return jdbc.sql(
            """select r.*, t.code as type_code, p.account_id from recurring_template r join list_value t on t.list_value_id = r.operation_type_id
               join position p on p.position_id = r.position_id where r.workspace_id = ? order by r.next_date""",
        ).param(ws.workspaceId).query { rs, _ ->
            rs.getLong("account_id") to RecurringTemplate(
                rs.getLong("recurring_template_id"), rs.getLong("position_id"), rs.getLong("operation_type_id"), rs.getString("type_code"),
                rs.longOrNull("destination_position_id"), rs.getBigDecimal("amount"), rs.getString("frequency"), rs.date("next_date"),
                rs.getString("comment"), rs.getBoolean("active"), rs.dateOrNull("end_date"),
            )
        }.list().filter { it.first in visible }.map { it.second }
    }

    fun due(ws: Ws, asOf: LocalDate): List<RecurringTemplate> = list(ws).filter { it.active && !it.nextDate.isAfter(asOf) }

    @Transactional
    fun save(ws: Ws, id: Long?, r: RecurringRequest): RecurringTemplate {
        permissions.requireWritePosition(ws, r.positionId)
        r.destinationPositionId?.let { permissions.requireWritePosition(ws, it) }
        lists.requireOf(ws.workspaceId, "OPERATION_TYPE", r.operationTypeId)
        if (r.frequency !in frequencies) throw BadRequestException("invalid_frequency", "Invalid frequency")
        if (r.endDate != null && r.endDate.isBefore(r.nextDate)) throw BadRequestException("invalid_dates", "End date before the next date")
        val newId = if (id == null) {
            jdbc.sql(
                """insert into recurring_template (workspace_id, position_id, operation_type_id, destination_position_id, amount, frequency, next_date, end_date, comment, active, created_by, updated_by)
                   values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) returning recurring_template_id""",
            ).args(ws.workspaceId, r.positionId, r.operationTypeId, r.destinationPositionId, r.amount, r.frequency, r.nextDate, r.endDate, r.comment, r.active, ws.actor, ws.actor)
                .query(Long::class.java).single()
        } else {
            get(ws, id)
            jdbc.sql(
                """update recurring_template set position_id = ?, operation_type_id = ?, destination_position_id = ?, amount = ?, frequency = ?, next_date = ?,
                   end_date = ?, comment = ?, active = ?, updated_at = now(), updated_by = ? where recurring_template_id = ? and workspace_id = ?""",
            ).args(r.positionId, r.operationTypeId, r.destinationPositionId, r.amount, r.frequency, r.nextDate, r.endDate, r.comment, r.active, ws.actor, id, ws.workspaceId).update()
            id
        }
        return get(ws, newId)
    }

    fun get(ws: Ws, id: Long) = list(ws).firstOrNull { it.recurringTemplateId == id } ?: throw NotFoundException("Template")

    fun delete(ws: Ws, id: Long) {
        permissions.requireWritePosition(ws, get(ws, id).positionId)
        jdbc.sql("delete from recurring_template where recurring_template_id = ? and workspace_id = ?").args(id, ws.workspaceId).update()
    }

    /** Records the occurrence and moves the template to its next date. */
    @Transactional
    fun confirm(ws: Ws, id: Long, c: ConfirmRequest): List<Operation> {
        // One confirmation at a time per template: a second click waits, then finds the occurrence recorded.
        jdbc.sql("select 1 from recurring_template where recurring_template_id = ? and workspace_id = ? for update").args(id, ws.workspaceId)
            .query(Int::class.java).optional()
        val t = get(ws, id)
        if (c.occurrence != null && c.occurrence != t.nextDate) {
            throw ApiException(HttpStatus.CONFLICT, "already_confirmed", "This occurrence is already recorded")
        }
        val date = c.operationDate ?: t.nextDate
        val amount = (c.amount ?: t.amount).abs()
        val ops = if (t.operationTypeCode == OpType.DIVIDEND && t.destinationPositionId != null) {
            operations.income(ws, IncomeRequest(t.positionId, t.destinationPositionId, date, null, amount, t.comment))
        } else {
            val sign = OpType.defaultSign(t.operationTypeCode).let { if (it == 0) t.amount.signum().coerceAtLeast(1) else it }
            val signed = amount.multiply(BigDecimal(sign))
            val quantity = units(ws, t, date, signed, c)
            operations.create(ws, OperationRequest(t.positionId, date, null, t.operationTypeId, signed, quantity = quantity, comment = t.comment,
                counterpartPositionId = t.destinationPositionId.takeIf { t.operationTypeCode == OpType.TRANSFER }))
        }
        val next = t.nextDate.plusMonths(t.months.toLong())
        // A plan past its end date stops.
        val active = t.endDate == null || !next.isAfter(t.endDate)
        jdbc.sql("update recurring_template set next_date = ?, active = ?, updated_at = now(), updated_by = ? where recurring_template_id = ?")
            .args(next, active, ws.actor, id).update()
        return ops
    }

    /**
     * Signed units for a flow on a market-priced position, null otherwise. Without units the position's
     * quantity does not grow and the money paid in shows as a loss.
     */
    private fun units(ws: Ws, t: RecurringTemplate, date: LocalDate, signedAmount: BigDecimal, c: ConfirmRequest): BigDecimal? {
        if (t.operationTypeCode !in OpType.FLOW) return null
        val pos = positions.find(ws.workspaceId, t.positionId)
        if (pos.valuationMode != ValuationMode.MARKET_PRICE) return null
        val magnitude = c.quantity?.abs()?.takeIf { it.signum() != 0 } ?: run {
            val price = c.unitPrice?.takeIf { it.signum() > 0 }
                ?: TreeMap(prices.series(pos.assetId)).floorEntry(date)?.value?.takeIf { it.signum() > 0 }
                ?: throw BadRequestException("price_required", "No known price for this asset on that date: enter the quantity or the unit price")
            signedAmount.abs().divide(price, MathContext.DECIMAL64).setScale(QUANTITY_SCALE, RoundingMode.HALF_EVEN)
        }
        return if (signedAmount.signum() < 0) magnitude.negate() else magnitude
    }

    private companion object {
        /** operation.quantity is numeric(24,8). */
        const val QUANTITY_SCALE = 8
    }
}
