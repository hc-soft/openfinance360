package com.openfinance360.card

import com.openfinance360.account.Account
import com.openfinance360.account.AccountRequest
import com.openfinance360.account.AccountService
import com.openfinance360.account.Position
import com.openfinance360.account.PositionRequest
import com.openfinance360.account.PositionService
import com.openfinance360.asset.AssetRequest
import com.openfinance360.banksync.BankSyncService
import com.openfinance360.calc.OpType
import com.openfinance360.calc.ValuationMode
import com.openfinance360.common.BadRequestException
import com.openfinance360.common.args
import com.openfinance360.history.HistoryService
import com.openfinance360.history.RecomputeQueue
import com.openfinance360.list.ListService
import com.openfinance360.operation.Operation
import com.openfinance360.operation.OperationService
import com.openfinance360.operation.TransferRequest
import com.openfinance360.security.Access
import com.openfinance360.security.PermissionService
import com.openfinance360.security.Ws
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

data class CardStatement(
    val cutoff: LocalDate, val debitDate: LocalDate, val total: BigDecimal, val remaining: BigDecimal,
    /** Its period is over: the amount no longer moves. */
    val closed: Boolean,
    /** The line of the current account that already paid it, not linked to the card yet. */
    val bankOperationId: Long?,
)

data class CardOverview(
    val accountId: Long, val name: String, val currency: String,
    val settlementAccountId: Long?, val settlementAccountName: String?,
    /** What the current account has still to pay, all periods together. */
    val toDebit: BigDecimal,
    val nextDebitDate: LocalDate?, val nextDebitAmount: BigDecimal?,
    /** Newest first: the unpaid ones and the last [CardService.HISTORY] periods. */
    val statements: List<CardStatement>,
)

/** The statement closed on [cutoff], and the date the current account paid it (default: its debit date). */
data class CardDebitRequest(val cutoff: LocalDate, val date: LocalDate? = null)

/** Deferred debit cards: one account per card, paid once a month by a current account. */
@Service
class CardService(
    private val jdbc: JdbcClient,
    private val accounts: AccountService,
    private val positions: PositionService,
    private val operations: OperationService,
    private val permissions: PermissionService,
    private val lists: ListService,
    private val history: HistoryService,
    private val queue: RecomputeQueue,
) {
    /** A card holds one balance line, created with it: the user never has to add it. */
    @Transactional
    fun create(ws: Ws, req: AccountRequest): Account {
        val account = accounts.create(ws, req)
        if (account.accountTypeCode != CARD) return account
        val asset = AssetRequest(
            name = account.name.take(200), code = BankSyncService.assetCode(account.name),
            assetClassId = lists.idOf(ws.workspaceId, "ASSET_CLASS", "CASH"), currency = account.currency,
        )
        positions.create(ws, account.accountId, PositionRequest(newAsset = asset))
        return account
    }

    private fun requireCard(ws: Ws, id: Long): Account =
        accounts.get(ws, id).also { if (it.accountTypeCode != CARD) throw BadRequestException("not_a_card", "Not a deferred debit card") }

    fun overview(ws: Ws, cardId: Long) = overview(ws, requireCard(ws, cardId))

    /** The cards paid by an account, among those the caller can see. */
    fun cardsOf(ws: Ws, accountId: Long): List<CardOverview> {
        permissions.requireRead(ws, accountId)
        return accounts.list(ws).filter { it.accountTypeCode == CARD && it.settlementAccountId == accountId && !it.closed }.map { overview(ws, it) }
    }

    private fun overview(ws: Ws, card: Account): CardOverview {
        val today = history.today(ws.workspaceId)
        val lines = positions.byAccount(ws, card.accountId).flatMap { operations.ofPosition(ws.workspaceId, it.positionId) }
            .filter { it.operationTypeCode != OpType.VALUATION }
            .map { CardLine(it.operationDate, it.amount, it.operationTypeCode == OpType.TRANSFER) }
        val statements = CardStatements.of(lines, card.cardCutoffDay ?: LAST_DAY, card.cardDebitDay ?: LAST_DAY)
        val settlement = card.settlementAccountId?.takeIf { permissions.accountAccess(ws, it) != Access.NONE }?.let { accounts.get(ws, it) }
        val bankLines = settlement?.let { s -> currentPosition(ws, s.accountId)?.let { unlinkedDebits(ws, it.positionId) } }.orEmpty().toMutableList()
        val all = statements.map { s ->
            val closed = s.cutoff < today
            val paid = if (s.remaining.signum() > 0 && (closed || s.debitDate <= today)) bankLines.firstOrNull { matches(it, s.remaining, s.debitDate) } else null
            paid?.let { bankLines.remove(it) }
            CardStatement(s.cutoff, s.debitDate, s.total, s.remaining, closed, paid?.operationId)
        }.sortedByDescending { it.cutoff }
        val due = all.filter { it.remaining.signum() > 0 && it.bankOperationId == null }
        val next = due.lastOrNull()
        return CardOverview(
            card.accountId, card.name, card.currency, settlement?.accountId, settlement?.name,
            due.fold(BigDecimal.ZERO) { a, s -> a + s.remaining }, next?.debitDate, next?.remaining,
            all.filterIndexed { i, s -> i < HISTORY || s.remaining.signum() > 0 },
        )
    }

    /** The balance line of a current account; null when there is none, or several. */
    private fun currentPosition(ws: Ws, accountId: Long): Position? =
        positions.byAccount(ws, accountId).filter { !it.closed && it.valuationMode == ValuationMode.BALANCE }.singleOrNull()

    private fun unlinkedDebits(ws: Ws, positionId: Long): List<Operation> = operations.ofPosition(ws.workspaceId, positionId)
        .filter { it.transferId == null && it.amount.signum() < 0 && it.operationTypeCode != OpType.VALUATION }

    private fun matches(op: Operation, amount: BigDecimal, debitDate: LocalDate) =
        op.amount.negate().compareTo(amount) == 0 && op.operationDate >= debitDate.minusDays(EARLY_DAYS) &&
            op.operationDate <= debitDate.plusDays(CardStatements.LATE_DAYS)

    /**
     * Records the debit of a statement as a transfer from the current account to the card. When the current account
     * already has the line (imported or synchronised from the bank), that line becomes the transfer: nothing is
     * counted twice.
     */
    @Transactional
    fun debit(ws: Ws, cardId: Long, req: CardDebitRequest): CardOverview {
        val card = requireCard(ws, cardId)
        permissions.requireWrite(ws, cardId)
        val from = card.settlementAccountId ?: throw BadRequestException("no_settlement_account", "Choose the account that pays this card")
        permissions.requireWrite(ws, from)
        // One debit at a time per card: a second click waits, then finds the statement paid.
        jdbc.sql("select 1 from account where account_id = ? and workspace_id = ? for update").args(cardId, ws.workspaceId).query(Int::class.java).single()
        val statement = overview(ws, card).statements.firstOrNull { it.cutoff == req.cutoff && it.remaining.signum() > 0 }
            ?: throw BadRequestException("statement_paid", "This statement is already debited")
        val current = currentPosition(ws, from) ?: throw BadRequestException("no_current_position", "The paying account needs one balance line")
        val cardPosition = positions.byAccount(ws, cardId).firstOrNull { !it.closed } ?: throw BadRequestException("no_current_position", "The card has no balance line")
        val line = statement.bankOperationId
        if (line == null) {
            operations.transfer(ws, TransferRequest(current.positionId, cardPosition.positionId, req.date ?: statement.debitDate, amount = statement.remaining, comment = card.name))
        } else {
            link(ws, operations.get(ws, line), cardPosition.positionId)
        }
        return overview(ws, card)
    }

    private fun link(ws: Ws, debit: Operation, cardPositionId: Long) {
        val transferType = lists.idOf(ws.workspaceId, "OPERATION_TYPE", OpType.TRANSFER)
        val transferId = UUID.randomUUID()
        // Paying a card is not an expense: its purchases are already categorised on the card.
        jdbc.sql("delete from operation_split where operation_id = ? and workspace_id = ?").args(debit.operationId, ws.workspaceId).update()
        jdbc.sql("update operation set operation_type_id = ?, transfer_id = ?, updated_at = now(), updated_by = ? where operation_id = ? and workspace_id = ?")
            .args(transferType, transferId, ws.actor, debit.operationId, ws.workspaceId).update()
        jdbc.sql(
            """insert into operation (workspace_id, position_id, operation_date, value_date, operation_type_id, amount, transfer_id, comment, source, created_by, updated_by)
               values (?, ?, ?, ?, ?, ?, ?, ?, 'MANUAL', ?, ?)""",
        ).args(ws.workspaceId, cardPositionId, debit.operationDate, debit.valueDate, transferType, debit.amount.negate(), transferId, debit.comment, ws.actor, ws.actor).update()
        queue.enqueuePosition(ws.workspaceId, cardPositionId, minOf(debit.operationDate, debit.valueDate))
        queue.enqueuePosition(ws.workspaceId, debit.positionId, minOf(debit.operationDate, debit.valueDate))
    }

    companion object {
        const val CARD = "DEFERRED_CARD"
        const val LAST_DAY = 31
        const val HISTORY = 6
        /** Days before the debit date a line of the current account can already be the debit. */
        const val EARLY_DAYS = 5L
    }
}

@RestController
@RequestMapping("/api/v1/accounts/{id}")
class CardController(private val cards: CardService) {
    /** Statements of a deferred debit card. */
    @GetMapping("/card")
    fun card(ws: Ws, @PathVariable id: Long) = cards.overview(ws, id)

    /** The cards this account pays. */
    @GetMapping("/cards")
    fun cards(ws: Ws, @PathVariable id: Long) = cards.cardsOf(ws, id)

    @PostMapping("/card/debits")
    fun debit(ws: Ws, @PathVariable id: Long, @RequestBody req: CardDebitRequest) = cards.debit(ws, id, req)
}
