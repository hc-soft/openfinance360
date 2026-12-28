package com.openfinance360.banksync

import com.openfinance360.calc.OpType
import com.openfinance360.calc.ValuationMode
import com.openfinance360.common.AppProperties
import com.openfinance360.common.BadRequestException
import com.openfinance360.common.Crypto
import com.openfinance360.common.NotFoundException
import com.openfinance360.common.args
import com.openfinance360.importexport.Dedup
import com.openfinance360.importexport.IncomingLine
import com.openfinance360.importexport.MatchKind
import com.openfinance360.importexport.RunCounts
import com.openfinance360.importexport.SyncLog
import com.openfinance360.list.ListService
import com.openfinance360.operation.OperationRequest
import com.openfinance360.operation.OperationService
import com.openfinance360.security.CurrentUser
import com.openfinance360.security.PermissionService
import com.openfinance360.security.Ws
import com.openfinance360.workspace.Role
import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import com.openfinance360.account.AccountRequest
import com.openfinance360.account.AccountService
import com.openfinance360.account.Position
import com.openfinance360.account.PositionRequest
import com.openfinance360.account.PositionService
import com.openfinance360.asset.AssetRequest
import tools.jackson.databind.ObjectMapper
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime

data class ExternalAccountView(
    val externalAccountId: Long, val label: String?, val kind: String?, val currency: String?,
    /** The app's account it is linked to. */
    val accountId: Long?,
    /** The balance position of that account its transactions are recorded on; null = only the balance is followed. */
    val positionId: Long?,
    val ignored: Boolean,
    val lastBalance: BigDecimal?, val lastBalanceDate: LocalDate?, val syncedUntil: LocalDate?,
    /** The linked account's value in the app today, without estimated interest, to compare with the bank's. */
    val appBalance: BigDecimal?,
    /** The account comes down to its balance position, so an opening balance can bring it to the bank's balance. */
    val canReconcile: Boolean,
    /** What to create for it in the app, from the bank's account type: ACCOUNT_TYPE and ASSET_CLASS codes. */
    val suggestedAccountType: String, val suggestedAssetClass: String,
    val identity: BankAccountIdentity,
)

/** What tells a bank account apart: the IBAN (masked), the number shown by the bank, the holders. */
data class BankAccountIdentity(
    val iban: String?, val number: String?, val owner: String?, val ownership: String?, val openingDate: LocalDate?,
) {
    companion object {
        /** FR76 3000 4000 0312 3456 7890 143 -> FR76 •••• 0143: the country, the check digits and the last 4 characters. */
        fun maskIban(iban: String?): String? {
            val s = iban?.replace(" ", "")?.uppercase()?.takeIf { it.length >= 8 } ?: return iban
            return "${s.take(4)} •••• ${s.takeLast(4)}"
        }
    }
}

/** A bank account linked to an account, shown read-only on it. */
data class LinkedBankAccount(
    val externalAccountId: Long, val positionId: Long?, val connectionName: String, val module: String?, val label: String?, val kind: String?,
    val lastBalance: BigDecimal?, val lastBalanceDate: LocalDate?, val syncedUntil: LocalDate?, val identity: BankAccountIdentity,
)

data class ConnectionView(
    val bankConnectionId: Long, val name: String, val connector: String, val module: String?, val status: String,
    val lastSyncAt: OffsetDateTime?, val lastError: String?,
    /** What the bank asks for before going on (code, validation in its app), while status is PENDING. */
    val prompt: WoobPrompt?,
    /** The non-secret login fields (e.g. the regional bank); the login and password are never sent back. */
    val fields: Map<String, String>,
    val accounts: List<ExternalAccountView>,
)

data class SyncRunView(
    val syncRunId: Long, val bankConnectionId: Long?, val positionId: Long?, val kind: String, val fileName: String?, val startedAt: OffsetDateTime,
    val readCount: Int, val createdCount: Int, val linkedCount: Int, val skippedCount: Int, val success: Boolean, val message: String?,
)

data class SyncResult(
    val accounts: Int, val created: Int, val linked: Int, val errors: List<String>, val prompt: WoobPrompt? = null,
    /** Lines the bank sent for the linked accounts, those already known included. */
    val read: Int = 0,
    /** Money only: lines recorded earlier and changed in Money since, left as they are in the app. */
    val changed: Int = 0,
)

data class NewConnection(val module: String, val name: String? = null, val params: Map<String, String> = emptyMap())
data class Credentials(val params: Map<String, String> = emptyMap())
data class SyncRequest(val answers: Map<String, String> = emptyMap())

/** Creates the app's account for a bank account, with its asset unless [withoutAsset], then links them. */
data class CreateFromBank(
    val holderId: Long,
    val name: String,
    val accountTypeId: Long,
    /** An existing asset (e.g. the shared Livret A), or null to create one named after the account. */
    val assetId: Long? = null,
    val assetClassId: Long? = null,
    /** Creates the account alone (life insurance, PEA…): its positions are added afterwards. */
    val withoutAsset: Boolean = false,
    val institution: String? = null,
    /** First day of history to read at the first sync; null = the last [BankSyncService.FIRST_SYNC_DAYS] days. */
    val historyFrom: LocalDate? = null,
)

data class CreatedFromBank(val accountId: Long, val positionId: Long?)

/**
 * Bank connections through Woob (Microsoft Money files: see [MoneySyncService]): the login is stored encrypted, the bridge signs in to the bank's
 * website. A bank account is linked to an account of the app; its history is recorded on the account's
 * balance position when it has only that one, otherwise on the position chosen, or not at all. Administrators only.
 */
@Service
class BankSyncService(
    private val jdbc: JdbcClient,
    private val woob: WoobBridge,
    private val crypto: Crypto,
    private val mapper: ObjectMapper,
    private val operations: OperationService,
    private val lists: ListService,
    private val permissions: PermissionService,
    private val syncLog: SyncLog,
    private val tx: TransactionTemplate,
    private val accounts: AccountService,
    private val positions: PositionService,
    private val history: com.openfinance360.history.HistoryService,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    val configured get() = woob.configured

    /** The identity a background sync acts under: an administrator of the workspace. */
    private fun systemWs(workspaceId: Long) = Ws(workspaceId, CurrentUser(0, ACTOR, false), Role.ADMIN)

    private fun requireConfigured() {
        if (!woob.configured) throw BadRequestException("bank_sync_not_configured", "The Woob bridge is not configured on this server")
    }

    fun modules(ws: Ws): List<WoobModule> {
        ws.requireAdmin(); requireConfigured()
        return try { woob.modules() } catch (e: WoobException) { throw BadRequestException("woob_unavailable", e.message ?: "Woob bridge unavailable") }
    }

    fun connections(ws: Ws): List<ConnectionView> {
        ws.requireAdmin()
        val byAccount = openPositions(ws.workspaceId)
        val accounts = jdbc.sql(
            """select external_account_id, bank_connection_id, label, kind, currency, position_id, ignored, last_balance, last_balance_date, synced_until,
               iban, number, owner_name, ownership, opening_date, account_id
               from external_account where workspace_id = ? order by label, external_account_id""",
        ).args(ws.workspaceId).query { rs, _ ->
            val kind = rs.getString(4)
            val positionId = rs.getObject(6) as Long?
            val accountId = rs.getObject(16) as Long?
            val open = accountId?.let { byAccount[it] }.orEmpty()
            rs.getLong(2) to ExternalAccountView(
                rs.getLong(1), rs.getString(3), kind, rs.getString(5), accountId, positionId, rs.getBoolean(7),
                rs.getBigDecimal(8), rs.getObject(9, LocalDate::class.java), rs.getObject(10, LocalDate::class.java),
                accountId?.let { appBalance(ws.workspaceId, open) },
                positionId != null && solePosition(open)?.positionId == positionId,
                suggestAccountType(kind), suggestAssetClass(kind), identity(rs, 11),
            )
        }.list().groupBy({ it.first }, { it.second })
        return jdbc.sql(
            """select bank_connection_id, name, connector, institution, status, last_sync_at, settings->>'lastError', settings->'prompt', settings->'fields'
               from bank_connection where workspace_id = ? and connector <> 'FILE' order by name, bank_connection_id""",
        ).args(ws.workspaceId).query { rs, _ ->
            val id = rs.getLong(1)
            ConnectionView(
                id, rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getObject(6, OffsetDateTime::class.java), rs.getString(7),
                rs.getString(8)?.let { mapper.readValue(it, WoobPrompt::class.java) },
                rs.getString(9)?.let { j -> mapper.readTree(j).let { n -> n.propertyNames().associateWith { n[it].asString() } } }.orEmpty(),
                accounts[id].orEmpty(),
            )
        }.list()
    }

    private fun identity(rs: java.sql.ResultSet, from: Int) = BankAccountIdentity(
        BankAccountIdentity.maskIban(rs.getString(from)), rs.getString(from + 1), rs.getString(from + 2), rs.getString(from + 3),
        rs.getObject(from + 4, LocalDate::class.java),
    )

    /** The bank accounts linked to an account, for anyone who can read the account. */
    fun linkedTo(ws: Ws, accountId: Long): List<LinkedBankAccount> {
        permissions.requireRead(ws, accountId)
        return jdbc.sql(
            """select e.external_account_id, e.position_id, c.name, c.settings->>'module', e.label, e.kind, e.last_balance, e.last_balance_date, e.synced_until,
                      e.iban, e.number, e.owner_name, e.ownership, e.opening_date
               from external_account e join bank_connection c on c.bank_connection_id = e.bank_connection_id
               left join position p on p.position_id = e.position_id
               where e.workspace_id = ? and coalesce(e.account_id, p.account_id) = ? and not e.ignored order by e.label, e.external_account_id""",
        ).args(ws.workspaceId, accountId).query { rs, _ ->
            LinkedBankAccount(
                rs.getLong(1), rs.getObject(2) as Long?, rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6), rs.getBigDecimal(7),
                rs.getObject(8, LocalDate::class.java), rs.getObject(9, LocalDate::class.java), identity(rs, 10),
            )
        }.list()
    }

    fun runs(ws: Ws, limit: Int = 30): List<SyncRunView> {
        ws.requireAdmin()
        return jdbc.sql(
            """select sync_run_id, bank_connection_id, position_id, kind, file_name, started_at, read_count, created_count, linked_count, skipped_count, success, message
               from sync_run where workspace_id = ? order by started_at desc, sync_run_id desc limit ?""",
        ).args(ws.workspaceId, limit.coerceIn(1, 200)).query { rs, _ ->
            SyncRunView(
                rs.getLong(1), rs.getObject(2) as Long?, rs.getObject(3) as Long?, rs.getString(4), rs.getString(5), rs.getObject(6, OffsetDateTime::class.java),
                rs.getInt(7), rs.getInt(8), rs.getInt(9), rs.getInt(10), rs.getBoolean(11), rs.getString(12),
            )
        }.list()
    }

    /** Checks the login against the module's fields; returns the non-secret ones, shown on the page. */
    private fun checkParams(module: WoobModule, params: Map<String, String>): Map<String, String> {
        for (f in module.fields) {
            val v = params[f.name]?.trim()
            val needed = f.required || f.name == "login" || f.name == "password"
            if (needed && v.isNullOrEmpty()) throw BadRequestException("missing_field", "${f.label} is required")
            if (!v.isNullOrEmpty() && f.choices != null && f.choices.none { it.value == v }) throw BadRequestException("invalid_field", "${f.label}: invalid choice")
        }
        return module.fields.filter { it.choices != null && !params[it.name].isNullOrBlank() }.associate { it.name to params.getValue(it.name).trim() }
    }

    private fun module(name: String): WoobModule =
        woob.modules().firstOrNull { it.name == name } ?: throw BadRequestException("unknown_module", "Unknown bank: $name")

    /** Saves the login (encrypted) and signs in once to list the accounts. The bank may ask for a code first. */
    fun create(ws: Ws, req: NewConnection): SyncResult {
        ws.requireAdmin(); requireConfigured()
        val m = module(req.module)
        val params = req.params.filterKeys { k -> m.fields.any { it.name == k } }.mapValues { it.value.trim() }
        val shown = checkParams(m, params)
        val settings = mapper.writeValueAsString(mapOf("module" to m.name, "fields" to shown))
        val id = jdbc.sql(
            """insert into bank_connection (workspace_id, name, connector, institution, status, settings, secret, created_by, updated_by)
               values (?, ?, 'WOOB', ?, 'PENDING', ?::jsonb, ?, ?, ?) returning bank_connection_id""",
        ).args(ws.workspaceId, (req.name?.trim()?.ifEmpty { null } ?: m.label).take(200), m.name, settings, encrypt(mapper.writeValueAsString(params)), ws.actor, ws.actor)
            .query(Long::class.java).single()
        return run(ws.workspaceId, id, interactive = true, answers = emptyMap()).copy()
    }

    /** Replaces the login; empty values keep the stored ones (e.g. to change only the password). */
    fun updateCredentials(ws: Ws, connectionId: Long, req: Credentials) {
        ws.requireAdmin(); requireConfigured()
        val c = load(ws.workspaceId, connectionId)
        val m = module(c.module)
        val params = c.params + req.params.filterKeys { k -> m.fields.any { it.name == k } }.mapValues { it.value.trim() }.filterValues { it.isNotEmpty() }
        val shown = checkParams(m, params)
        jdbc.sql(
            """update bank_connection set secret = ?, state = null, status = 'PENDING', settings = settings || ?::jsonb, updated_at = now(), updated_by = ?
               where bank_connection_id = ? and workspace_id = ?""",
        ).args(encrypt(mapper.writeValueAsString(params)), mapper.writeValueAsString(mapOf("fields" to shown)), ws.actor, connectionId, ws.workspaceId).update()
    }

    /**
     * Links a bank account to an account of the app (null = unlinks it). Its transactions go to the account's balance
     * position when that is its only open one; otherwise to [positionId], a balance position of the account
     * (euro fund, cash), or nowhere when null: the bank gives one history for the whole account, not per position.
     */
    fun updateAccount(ws: Ws, externalAccountId: Long, accountId: Long?, positionId: Long?, ignored: Boolean) {
        ws.requireAdmin()
        val account = accountId ?: positionId?.let { permissions.accountOfPosition(ws, it) }
        account?.let { permissions.requireWrite(ws, it) }
        val target = positionId?.let { positions.find(ws.workspaceId, it) }
        if (target != null && target.accountId != account) throw BadRequestException("invalid_position", "The position belongs to another account")
        if (target != null && target.valuationMode != ValuationMode.BALANCE) throw BadRequestException("not_balance", "Bank transactions can only be recorded on a balance position")
        val recorded = target ?: account?.let { solePosition(openPositions(ws.workspaceId)[it].orEmpty()) }
        // Recorded elsewhere from now on: the Money file is compared with the new position from scratch.
        jdbc.sql(
            """update external_account e set synced_until = null, history_from = null from bank_connection c
               where e.external_account_id = ? and e.workspace_id = ? and c.bank_connection_id = e.bank_connection_id and c.connector = 'MONEY'
               and e.position_id is distinct from ?""",
        ).args(externalAccountId, ws.workspaceId, recorded?.positionId).update().let { moved ->
            if (moved > 0) jdbc.sql("delete from money_line where external_account_id = ?").args(externalAccountId).update()
        }
        val n = jdbc.sql(
            "update external_account set account_id = ?, position_id = ?, ignored = ?, updated_at = now(), updated_by = ? where external_account_id = ? and workspace_id = ?",
        ).args(account, recorded?.positionId, ignored, ws.actor, externalAccountId, ws.workspaceId).update()
        if (n == 0) throw NotFoundException("Bank account")
    }

    private fun openPositions(workspaceId: Long): Map<Long, List<Position>> = positions.all(workspaceId).filter { !it.closed }.groupBy { it.accountId }

    /** The balance position an account comes down to (current account, savings); null with several positions or a market price. */
    private fun solePosition(open: List<Position>): Position? = open.singleOrNull()?.takeIf { it.valuationMode == ValuationMode.BALANCE }

    /** Creates the account and, unless [CreateFromBank.withoutAsset], its position (on an existing asset or a new one), then links the bank account to it. */
    fun createFromBank(ws: Ws, externalAccountId: Long, req: CreateFromBank): CreatedFromBank {
        ws.requireAdmin()
        val (label, currency) = jdbc.sql("select label, currency from external_account where external_account_id = ? and workspace_id = ?")
            .args(externalAccountId, ws.workspaceId).query { rs, _ -> rs.getString(1) to rs.getString(2) }.optional()
            .orElseThrow { NotFoundException("Bank account") }
        // A card the bank gives: paid by the account its current account is linked to, on the bank's days. Ignored on other types.
        val card = bankCard(ws.workspaceId, externalAccountId, currency)
        return tx.execute {
            val account = accounts.create(
                ws, AccountRequest(name = req.name.trim().ifEmpty { label ?: "Bank account" }, holderId = req.holderId, institution = req.institution,
                    accountTypeId = req.accountTypeId, currency = currency, settlementAccountId = card?.payingAccountId,
                    cardCutoffDay = card?.cutoffDay, cardDebitDay = card?.debitDay),
            )
            if (req.withoutAsset) {
                updateAccount(ws, externalAccountId, account.accountId, null, false)
                jdbc.sql("update external_account set history_from = ? where external_account_id = ?").args(req.historyFrom, externalAccountId).update()
                return@execute CreatedFromBank(account.accountId, null)
            }
            val newAsset = if (req.assetId != null) null else AssetRequest(
                name = req.name.trim().ifEmpty { label ?: "Bank account" }.take(200),
                code = assetCode(req.name.ifBlank { label ?: "BANK" }),
                assetClassId = req.assetClassId ?: throw BadRequestException("asset_class_required", "Choose an asset class"),
                currency = currency,
            )
            val position = positions.create(ws, account.accountId, PositionRequest(assetId = req.assetId, newAsset = newAsset))
            updateAccount(ws, externalAccountId, account.accountId, null, false)
            // A card gets no opening balance: banks show 0 for it, with the month's purchases apart.
            val recorded = position.valuationMode == ValuationMode.BALANCE && account.accountTypeCode != "DEFERRED_CARD"
            // The bank sends only the last months: the next sync adds the balance before them.
            jdbc.sql("update external_account set history_from = ?, reconcile_pending = ? where external_account_id = ?")
                .args(req.historyFrom, recorded, externalAccountId).update()
            CreatedFromBank(account.accountId, position.positionId)
        }!!
    }

    private data class BankCard(val payingAccountId: Long?, val cutoffDay: Int?, val debitDay: Int?)

    /** What the bank says of a card; the paying account is null when not linked or not usable. Null for other bank accounts. */
    private fun bankCard(workspaceId: Long, externalAccountId: Long, currency: String?): BankCard? = jdbc.sql(
        """select a.account_id, e.card_cutoff_day, e.card_debit_day
           from external_account e
           left join external_account p on p.bank_connection_id = e.bank_connection_id and p.external_id = e.card_of
           left join account a on a.account_id = p.account_id and a.workspace_id = e.workspace_id and a.currency = coalesce(?, a.currency)
             and a.account_type_id not in (select list_value_id from list_value where code = 'DEFERRED_CARD')
           where e.external_account_id = ? and e.workspace_id = ? and e.card_of is not null""",
    ).args(currency, externalAccountId, workspaceId)
        .query { rs, _ -> BankCard(rs.getObject(1) as Long?, rs.getObject(2) as Int?, rs.getObject(3) as Int?) }.optional().orElse(null)

    /**
     * Value of an account's open positions in the app today; null without any, or in several currencies. The interest
     * the app estimates day by day is left out: the bank's balance only has it once credited.
     */
    private fun appBalance(workspaceId: Long, open: List<Position>): BigDecimal? = runCatching {
        if (open.isEmpty() || open.distinctBy { it.currency }.size > 1) null
        else open.fold(BigDecimal.ZERO) { a, p -> history.summary(workspaceId, p).let { a + it.value.subtract(it.accruedInterest) } }
    }.getOrNull()

    /**
     * Brings the position to the bank's balance with an operation dated the day before its first one
     * ("opening balance"): the bank only sends the last months. Returns the amount added (0 when equal).
     * A position has one opening balance: later corrections change it, and merge those added before.
     */
    fun reconcile(ws: Ws, externalAccountId: Long): BigDecimal {
        ws.requireAdmin()
        val (positionId, balance) = jdbc.sql("select position_id, last_balance from external_account where external_account_id = ? and workspace_id = ?")
            .args(externalAccountId, ws.workspaceId).query { rs, _ -> (rs.getObject(1) as Long?) to rs.getBigDecimal(2) }.optional()
            .orElseThrow { NotFoundException("Bank account") }
        if (positionId == null || balance == null) throw BadRequestException("not_linked", "The bank account is not linked or has no balance")
        permissions.requireWritePosition(ws, positionId)
        if (!followsBank(ws.workspaceId, positionId)) {
            throw BadRequestException("several_positions", "The bank's balance covers the whole account, which has several positions")
        }
        return tx.execute { openingBalance(ws, positionId, balance) }!!
    }

    /** The bank's balance is that of the position: it is the only open one of its account. */
    private fun followsBank(workspaceId: Long, positionId: Long): Boolean {
        val accountId = positions.find(workspaceId, positionId).accountId
        return solePosition(openPositions(workspaceId)[accountId].orEmpty())?.positionId == positionId
    }

    /** After the first sync of an account created from the bank's: what came before the lines read. */
    internal fun firstOpeningBalance(ws: Ws, externalAccountId: Long, positionId: Long, balance: BigDecimal) {
        if (followsBank(ws.workspaceId, positionId)) {
            runCatching { tx.execute { openingBalance(ws, positionId, balance) } }.onFailure { log.warn("Opening balance of position {}: {}", positionId, it.message) }
        }
        jdbc.sql("update external_account set reconcile_pending = false where external_account_id = ?").args(externalAccountId).update()
    }

    private fun openingBalance(ws: Ws, positionId: Long, bankBalance: BigDecimal): BigDecimal {
        val current = positions.find(ws.workspaceId, positionId).takeIf { it.valuationMode == ValuationMode.BALANCE }
            ?.let { appBalance(ws.workspaceId, listOf(it)) } ?: throw BadRequestException("not_balance", "Only balance positions can follow the bank's balance")
        val diff = bankBalance.subtract(current).setScale(2, java.math.RoundingMode.HALF_UP)
        if (diff.signum() == 0) return BigDecimal.ZERO
        val (openings, others) = operations.ofPosition(ws.workspaceId, positionId).partition { it.source == "SYNC" && it.comment == OPENING_LABEL }
        val date = others.minOfOrNull { it.operationDate }?.minusDays(1) ?: openings.minOfOrNull { it.operationDate } ?: LocalDate.now()
        val total = openings.fold(diff) { a, o -> a + o.amount }
        openings.drop(1).forEach { operations.delete(ws, it.operationId) }
        if (total.signum() == 0) {
            openings.firstOrNull()?.let { operations.delete(ws, it.operationId) }
            return diff
        }
        val types = lists.values(ws.workspaceId, "OPERATION_TYPE").associateBy { it.code }
        val type = types.getValue(if (total.signum() > 0) OpType.DEPOSIT else OpType.WITHDRAWAL)
        val req = OperationRequest(positionId, date, date, type.listValueId, total, comment = OPENING_LABEL)
        openings.firstOrNull()?.let { operations.update(ws, it.operationId, req) } ?: operations.create(ws, req, "SYNC", null)
        return diff
    }

    /** Removes the connection and its stored login. Imported operations stay. */
    fun delete(ws: Ws, connectionId: Long) {
        ws.requireAdmin()
        val n = jdbc.sql("delete from bank_connection where bank_connection_id = ? and workspace_id = ? and connector <> 'FILE'")
            .args(connectionId, ws.workspaceId).update()
        if (n == 0) throw NotFoundException("Bank connection")
    }

    /** Signs in (answering what the bank asked, if any) and records the history of the linked accounts. */
    fun sync(ws: Ws, connectionId: Long, answers: Map<String, String> = emptyMap()): SyncResult {
        ws.requireAdmin(); requireConfigured()
        return run(ws.workspaceId, connectionId, interactive = true, answers = answers)
    }

    /** Every Woob connection of every workspace (scheduled). A bank that wants a code waits for a manual sync. */
    fun syncAll() {
        if (!woob.configured) return
        jdbc.sql("select workspace_id, bank_connection_id from bank_connection where connector = 'WOOB' and status in ('OK', 'ERROR') and secret is not null")
            .query { rs, _ -> rs.getLong(1) to rs.getLong(2) }.list()
            .forEach { (w, c) -> runCatching { run(w, c, interactive = false, answers = emptyMap()) }.onFailure { log.warn("Bank sync of connection {} failed: {}", c, it.message) } }
    }

    private data class Stored(val module: String, val params: Map<String, String>, val state: String?)

    private fun load(workspaceId: Long, connectionId: Long): Stored =
        jdbc.sql("select institution, secret, state from bank_connection where bank_connection_id = ? and workspace_id = ? and connector = 'WOOB'")
            .args(connectionId, workspaceId).query { rs, _ ->
                Stored(
                    rs.getString(1),
                    rs.getBytes(2)?.let { b -> mapper.readTree(crypto.decrypt(String(b))).let { n -> n.propertyNames().associateWith { n[it].asString() } } }.orEmpty(),
                    rs.getBytes(3)?.let { crypto.decrypt(String(it)) },
                )
            }.optional().orElseThrow { NotFoundException("Bank connection") }

    private fun encrypt(text: String) = crypto.encrypt(text).toByteArray()

    private data class AccountToSync(
        val id: Long, val externalId: String, val label: String?, val positionId: Long?, val syncedUntil: LocalDate?, val reconcilePending: Boolean, val historyFrom: LocalDate?,
    ) {
        /** First day to read: a few days before the last sync, else the history chosen at creation, else the last 90 days. */
        val since: LocalDate get() = syncedUntil?.minusDays(OVERLAP_DAYS) ?: historyFrom ?: LocalDate.now().minusDays(FIRST_SYNC_DAYS)
    }

    private fun run(workspaceId: Long, connectionId: Long, interactive: Boolean, answers: Map<String, String>): SyncResult {
        val ws = systemWs(workspaceId)
        val stored = load(workspaceId, connectionId)
        val linked = jdbc.sql(
            """select external_account_id, external_id, label, position_id, synced_until, reconcile_pending, history_from from external_account
               where bank_connection_id = ? and account_id is not null and not ignored""",
        ).args(connectionId).query { rs, _ ->
            AccountToSync(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getObject(4) as Long?, rs.getObject(5, LocalDate::class.java), rs.getBoolean(6), rs.getObject(7, LocalDate::class.java))
        }.list()
        // Accounts followed for their balance only: no history asked, none recorded.
        val recorded = linked.filter { it.positionId != null }
        val since = recorded.minOfOrNull { it.since }
        val result = try {
            woob.fetch(WoobFetch(stored.module, stored.params, stored.state, interactive, answers, recorded.map { it.externalId }, since))
        } catch (e: WoobException) {
            status(connectionId, "ERROR", e.message, null)
            return SyncResult(0, 0, 0, listOf(e.message ?: "Woob bridge error"))
        }
        result.state?.let { s -> jdbc.sql("update bank_connection set state = ? where bank_connection_id = ?").args(encrypt(s), connectionId).update() }
        when (result.status) {
            "NEED_INPUT" -> {
                status(connectionId, "PENDING", null, result.prompt)
                return SyncResult(0, 0, 0, emptyList(), result.prompt)
            }
            "ERROR" -> {
                val st = if (result.kind == "NEED_INTERACTIVE") "TO_RENEW" else "ERROR"
                status(connectionId, st, result.message ?: result.kind, null)
                return SyncResult(0, 0, 0, listOf(result.message ?: result.kind ?: "Error"))
            }
        }
        tx.executeWithoutResult { saveAccounts(workspaceId, connectionId, result.accounts) }
        var read = 0; var created = 0; var linkedCount = 0
        val errors = mutableListOf<String>()
        val byId = result.accounts.associateBy { it.id }
        for (a in linked) {
            val positionId = a.positionId
            if (positionId == null) {
                if (a.externalId !in byId) errors += "${a.label ?: a.externalId}: the bank did not return this account"
                continue
            }
            // One call reads from the earliest start of the linked accounts: keep each account's own lines only.
            val txs = byId[a.externalId]?.transactions?.filter { !it.bookingDate.isBefore(a.since) }
            if (txs == null) {
                errors += "${a.label ?: a.externalId}: ${byId[a.externalId]?.error ?: "the bank did not return this account"}"
                continue
            }
            val runId = syncLog.startRun(ws, connectionId, positionId)
            try {
                val counts = tx.execute { ingest(ws, positionId, txs, runId) }!!
                jdbc.sql("update external_account set synced_until = current_date, updated_at = now() where external_account_id = ?").args(a.id).update()
                val balance = byId[a.externalId]?.balance
                if (a.reconcilePending && balance != null) firstOpeningBalance(ws, a.id, positionId, balance)
                syncLog.finishRun(runId, counts, true, null)
                read += counts.read; created += counts.created; linkedCount += counts.linked
            } catch (e: Exception) {
                syncLog.finishRun(runId, RunCounts(0, 0, 0), false, e.message)
                errors += e.message ?: e.javaClass.simpleName
            }
        }
        status(connectionId, if (errors.isEmpty()) "OK" else "ERROR", errors.firstOrNull(), null, synced = true)
        return SyncResult(linked.size, created, linkedCount, errors, read = read)
    }

    /** Records the accounts the bank (or the Money file) lists, new or already known. */
    internal fun saveAccounts(workspaceId: Long, connectionId: Long, accounts: List<WoobAccount>) {
        for (a in accounts) {
            jdbc.sql(
                """insert into external_account (workspace_id, bank_connection_id, external_id, label, kind, currency, last_balance, last_balance_date,
                   iban, number, owner_name, ownership, opening_date, card_of, card_cutoff_day, card_debit_day, created_by, updated_by)
                   values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                   on conflict (bank_connection_id, external_id) do update set label = excluded.label, kind = excluded.kind, currency = excluded.currency,
                   iban = coalesce(excluded.iban, external_account.iban), number = coalesce(excluded.number, external_account.number),
                   owner_name = coalesce(excluded.owner_name, external_account.owner_name),
                   ownership = coalesce(excluded.ownership, external_account.ownership),
                   opening_date = coalesce(excluded.opening_date, external_account.opening_date),
                   card_of = coalesce(excluded.card_of, external_account.card_of),
                   card_cutoff_day = coalesce(excluded.card_cutoff_day, external_account.card_cutoff_day),
                   card_debit_day = coalesce(excluded.card_debit_day, external_account.card_debit_day),
                   last_balance = coalesce(excluded.last_balance, external_account.last_balance),
                   last_balance_date = case when excluded.last_balance is null then external_account.last_balance_date else excluded.last_balance_date end,
                   updated_at = now(), updated_by = excluded.updated_by""",
            ).args(workspaceId, connectionId, a.id.take(100), a.label.take(200), a.type?.take(40), a.currency?.take(3), a.balance,
                a.balance?.let { LocalDate.now() }, a.iban?.replace(" ", "")?.take(34), a.number?.take(60), a.owner?.take(300), a.ownership?.take(20),
                a.openingDate, a.cardOf?.take(100), a.cardCutoffDay?.takeIf { it in 1..31 }, a.cardDebitDay?.takeIf { it in 1..31 },
                ACTOR, ACTOR).update()
        }
    }

    internal fun status(connectionId: Long, status: String, error: String?, prompt: WoobPrompt?, synced: Boolean = false) {
        val patch = mapper.writeValueAsString(listOfNotNull(error?.let { "lastError" to it.take(500) }, prompt?.let { "prompt" to it }).toMap())
        jdbc.sql(
            """update bank_connection set status = ?, settings = settings - 'lastError' - 'prompt' || ?::jsonb,
               last_sync_at = case when ? then now() else last_sync_at end, updated_at = now() where bank_connection_id = ?""",
        ).args(status, patch, synced, connectionId).update()
    }

    /**
     * Records the bank's lines on the position: a line already known (same id or fingerprint) is skipped; a
     * line that matches an operation typed by hand or imported from a file (same amount, same day or up
     * to 3 days apart) is linked to it; any other line becomes an operation. A line already recorded on
     * another position of the account (moved there by hand, or before the position was changed) is skipped too.
     */
    fun ingest(ws: Ws, positionId: Long, txs: List<BankTransaction>, runId: Long): RunCounts {
        val lines = txs.map { IncomingLine(it.bookingDate, it.amount, it.label, it.id) }
        val hashes = Dedup.hashes(lines)
        val matches = Dedup.match(lines, hashes, syncLog.existingLines(ws, positionId))
        val elsewhere = syncLog.knownElsewhere(ws, positionId)
        val types = lists.values(ws.workspaceId, "OPERATION_TYPE").associateBy { it.code }
        var created = 0; var linked = 0
        txs.forEachIndexed { i, t ->
            val m = matches[i]
            when (m?.kind) {
                MatchKind.EXTERNAL_ID, MatchKind.HASH -> Unit
                MatchKind.SAME_DAY, MatchKind.NEAR_DATE -> {
                    if (syncLog.tag(ws, positionId, m.operationId, t.id, hashes[i], t.label, null)) linked++
                }
                null -> if (!elsewhere.has(lines[i], hashes[i])) {
                    val code = typeOf(t)
                    val type = types[code] ?: types.getValue(if (t.amount.signum() >= 0) OpType.DEPOSIT else OpType.WITHDRAWAL)
                    val op = operations.create(
                        ws,
                        OperationRequest(positionId, t.bookingDate, t.valueDate ?: t.bookingDate, type.listValueId, t.amount,
                            payee = t.label, comment = "bank".takeIf { t.label.isNullOrBlank() }),
                        "SYNC", null,
                    ).first()
                    syncLog.tag(ws, positionId, op.operationId, t.id, hashes[i], t.label, runId)
                    created++
                }
            }
        }
        return RunCounts(txs.size, created, linked)
    }

    companion object {
        const val ACTOR = "bank-sync"
        const val OPENING_LABEL = "Opening balance (bank)"
        const val FIRST_SYNC_DAYS = 90L
        const val OVERLAP_DAYS = 10L
        private val INTEREST = Regex("\\bINT[EÉ]R[EÊ]TS?\\b|\\bINTEREST\\b", RegexOption.IGNORE_CASE)

        /** Interest credited by the bank is recognised by its label; anything else is a deposit or a withdrawal. */
        fun typeOf(t: BankTransaction): String = when {
            t.amount.signum() > 0 && t.label?.let { INTEREST.containsMatchIn(it) } == true -> OpType.INTEREST
            t.amount.signum() >= 0 -> OpType.DEPOSIT
            else -> OpType.WITHDRAWAL
        }

        /** The app's account type for a Woob account type (woob.capabilities.bank.AccountType). */
        fun suggestAccountType(woobType: String?): String = when (woobType) {
            "CHECKING", "JOINT" -> "CASH"
            "CARD" -> "DEFERRED_CARD"
            "SAVINGS", "LIVRET_A", "LIVRET_B", "LDDS", "CSL", "CEL", "PEL" -> "SAVINGS"
            "DEPOSIT", "CAT" -> "TERM_DEPOSIT"
            "LIFE_INSURANCE", "CAPITALISATION" -> "LIFE_INSURANCE"
            "PEA" -> "PEA"
            "MARKET" -> "CTO"
            "PEE", "PERCO", "RSP" -> "EMPLOYEE_SAVINGS"
            "PER", "PERP", "MADELIN", "ARTICLE_83" -> "PER"
            "REAL_ESTATE" -> "REAL_ESTATE"
            else -> "OTHER"
        }

        /** The asset class of the asset created for a Woob account type. */
        fun suggestAssetClass(woobType: String?): String = when (woobType) {
            "CHECKING", "CARD", "JOINT" -> "CASH"
            "SAVINGS", "LIVRET_A", "LIVRET_B", "LDDS", "CSL", "CEL", "PEL" -> "SAVINGS"
            "DEPOSIT", "CAT" -> "TERM_DEPOSIT"
            "LIFE_INSURANCE", "CAPITALISATION" -> "EURO_FUND"
            "PEA", "MARKET", "PER", "PERP", "MADELIN", "ARTICLE_83" -> "FUND"
            "PEE", "PERCO", "RSP" -> "EMPLOYEE_SAVINGS"
            "REAL_ESTATE" -> "SCPI"
            "LOAN", "MORTGAGE", "CONSUMER_CREDIT", "REVOLVING_CREDIT" -> "LOAN"
            else -> "OTHER"
        }

        /** "Livret A Hervé" → "LIVRET-A-HERVE". */
        fun assetCode(name: String): String =
            java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").uppercase()
                .replace(Regex("[^A-Z0-9]+"), "-").trim('-').take(60).ifEmpty { "BANK" }
    }
}
