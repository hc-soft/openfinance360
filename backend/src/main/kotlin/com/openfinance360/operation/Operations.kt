package com.openfinance360.operation

import com.openfinance360.account.PositionService
import com.openfinance360.calc.OpType
import com.openfinance360.calc.ValuationMode
import com.openfinance360.category.OperationCategoryService
import com.openfinance360.common.BadRequestException
import com.openfinance360.common.NotFoundException
import com.openfinance360.common.args
import com.openfinance360.common.date
import com.openfinance360.common.longOrNull
import com.openfinance360.history.RecomputeQueue
import com.openfinance360.list.ListService
import com.openfinance360.security.PermissionService
import com.openfinance360.security.Ws
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.math.MathContext
import java.sql.ResultSet
import java.time.LocalDate
import java.util.UUID

data class Operation(
    val operationId: Long,
    val positionId: Long,
    val accountId: Long,
    val accountName: String,
    val assetCode: String,
    val operationDate: LocalDate,
    val valueDate: LocalDate,
    val operationTypeId: Long,
    val operationTypeCode: String,
    val amount: BigDecimal,
    val quantity: BigDecimal?,
    val unitPrice: BigDecimal?,
    val fees: BigDecimal?,
    val transferId: UUID?,
    val comment: String?,
    val source: String,
    val sourceFile: String?,
    /** Category lines (budget); empty when the operation is not categorised. Their amounts add up to [amount]. */
    val splits: List<OperationSplit> = emptyList(),
    /** Balance of the position after this operation (balance positions, in lists only): statements reset it. */
    val balance: BigDecimal? = null,
    /** Who is paid or pays, on accounts that have payees (see [OperationService.labels]). */
    val payee: String? = null,
)

data class OperationSplit(val categoryId: Long?, val amount: BigDecimal, val memo: String?)

/** A category line. With a single line, the amount may be left out: it is the operation's. */
data class SplitRequest(val categoryId: Long? = null, val amount: BigDecimal? = null, val memo: String? = null)

data class OperationRequest(
    val positionId: Long,
    val operationDate: LocalDate,
    val valueDate: LocalDate? = null,
    val operationTypeId: Long,
    /** Signed amount (+ in, − out). The UI sends a positive amount with the In / Out toggle applied. */
    val amount: BigDecimal? = null,
    val quantity: BigDecimal? = null,
    val unitPrice: BigDecimal? = null,
    val fees: BigDecimal? = null,
    val comment: String? = null,
    /** For BUY / SELL / TRANSFER: the linked position (cash position, other side of a transfer). */
    val counterpartPositionId: Long? = null,
    /**
     * Category lines, on accounts whose type allows categories. Null on an update keeps the current
     * lines (a single line follows the new amount); an empty list removes them.
     */
    val splits: List<SplitRequest>? = null,
    /** On accounts without payees (life insurance and other wrappers), it goes at the start of the comment. */
    val payee: String? = null,
)

/** Several operations recorded together, e.g. a contract fee spread over the holdings of an account. */
data class BatchRequest(val operations: List<OperationRequest>)

data class TransferRequest(
    val fromPositionId: Long,
    val toPositionId: Long,
    val operationDate: LocalDate,
    val valueDate: LocalDate? = null,
    /** Positive amount leaving the source. */
    val amount: BigDecimal,
    val fees: BigDecimal? = null,
    val fromQuantity: BigDecimal? = null,
    val toQuantity: BigDecimal? = null,
    val comment: String? = null,
)

data class IncomeRequest(
    val sourcePositionId: Long,
    val destinationPositionId: Long? = null,
    val operationDate: LocalDate,
    val valueDate: LocalDate? = null,
    val amount: BigDecimal,
    val comment: String? = null,
)

data class OperationFilter(
    val accountId: Long? = null,
    val positionId: Long? = null,
    val operationTypeId: Long? = null,
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    val limit: Int = 1000,
    /** Operations with a line in this category or one of its subcategories. */
    val categoryId: Long? = null,
)

/** "payee · comment", as one text; null when both are empty. */
fun joinLabel(payee: String?, comment: String?): String? = listOfNotNull(payee, comment).joinToString(" · ").ifBlank { null }

@Service
class OperationService(
    private val jdbc: JdbcClient,
    private val permissions: PermissionService,
    private val positions: PositionService,
    private val lists: ListService,
    private val queue: RecomputeQueue,
    private val categories: OperationCategoryService,
) {
    private val mc = MathContext.DECIMAL64
    private val select = """
        select o.*, p.account_id, ac.name as account_name, a.code as asset_code, t.code as type_code
        from operation o join position p on p.position_id = o.position_id join account ac on ac.account_id = p.account_id
        join asset a on a.asset_id = p.asset_id join list_value t on t.list_value_id = o.operation_type_id"""

    private fun map(rs: ResultSet, @Suppress("UNUSED_PARAMETER") n: Int) = Operation(
        rs.getLong("operation_id"), rs.getLong("position_id"), rs.getLong("account_id"), rs.getString("account_name"), rs.getString("asset_code"),
        rs.date("operation_date"), rs.date("value_date"), rs.getLong("operation_type_id"), rs.getString("type_code"),
        rs.getBigDecimal("amount"), rs.getBigDecimal("quantity"), rs.getBigDecimal("unit_price"), rs.getBigDecimal("fees"),
        rs.getObject("transfer_id") as UUID?, rs.getString("comment"), rs.getString("source"), rs.getString("source_file"),
        payee = rs.getString("payee"),
    )

    /** Internal (calculations): all operations of a position. */
    fun ofPosition(workspaceId: Long, positionId: Long): List<Operation> =
        jdbc.sql("$select where o.workspace_id = ? and o.position_id = ? order by o.operation_date, o.operation_id")
            .args(workspaceId, positionId).query(::map).list()

    fun list(ws: Ws, f: OperationFilter): List<Operation> {
        val visible = permissions.visibleAccountIds(ws)
        if (visible.isEmpty()) return emptyList()
        return jdbc.sql(
            """$select where o.workspace_id = ? and p.account_id = any(?)
               and (?::bigint is null or p.account_id = ?) and (?::bigint is null or o.position_id = ?)
               and (?::bigint is null or o.operation_type_id = ?)
               and (?::date is null or o.operation_date >= ?) and (?::date is null or o.operation_date <= ?)
               and (?::bigint is null or exists (select 1 from operation_split s join category c on c.category_id = s.category_id
                    where s.operation_id = o.operation_id and (c.category_id = ? or c.parent_id = ?)))
               order by o.operation_date desc, o.operation_id desc limit ?""",
        ).args(
            ws.workspaceId, visible.toTypedArray(), f.accountId, f.accountId, f.positionId, f.positionId,
            f.operationTypeId, f.operationTypeId, f.from, f.from, f.to, f.to, f.categoryId, f.categoryId, f.categoryId, f.limit.coerceIn(1, 10000),
        ).query(::map).list().let { withBalances(ws.workspaceId, it) }.withSplits()
    }

    /** Adds their category lines to the operations, in one query. */
    private fun List<Operation>.withSplits(): List<Operation> {
        if (isEmpty()) return this
        val lines = jdbc.sql(
            "select operation_id, category_id, amount, memo from operation_split where operation_id = any(?) order by operation_id, line_no, operation_split_id",
        ).param(map { it.operationId }.toTypedArray()).query { rs, _ ->
            rs.getLong("operation_id") to OperationSplit(rs.longOrNull("category_id"), rs.getBigDecimal("amount"), rs.getString("memo"))
        }.list().groupBy({ it.first }, { it.second })
        return map { op -> lines[op.operationId]?.let { op.copy(splits = it) } ?: op }
    }

    /**
     * Checks category lines against the operation amount and replaces the operation's lines.
     * Lines must add up to the amount (to the cent); a line may be negative (a refund in a purchase).
     */
    private fun saveSplits(ws: Ws, operationId: Long, positionId: Long, amount: BigDecimal, splits: List<SplitRequest>) {
        jdbc.sql("delete from operation_split where operation_id = ? and workspace_id = ?").args(operationId, ws.workspaceId).update()
        if (splits.isEmpty()) return
        if (!positions.find(ws.workspaceId, positionId).categoriesEnabled) {
            throw BadRequestException("categories_not_allowed", "Operations of this account type are not categorised")
        }
        val lines = if (splits.size == 1 && splits[0].amount == null) listOf(splits[0].copy(amount = amount)) else splits
        if (lines.any { it.amount == null }) throw BadRequestException("split_amount_required", "Enter the amount of each category line")
        categories.requireAll(ws.workspaceId, lines.mapNotNull { it.categoryId })
        val total = lines.fold(BigDecimal.ZERO) { a, l -> a + l.amount!! }
        if (total.setScale(2, java.math.RoundingMode.HALF_EVEN).compareTo(amount.setScale(2, java.math.RoundingMode.HALF_EVEN)) != 0) {
            throw BadRequestException("split_total", "The category lines add up to ${total.toPlainString()} instead of ${amount.toPlainString()}")
        }
        lines.forEachIndexed { i, l ->
            jdbc.sql(
                """insert into operation_split (workspace_id, operation_id, category_id, amount, memo, line_no, created_by, updated_by)
                   values (?, ?, ?, ?, ?, ?, ?, ?)""",
            ).args(ws.workspaceId, operationId, l.categoryId, l.amount, l.memo?.ifBlank { null }, i, ws.actor, ws.actor).update()
        }
    }

    /**
     * Adds the running balance to the operations of balance positions (current accounts, savings accounts),
     * computed over all the position's operations in the calculation's order: by date, statements last in a day.
     */
    private fun withBalances(workspaceId: Long, ops: List<Operation>): List<Operation> {
        val balanced = ops.map { it.positionId }.distinct().filter { id ->
            runCatching { positions.find(workspaceId, id).valuationMode == ValuationMode.BALANCE }.getOrDefault(false)
        }
        if (balanced.isEmpty()) return ops
        val after = HashMap<Long, BigDecimal>()
        for (id in balanced) {
            var balance = BigDecimal.ZERO
            for (o in ofPosition(workspaceId, id).sortedWith(compareBy({ it.operationDate }, { it.operationTypeCode == OpType.VALUATION }))) {
                balance = if (o.operationTypeCode == OpType.VALUATION) o.amount else balance + o.amount
                after[o.operationId] = balance
            }
        }
        return ops.map { o -> after[o.operationId]?.let { o.copy(balance = it) } ?: o }
    }

    fun get(ws: Ws, id: Long): Operation {
        val op = jdbc.sql("$select where o.workspace_id = ? and o.operation_id = ?").args(ws.workspaceId, id).query(::map).optional()
            .orElseThrow { NotFoundException("Operation") }
        permissions.requireRead(ws, op.accountId)
        return listOf(op).withSplits().first()
    }

    private fun linked(ws: Ws, transferId: UUID): List<Operation> =
        jdbc.sql("$select where o.workspace_id = ? and o.transfer_id = ? order by o.operation_id").args(ws.workspaceId, transferId).query(::map).list().withSplits()

    /** Completes amount / quantity / unit price: two of them give the third. */
    fun complete(amount: BigDecimal?, quantity: BigDecimal?, unitPrice: BigDecimal?): Triple<BigDecimal, BigDecimal?, BigDecimal?> = when {
        amount != null && quantity != null && quantity.signum() != 0 ->
            Triple(amount, quantity, unitPrice ?: amount.abs().divide(quantity.abs(), mc))
        amount != null -> Triple(amount, quantity, unitPrice)
        quantity != null && unitPrice != null -> Triple(quantity.multiply(unitPrice, mc).setScale(4, java.math.RoundingMode.HALF_EVEN), quantity, unitPrice)
        else -> throw BadRequestException("amount_required", "Enter an amount, or a quantity and a unit price")
    }

    /** Accounts that categorise their operations also have payees; investment wrappers have neither. */
    private fun hasPayees(ws: Ws, positionId: Long) = positions.find(ws.workspaceId, positionId).categoriesEnabled

    /** Payee and comment to store on a position: without payees on its account, "payee · comment" is the comment. */
    private fun labels(ws: Ws, positionId: Long, payee: String?, comment: String?): Pair<String?, String?> {
        val p = payee?.trim()?.ifEmpty { null } ?: return null to comment
        return if (hasPayees(ws, positionId)) p to comment else null to joinLabel(p, comment)
    }

    private fun insert(
        ws: Ws, positionId: Long, date: LocalDate, valueDate: LocalDate, typeId: Long, amount: BigDecimal, quantity: BigDecimal?,
        unitPrice: BigDecimal?, fees: BigDecimal?, transferId: UUID?, comment: String?, source: String = "MANUAL", sourceFile: String? = null,
        payee: String? = null,
    ): Long {
        val (storedPayee, storedComment) = labels(ws, positionId, payee, comment)
        val id = jdbc.sql(
            """insert into operation (workspace_id, position_id, operation_date, value_date, operation_type_id, amount, quantity, unit_price, fees,
               transfer_id, payee, comment, source, source_file, created_by, updated_by) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) returning operation_id""",
        ).args(ws.workspaceId, positionId, date, valueDate, typeId, amount, quantity, unitPrice, fees, transferId, storedPayee, storedComment, source, sourceFile, ws.actor, ws.actor)
            .query(Long::class.java).single()
        queue.enqueuePosition(ws.workspaceId, positionId, minOf(date, valueDate))
        return id
    }

    private fun validateType(ws: Ws, positionId: Long, typeId: Long, req: OperationRequest): String {
        val code = lists.requireOf(ws.workspaceId, "OPERATION_TYPE", typeId)
        val pos = positions.find(ws.workspaceId, positionId)
        if (code == OpType.VALUATION && pos.valuationMode != ValuationMode.BALANCE) {
            throw BadRequestException("valuation_on_market", "Statements apply to balance positions; market positions use prices")
        }
        if (code == OpType.ADJUSTMENT && req.comment.isNullOrBlank()) throw BadRequestException("comment_required", "A manual adjustment needs a comment")
        return code
    }

    @Transactional
    fun create(ws: Ws, req: OperationRequest, source: String = "MANUAL", sourceFile: String? = null): List<Operation> {
        permissions.requireWritePosition(ws, req.positionId)
        val code = validateType(ws, req.positionId, req.operationTypeId, req)
        val (amount, quantity, unitPrice) = complete(req.amount, req.quantity, req.unitPrice)
        val valueDate = req.valueDate ?: req.operationDate
        val cp = req.counterpartPositionId
        val transferId = if (cp != null) {
            if (code !in setOf(OpType.BUY, OpType.SELL, OpType.TRANSFER)) throw BadRequestException("no_counterpart", "Only buys, sells and transfers are linked")
            if (cp == req.positionId) throw BadRequestException("same_position", "Choose another position")
            permissions.requireWritePosition(ws, cp)
            UUID.randomUUID()
        } else null
        val ids = mutableListOf(insert(ws, req.positionId, req.operationDate, valueDate, req.operationTypeId, amount, quantity, unitPrice, req.fees, transferId, req.comment, source, sourceFile, req.payee))
        req.splits?.let { saveSplits(ws, ids.first(), req.positionId, amount, it) }
        if (cp != null) ids += insert(ws, cp, req.operationDate, valueDate, req.operationTypeId, amount.negate(), null, null, null, transferId, req.comment, source, sourceFile, req.payee)
        return ids.map { get(ws, it) }
    }

    /** Records independent operations all at once: if one is refused, none is recorded. */
    @Transactional
    fun createAll(ws: Ws, req: BatchRequest): List<Operation> {
        if (req.operations.size !in 1..100) throw BadRequestException("invalid_batch", "Record between 1 and 100 operations at once")
        return req.operations.flatMap { create(ws, it) }
    }

    /** Transfer between two positions of the workspace: two operations sharing a transfer id; fees reduce what arrives. */
    @Transactional
    fun transfer(ws: Ws, req: TransferRequest): List<Operation> {
        if (req.fromPositionId == req.toPositionId) throw BadRequestException("same_position", "Choose two different positions")
        if (req.amount.signum() <= 0) throw BadRequestException("invalid_amount", "The amount must be positive")
        permissions.requireWritePosition(ws, req.fromPositionId)
        permissions.requireWritePosition(ws, req.toPositionId)
        val type = lists.idOf(ws.workspaceId, "OPERATION_TYPE", OpType.TRANSFER)
        val id = UUID.randomUUID()
        val vd = req.valueDate ?: req.operationDate
        val fees = req.fees?.takeIf { it.signum() > 0 }
        val received = req.amount - (fees ?: BigDecimal.ZERO)
        val out = insert(ws, req.fromPositionId, req.operationDate, vd, type, req.amount.negate(), req.fromQuantity?.abs()?.negate(),
            req.fromQuantity?.let { req.amount.divide(it.abs(), mc) }, fees, id, req.comment)
        val inn = insert(ws, req.toPositionId, req.operationDate, vd, type, received, req.toQuantity?.abs(),
            req.toQuantity?.let { received.divide(it.abs(), mc) }, null, id, req.comment)
        if (fees != null) {
            // Fees are a cost of the source: they leave the workspace.
            val feeType = lists.idOf(ws.workspaceId, "OPERATION_TYPE", OpType.FEE)
            insert(ws, req.fromPositionId, req.operationDate, vd, feeType, BigDecimal.ZERO, null, null, fees, id, "Transfer fees")
        }
        return listOf(get(ws, out), get(ws, inn))
    }

    /**
     * Income paid to another position (e.g. SCPI rent credited to a euro fund): a Dividend on the source
     * (counts in its gain) and a linked Transfer of the same amount to the destination.
     */
    @Transactional
    fun income(ws: Ws, req: IncomeRequest): List<Operation> {
        if (req.amount.signum() <= 0) throw BadRequestException("invalid_amount", "The amount must be positive")
        permissions.requireWritePosition(ws, req.sourcePositionId)
        val dest = req.destinationPositionId ?: positions.find(ws.workspaceId, req.sourcePositionId).incomeDestinationPositionId
            ?: throw BadRequestException("destination_required", "Choose the position that receives the income")
        if (dest == req.sourcePositionId) throw BadRequestException("same_position", "Choose another position")
        permissions.requireWritePosition(ws, dest)
        val vd = req.valueDate ?: req.operationDate
        val id = UUID.randomUUID()
        val dividend = lists.idOf(ws.workspaceId, "OPERATION_TYPE", OpType.DIVIDEND)
        val transfer = lists.idOf(ws.workspaceId, "OPERATION_TYPE", OpType.TRANSFER)
        val ids = listOf(
            insert(ws, req.sourcePositionId, req.operationDate, vd, dividend, req.amount, null, null, null, id, req.comment),
            insert(ws, req.sourcePositionId, req.operationDate, vd, transfer, req.amount.negate(), null, null, null, id, req.comment),
            insert(ws, dest, req.operationDate, vd, transfer, req.amount, null, null, null, id, req.comment),
        )
        return ids.map { get(ws, it) }
    }

    /** Edits an operation; the other side of a transfer follows (dates, amount, payee, comment). */
    @Transactional
    fun update(ws: Ws, id: Long, req: OperationRequest): List<Operation> {
        val before = get(ws, id)
        permissions.requireWrite(ws, before.accountId)
        if (req.positionId != before.positionId) permissions.requireWritePosition(ws, req.positionId)
        validateType(ws, req.positionId, req.operationTypeId, req)
        val (amount, quantity, unitPrice) = complete(req.amount, req.quantity, req.unitPrice)
        val vd = req.valueDate ?: req.operationDate
        val (payee, comment) = labels(ws, req.positionId, req.payee, req.comment)
        jdbc.sql(
            """update operation set position_id = ?, operation_date = ?, value_date = ?, operation_type_id = ?, amount = ?, quantity = ?,
               unit_price = ?, fees = ?, payee = ?, comment = ?, updated_at = now(), updated_by = ? where operation_id = ? and workspace_id = ?""",
        ).args(req.positionId, req.operationDate, vd, req.operationTypeId, amount, quantity, unitPrice, req.fees, payee, comment, ws.actor, id, ws.workspaceId).update()
        when {
            req.splits != null -> saveSplits(ws, id, req.positionId, amount, req.splits)
            // Moved to an account whose operations are not categorised: the lines go.
            !positions.find(ws.workspaceId, req.positionId).categoriesEnabled -> saveSplits(ws, id, req.positionId, amount, emptyList())
            // Lines kept: one line follows the new amount, several must still add up to it.
            before.splits.size == 1 -> saveSplits(ws, id, req.positionId, amount, listOf(SplitRequest(before.splits[0].categoryId, null, before.splits[0].memo)))
            before.splits.isNotEmpty() -> saveSplits(ws, id, req.positionId, amount, before.splits.map { SplitRequest(it.categoryId, it.amount, it.memo) })
        }
        queue.enqueuePosition(ws.workspaceId, before.positionId, minOf(before.operationDate, before.valueDate, req.operationDate, vd))
        queue.enqueuePosition(ws.workspaceId, req.positionId, minOf(before.operationDate, before.valueDate, req.operationDate, vd))
        val tid = before.transferId ?: return listOf(get(ws, id))
        val magnitude = amount.abs()
        val group = linked(ws, tid)
        val transferFees = group.filter { it.amount.signum() == 0 }.mapNotNull { it.fees }.fold(BigDecimal.ZERO, BigDecimal::add)
        for (other in group.filter { it.operationId != id }) {
            permissions.requireWrite(ws, other.accountId)
            // Each linked line keeps its direction and follows the new amount; the received side of a
            // transfer with fees receives the amount net of fees.
            val newAmount = when {
                other.amount.signum() == 0 -> other.amount
                other.amount.signum() > 0 && other.operationTypeCode == OpType.TRANSFER && amount.signum() < 0 -> magnitude - transferFees
                other.amount.signum() < 0 && other.operationTypeCode == OpType.TRANSFER && amount.signum() > 0 && before.operationTypeCode == OpType.TRANSFER -> (magnitude + transferFees).negate()
                else -> magnitude.multiply(BigDecimal(other.amount.signum()))
            }
            // An edit from an account without payees leaves the payee of the other side alone.
            val (otherPayee, otherComment) =
                if (hasPayees(ws, req.positionId)) labels(ws, other.positionId, req.payee, req.comment) else other.payee to req.comment
            jdbc.sql(
                """update operation set operation_date = ?, value_date = ?, amount = ?, payee = ?, comment = ?, updated_at = now(), updated_by = ?
                   where operation_id = ?""",
            ).args(req.operationDate, vd, newAmount, otherPayee, otherComment, ws.actor, other.operationId).update()
            queue.enqueuePosition(ws.workspaceId, other.positionId, minOf(before.operationDate, before.valueDate, req.operationDate, vd))
        }
        return linked(ws, tid)
    }

    /**
     * Gives category lines to an operation that has none (filling categories from a file imported
     * again). Returns false, changing nothing, when it already has lines, its account type is not
     * categorised, or the lines do not add up to its amount.
     */
    @Transactional
    fun categoriseIfEmpty(ws: Ws, id: Long, splits: List<SplitRequest>): Boolean {
        val op = get(ws, id)
        permissions.requireWrite(ws, op.accountId)
        if (op.splits.isNotEmpty() || splits.isEmpty() || !positions.find(ws.workspaceId, op.positionId).categoriesEnabled) return false
        return try {
            saveSplits(ws, id, op.positionId, op.amount, splits)
            true
        } catch (e: BadRequestException) {
            if (e.code == "split_total") false else throw e
        }
    }

    /** Deletes an operation and every operation linked to it. */
    @Transactional
    fun delete(ws: Ws, id: Long) {
        val op = get(ws, id)
        val all = op.transferId?.let { linked(ws, it) } ?: listOf(op)
        all.forEach { permissions.requireWrite(ws, it.accountId) }
        for (o in all) {
            jdbc.sql("delete from operation where operation_id = ?").param(o.operationId).update()
            queue.enqueuePosition(ws.workspaceId, o.positionId, minOf(o.operationDate, o.valueDate))
        }
    }
}
