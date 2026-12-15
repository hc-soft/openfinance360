package com.openfinance360.banksync

import com.openfinance360.calc.OpType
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
import tools.jackson.databind.ObjectMapper
import java.math.BigDecimal
import java.security.SecureRandom
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Base64

data class ExternalAccountView(
    val externalAccountId: Long, val label: String?, val kind: String?, val currency: String?, val positionId: Long?, val ignored: Boolean,
    val lastBalance: BigDecimal?, val lastBalanceDate: LocalDate?, val syncedUntil: LocalDate?,
)

data class ConnectionView(
    val bankConnectionId: Long, val name: String, val connector: String, val institution: String?, val status: String,
    val consentExpiresAt: LocalDate?, val lastSyncAt: OffsetDateTime?, val lastError: String?, val accounts: List<ExternalAccountView>,
)

data class SyncRunView(
    val syncRunId: Long, val bankConnectionId: Long?, val positionId: Long?, val kind: String, val fileName: String?, val startedAt: OffsetDateTime,
    val readCount: Int, val createdCount: Int, val linkedCount: Int, val skippedCount: Int, val success: Boolean, val message: String?,
)

data class SyncResult(val accounts: Int, val created: Int, val linked: Int, val errors: List<String>)

/**
 * Bank connections through Enable Banking: consent, accounts, and the synchronisation of booked
 * transactions into the positions the accounts are linked to. Workspace administrators only.
 */
@Service
class BankSyncService(
    private val jdbc: JdbcClient,
    private val api: EnableBankingApi,
    private val props: AppProperties,
    private val crypto: Crypto,
    private val mapper: ObjectMapper,
    private val operations: OperationService,
    private val lists: ListService,
    private val permissions: PermissionService,
    private val syncLog: SyncLog,
    private val tx: TransactionTemplate,
    private val settings: BankSyncSettingsService,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val random = SecureRandom()

    fun configured(workspaceId: Long) = settings.credentials(workspaceId) != null
    val redirectUrl get() = props.frontendUrl.trimEnd('/') + CALLBACK_PATH

    /** The identity a background sync acts under: an administrator of the workspace. */
    private fun systemWs(workspaceId: Long) = Ws(workspaceId, CurrentUser(0, ACTOR, false), Role.ADMIN)

    /** The workspace's Enable Banking application, or the server's; fails when neither is set up. */
    private fun cred(workspaceId: Long): EbCredentials = settings.credentials(workspaceId)
        ?: throw BadRequestException("bank_sync_not_configured", "Enable Banking is not configured for this workspace nor on this server")

    fun aspsps(ws: Ws, country: String): List<EbAspsp> {
        ws.requireAdmin()
        return api.aspsps(cred(ws.workspaceId), country.uppercase()).sortedBy { it.name.lowercase() }
    }

    fun connections(ws: Ws): List<ConnectionView> {
        ws.requireAdmin()
        val accounts = jdbc.sql(
            """select external_account_id, bank_connection_id, label, kind, currency, position_id, ignored, last_balance, last_balance_date, synced_until
               from external_account where workspace_id = ? order by label, external_account_id""",
        ).args(ws.workspaceId).query { rs, _ ->
            rs.getLong(2) to ExternalAccountView(
                rs.getLong(1), rs.getString(3), rs.getString(4), rs.getString(5), rs.getObject(6) as Long?, rs.getBoolean(7),
                rs.getBigDecimal(8), rs.getObject(9, LocalDate::class.java), rs.getObject(10, LocalDate::class.java),
            )
        }.list().groupBy({ it.first }, { it.second })
        return jdbc.sql(
            """select bank_connection_id, name, connector, institution, status, consent_expires_at, last_sync_at, settings->>'lastError'
               from bank_connection where workspace_id = ? and connector <> 'FILE' order by name, bank_connection_id""",
        ).args(ws.workspaceId).query { rs, _ ->
            val id = rs.getLong(1)
            ConnectionView(
                id, rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getObject(6, LocalDate::class.java),
                rs.getObject(7, OffsetDateTime::class.java), rs.getString(8), accounts[id].orEmpty(),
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

    /**
     * Starts a consent at the bank, for a new connection or to renew [connectionId]. Returns the URL to
     * send the browser to; the bank sends it back to [redirectUrl] with the state made here.
     */
    fun start(ws: Ws, aspsp: String, country: String, connectionId: Long?): String {
        ws.requireAdmin()
        val cred = cred(ws.workspaceId)
        val c = country.uppercase()
        val maxDays = runCatching { api.aspsps(cred, c).firstOrNull { it.name == aspsp }?.maxConsentDays }.getOrNull()
        val days = (maxDays ?: DEFAULT_CONSENT_DAYS).coerceIn(1, MAX_CONSENT_DAYS)
        val state = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also { random.nextBytes(it) })
        val settings = mapper.writeValueAsString(mapOf("aspsp" to aspsp, "country" to c, "state" to state))
        if (connectionId != null) {
            val n = jdbc.sql(
                """update bank_connection set settings = settings || ?::jsonb, updated_at = now(), updated_by = ?
                   where bank_connection_id = ? and workspace_id = ? and connector = 'ENABLE_BANKING'""",
            ).args(settings, ws.actor, connectionId, ws.workspaceId).update()
            if (n == 0) throw NotFoundException("Bank connection")
        } else {
            jdbc.sql(
                """insert into bank_connection (workspace_id, name, connector, institution, status, settings, created_by, updated_by)
                   values (?, ?, 'ENABLE_BANKING', ?, 'PENDING', ?::jsonb, ?, ?)""",
            ).args(ws.workspaceId, aspsp.take(200), aspsp.take(200), settings, ws.actor, ws.actor).update()
        }
        val validUntil = OffsetDateTime.now(ZoneOffset.UTC).plusDays(days.toLong())
        return api.startAuth(cred, aspsp, c, state, redirectUrl, validUntil)
    }

    /**
     * The bank's redirect: opens the session and records the accounts the user shared. Called without a
     * user session; the one-time state identifies the connection. Returns the page to show next.
     */
    fun callback(code: String?, state: String?, error: String?): String {
        val base = props.frontendUrl.trimEnd('/') + "/bank-connections"
        if (state.isNullOrBlank()) return "$base?error=missing_state"
        val row = jdbc.sql("select bank_connection_id, workspace_id, secret from bank_connection where settings->>'state' = ? and connector = 'ENABLE_BANKING'")
            .args(state).query { rs, _ -> Triple(rs.getLong(1), rs.getLong(2), rs.getBytes(3)) }.optional().orElse(null)
            ?: return "$base?error=unknown_state"
        val (id, workspaceId, oldSecret) = row
        jdbc.sql("update bank_connection set settings = settings - 'state' where bank_connection_id = ?").args(id).update()
        if (code.isNullOrBlank()) {
            failed(id, "Consent refused or cancelled" + (error?.let { ": $it" } ?: ""), pendingOnly = true)
            return "$base?error=" + java.net.URLEncoder.encode(error ?: "cancelled", Charsets.UTF_8)
        }
        val cred = settings.credentials(workspaceId)
        if (cred == null) {
            failed(id, "Enable Banking is not configured", pendingOnly = true)
            return "$base?error=not_configured"
        }
        val session = try {
            api.createSession(cred, code)
        } catch (e: EnableBankingException) {
            failed(id, e.message, pendingOnly = true)
            return "$base?error=session"
        }
        oldSecret?.let { s -> runCatching { api.deleteSession(cred, crypto.decrypt(String(s))) } }
        tx.executeWithoutResult {
            jdbc.sql(
                """update bank_connection set status = 'OK', secret = ?, consent_expires_at = ?, settings = settings - 'lastError',
                   updated_at = now(), updated_by = ? where bank_connection_id = ?""",
            ).args(crypto.encrypt(session.sessionId).toByteArray(), session.validUntil, ACTOR, id).update()
            for (a in session.accounts) {
                val label = listOfNotNull(a.name, a.iban?.let(::maskIban)).joinToString(" · ").ifBlank { a.uid }
                jdbc.sql(
                    """insert into external_account (workspace_id, bank_connection_id, external_id, provider_ref, label, kind, currency, created_by, updated_by)
                       values (?, ?, ?, ?, ?, ?, ?, ?, ?)
                       on conflict (bank_connection_id, external_id) do update set provider_ref = excluded.provider_ref, label = excluded.label,
                       kind = excluded.kind, currency = excluded.currency, updated_at = now(), updated_by = excluded.updated_by""",
                ).args(workspaceId, id, a.stableId.take(100), a.uid.take(200), label.take(200), a.kind?.take(40), a.currency?.take(3), ACTOR, ACTOR).update()
            }
        }
        return "$base?connected=$id"
    }

    private fun failed(connectionId: Long, message: String?, pendingOnly: Boolean = false, status: String = "ERROR") {
        jdbc.sql(
            """update bank_connection set status = case when ? and status <> 'PENDING' then status else ? end,
               settings = jsonb_set(settings, '{lastError}', to_jsonb(?::text)), updated_at = now(), updated_by = ? where bank_connection_id = ?""",
        ).args(pendingOnly, status, (message ?: "Error").take(500), ACTOR, connectionId).update()
    }

    fun updateAccount(ws: Ws, externalAccountId: Long, positionId: Long?, ignored: Boolean) {
        ws.requireAdmin()
        positionId?.let { permissions.requireWritePosition(ws, it) }
        val n = jdbc.sql(
            "update external_account set position_id = ?, ignored = ?, updated_at = now(), updated_by = ? where external_account_id = ? and workspace_id = ?",
        ).args(positionId, ignored, ws.actor, externalAccountId, ws.workspaceId).update()
        if (n == 0) throw NotFoundException("Bank account")
    }

    /** Removes the connection and ends the consent at the bank. Imported operations stay. */
    fun delete(ws: Ws, connectionId: Long) {
        ws.requireAdmin()
        val rows = jdbc.sql("select secret from bank_connection where bank_connection_id = ? and workspace_id = ? and connector <> 'FILE'")
            .args(connectionId, ws.workspaceId).query { rs, _ -> listOfNotNull(rs.getBytes(1)) }.list()
        if (rows.isEmpty()) throw NotFoundException("Bank connection")
        val secret = rows.single().firstOrNull()
        val cred = settings.credentials(ws.workspaceId)
        if (secret != null && cred != null) runCatching { api.deleteSession(cred, crypto.decrypt(String(secret))) }.onFailure { log.warn("Could not end the Enable Banking session: {}", it.message) }
        jdbc.sql("delete from bank_connection where bank_connection_id = ? and workspace_id = ?").args(connectionId, ws.workspaceId).update()
    }

    fun sync(ws: Ws, connectionId: Long): SyncResult {
        ws.requireAdmin()
        return syncConnection(ws.workspaceId, connectionId, cred(ws.workspaceId))
    }

    /** Every active Enable Banking connection of every workspace (scheduled). */
    fun syncAll() {
        markExpiring()
        jdbc.sql("select workspace_id, bank_connection_id from bank_connection where connector = 'ENABLE_BANKING' and status in ('OK', 'TO_RENEW', 'ERROR') and secret is not null")
            .query { rs, _ -> rs.getLong(1) to rs.getLong(2) }.list()
            .forEach { (w, c) ->
                val cred = settings.credentials(w) ?: return@forEach
                runCatching { syncConnection(w, c, cred) }.onFailure { log.warn("Bank sync of connection {} failed: {}", c, it.message) } }
    }

    /** Flags consents that end within [RENEW_NOTICE_DAYS] days, so the page asks for a renewal. */
    fun markExpiring() {
        jdbc.sql(
            """update bank_connection set status = 'TO_RENEW', updated_at = now() where connector = 'ENABLE_BANKING' and status = 'OK'
               and consent_expires_at is not null and consent_expires_at <= current_date + ?""",
        ).args(RENEW_NOTICE_DAYS).update()
    }

    private data class AccountToSync(val id: Long, val uid: String, val positionId: Long, val syncedUntil: LocalDate?)

    private fun syncConnection(workspaceId: Long, connectionId: Long, cred: EbCredentials): SyncResult {
        val ws = systemWs(workspaceId)
        val (secret, expires) = jdbc.sql("select secret, consent_expires_at from bank_connection where bank_connection_id = ? and workspace_id = ?")
            .args(connectionId, workspaceId).query { rs, _ -> rs.getBytes(1) to rs.getObject(2, LocalDate::class.java) }
            .optional().orElseThrow { NotFoundException("Bank connection") }
        if (secret == null) throw BadRequestException("not_connected", "This connection has no consent yet")
        if (expires != null && expires.isBefore(LocalDate.now())) {
            failed(connectionId, "Consent expired on $expires", status = "TO_RENEW")
            return SyncResult(0, 0, 0, listOf("consent_expired"))
        }
        val accounts = jdbc.sql(
            """select external_account_id, provider_ref, position_id, synced_until from external_account
               where bank_connection_id = ? and position_id is not null and not ignored and provider_ref is not null""",
        ).args(connectionId).query { rs, _ -> AccountToSync(rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getObject(4, LocalDate::class.java)) }.list()
        var created = 0; var linked = 0
        val errors = mutableListOf<String>()
        for (a in accounts) {
            val runId = syncLog.startRun(ws, connectionId, a.positionId)
            try {
                val from = a.syncedUntil?.minusDays(OVERLAP_DAYS) ?: LocalDate.now().minusDays(FIRST_SYNC_DAYS)
                val txs = api.transactions(cred, a.uid, from)
                val balance = runCatching { api.balances(cred, a.uid).firstOrNull() }.getOrNull()
                val counts = tx.execute { ingest(ws, a.positionId, txs, runId) }!!
                jdbc.sql(
                    """update external_account set synced_until = current_date, last_balance = coalesce(?, last_balance),
                       last_balance_date = coalesce(?, last_balance_date), updated_at = now() where external_account_id = ?""",
                ).args(balance?.amount, balance?.let { it.date ?: LocalDate.now() }, a.id).update()
                syncLog.finishRun(runId, counts, true, null)
                created += counts.created; linked += counts.linked
            } catch (e: Exception) {
                syncLog.finishRun(runId, RunCounts(0, 0, 0), false, e.message)
                errors += e.message ?: e.javaClass.simpleName
                if (e is EnableBankingException && e.expired) {
                    failed(connectionId, e.message, status = "TO_RENEW")
                    return SyncResult(accounts.size, created, linked, errors)
                }
            }
        }
        jdbc.sql(
            """update bank_connection set last_sync_at = now(),
               status = case when ? then 'ERROR' when consent_expires_at <= current_date + ? then 'TO_RENEW' else 'OK' end,
               settings = case when ? then jsonb_set(settings, '{lastError}', to_jsonb(?::text)) else settings - 'lastError' end,
               updated_at = now() where bank_connection_id = ?""",
        ).args(errors.isNotEmpty(), RENEW_NOTICE_DAYS, errors.isNotEmpty(), errors.firstOrNull()?.take(500) ?: "", connectionId).update()
        return SyncResult(accounts.size, created, linked, errors)
    }

    /**
     * Records the bank's lines on the position: a line already known (same id or fingerprint) is skipped; a
     * line that matches an operation typed by hand or imported from a file (same amount, same day or up
     * to 3 days apart) is linked to it; any other line becomes an operation.
     */
    fun ingest(ws: Ws, positionId: Long, txs: List<EbTransaction>, runId: Long): RunCounts {
        val lines = txs.map { IncomingLine(it.bookingDate, it.amount, it.label, it.id) }
        val hashes = Dedup.hashes(lines)
        val matches = Dedup.match(lines, hashes, syncLog.existingLines(ws, positionId))
        val types = lists.values(ws.workspaceId, "OPERATION_TYPE").associateBy { it.code }
        var created = 0; var linked = 0
        txs.forEachIndexed { i, t ->
            val m = matches[i]
            when (m?.kind) {
                MatchKind.EXTERNAL_ID, MatchKind.HASH -> Unit
                MatchKind.SAME_DAY, MatchKind.NEAR_DATE -> {
                    if (syncLog.tag(ws, positionId, m.operationId, t.id, hashes[i], t.label, null)) linked++
                }
                null -> {
                    val code = typeOf(t)
                    val type = types[code] ?: types.getValue(if (t.amount.signum() >= 0) OpType.DEPOSIT else OpType.WITHDRAWAL)
                    val op = operations.create(
                        ws,
                        OperationRequest(positionId, t.bookingDate, t.valueDate ?: t.bookingDate, type.listValueId, t.amount, comment = t.label ?: "bank"),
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
        const val CALLBACK_PATH = "/api/v1/bank-sync/enable-banking/callback"
        const val DEFAULT_CONSENT_DAYS = 90
        const val MAX_CONSENT_DAYS = 180
        const val RENEW_NOTICE_DAYS = 15
        const val FIRST_SYNC_DAYS = 90L
        const val OVERLAP_DAYS = 10L
        private val INTEREST = Regex("\\bINT[EÉ]R[EÊ]TS?\\b|\\bINTEREST\\b", RegexOption.IGNORE_CASE)

        /** Interest credited by the bank is recognised by its label; anything else is a deposit or a withdrawal. */
        fun typeOf(t: EbTransaction): String = when {
            t.amount.signum() > 0 && t.label?.let { INTEREST.containsMatchIn(it) } == true -> OpType.INTEREST
            t.amount.signum() >= 0 -> OpType.DEPOSIT
            else -> OpType.WITHDRAWAL
        }

        /** FR76 3000 4000 0312 3456 7890 143 → FR76 …0143. */
        fun maskIban(iban: String): String = iban.replace(" ", "").let { if (it.length > 8) it.take(4) + " …" + it.takeLast(4) else it }
    }
}
