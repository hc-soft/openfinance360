package com.openfinance360.banksync

import com.openfinance360.account.PositionService
import com.openfinance360.calc.OpType
import com.openfinance360.common.AppProperties
import com.openfinance360.common.BadRequestException
import com.openfinance360.common.Crypto
import com.openfinance360.common.NotFoundException
import com.openfinance360.common.args
import com.openfinance360.importexport.Dedup
import com.openfinance360.importexport.ExistingLine
import com.openfinance360.importexport.ImportedCategories
import com.openfinance360.importexport.IncomingLine
import com.openfinance360.importexport.Parsers
import com.openfinance360.importexport.RunCounts
import com.openfinance360.importexport.SyncLog
import com.openfinance360.list.ListService
import com.openfinance360.operation.OperationRequest
import com.openfinance360.operation.OperationService
import com.openfinance360.security.PermissionService
import com.openfinance360.security.Ws
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestPart
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile
import tools.jackson.databind.ObjectMapper
import java.io.InputStream
import java.math.BigDecimal
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.io.path.extension
import kotlin.io.path.fileSize
import kotlin.io.path.getLastModifiedTime
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.name
import kotlin.math.abs

data class MoneyFileInfo(val name: String, val size: Long, val modifiedAt: Instant)

/**
 * [file]: the name of a file of the server's folder; not used when the file is uploaded. [password]: null on an
 * update keeps the stored one. [excluded]: accounts whose name contains one of these are never listed nor read, e.g.
 * those of a child. [keepFile]: an uploaded file stays on the server, encrypted, instead of being deleted once synchronised.
 */
data class MoneyConnectionRequest(
    val file: String? = null, val password: String? = null, val excluded: List<String> = emptyList(), val keepFile: Boolean = false,
)
data class MoneyConnectionId(val bankConnectionId: Long)
data class ReadFrom(val date: LocalDate? = null)

data class MoneyPreviewLine(val date: LocalDate, val amount: BigDecimal, val label: String)

/** What a sync does, or would do, for one account. */
data class MoneyAccountPlan(
    val externalAccountId: Long, val label: String?, val currency: String?,
    /** First sync: the file is compared with what the position already holds. */
    val first: Boolean,
    /** First sync: older lines the app does not have are left out; null = the whole history is read. */
    val since: LocalDate?,
    val read: Int,
    /** Lines that become operations, oldest first. */
    val newLines: List<MoneyPreviewLine>,
    /** Lines recognised as operations already in the app. */
    val matched: Int,
    /** Lines the app does not have, older than [since]: left out. */
    val leftOut: Int,
    /** Lines recorded earlier whose date or amount was changed in Money since; the operation is not touched. */
    val changed: List<MoneyPreviewLine>,
)

/**
 * Synchronisation from a Microsoft Money file, uploaded or placed in the server's folder ([AppProperties.BankSync.moneyPath]).
 *
 * The file always holds the whole history, so each line is looked at once and remembered (money_line). The first
 * sync of an account pairs the file with the operations of the position; what is left is recorded from [Linked.historyFrom]
 * on, by default the position's last operation, and left out before. Later syncs only record lines never seen, whatever
 * their date. Operations already in the app are never changed.
 */
@Service
class MoneySyncService(
    private val jdbc: JdbcClient,
    private val props: AppProperties,
    private val crypto: Crypto,
    private val mapper: ObjectMapper,
    private val bank: BankSyncService,
    private val syncLog: SyncLog,
    private val operations: OperationService,
    private val positions: PositionService,
    private val permissions: PermissionService,
    private val lists: ListService,
    private val importedCategories: ImportedCategories,
    private val tx: TransactionTemplate,
) {
    private val folder: Path? = props.bankSync.moneyPath.ifBlank { null }?.let(Path::of)

    fun files(ws: Ws): List<MoneyFileInfo> {
        ws.requireAdmin()
        return moneyFiles().map { MoneyFileInfo(it.name, it.fileSize(), it.getLastModifiedTime().toInstant()) }
    }

    private fun moneyFiles(): List<Path> {
        if (folder?.isDirectory() != true) return emptyList()
        return Files.list(folder).use { s -> s.filter { it.isRegularFile() && it.extension.equals("mny", true) }.toList() }.sortedBy { it.name.lowercase() }
    }

    /** Where the file is read: a name listed in the folder, never a path given by the browser. */
    private fun inFolder(file: String): () -> InputStream {
        val path = moneyFiles().firstOrNull { it.name == file } ?: throw BadRequestException("money_no_file", "$file is not in the server's Money folder")
        return { Files.newInputStream(path) }
    }

    private fun read(source: () -> InputStream, password: String, excluded: List<String>): List<MoneyAccount> =
        try {
            MoneyFile.read(source, password, excluded)
        } catch (e: MoneyPasswordException) {
            throw BadRequestException("money_password", "Wrong Money password")
        } catch (e: MoneyFileException) {
            throw BadRequestException("money_unreadable", e.message ?: "Unreadable Money file")
        }

    /** What the page needs to know; `stored` tells whether an uploaded file is on the server. */
    private fun settings(c: Stored) = mapper.writeValueAsString(
        mapOf(
            "module" to MODULE,
            "fields" to mapOf(
                "file" to c.file, "excluded" to c.excluded.joinToString("\n"), "source" to if (c.uploaded) "UPLOAD" else "FOLDER",
                "keepFile" to c.keepFile.toString(), "stored" to c.stored.toString(),
            ),
        ),
    )

    private fun clean(excluded: List<String>) = excluded.map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    /** Reads the file once to check the password, then lists its accounts; nothing is recorded until they are linked. */
    fun create(ws: Ws, req: MoneyConnectionRequest, upload: MultipartFile? = null): MoneyConnectionId {
        ws.requireAdmin()
        val c = Stored(fileName(upload) ?: req.file.orEmpty(), req.password.orEmpty(), clean(req.excluded), upload != null, req.keepFile, upload != null)
        val accounts = read(if (upload != null) upload::getInputStream else inFolder(c.file), c.password, c.excluded)
        return tx.execute {
            val id = jdbc.sql(
                """insert into bank_connection (workspace_id, name, connector, institution, status, settings, secret, created_by, updated_by)
                   values (?, 'Microsoft Money', 'MONEY', ?, 'OK', ?::jsonb, ?, ?, ?) returning bank_connection_id""",
            ).args(ws.workspaceId, MODULE, settings(c), crypto.encrypt(c.password).toByteArray(), ws.actor, ws.actor)
                .query(Long::class.java).single()
            upload?.let { store(id, it) }
            saveAccounts(ws, id, accounts)
            MoneyConnectionId(id)
        }!!
    }

    /** Changes the password, the accounts left out, the file of the folder or what happens to an uploaded file. */
    fun update(ws: Ws, connectionId: Long, req: MoneyConnectionRequest) {
        ws.requireAdmin()
        val before = load(ws, connectionId)
        var c = before.copy(
            file = if (before.uploaded) before.file else req.file ?: before.file, password = req.password?.takeIf { it.isNotEmpty() } ?: before.password,
            excluded = clean(req.excluded), keepFile = before.uploaded && req.keepFile,
        )
        // Without a file on the server, the password is checked with the next one sent.
        val accounts = if (c.uploaded && !c.stored) null else read(source(connectionId, c), c.password, c.excluded)
        tx.executeWithoutResult {
            // A file kept until now and already synchronised has no reason to stay.
            if (before.keepFile && !c.keepFile && c.stored && synchronised(connectionId)) { discard(connectionId); c = c.copy(stored = false) }
            save(ws, connectionId, c)
            // Accounts excluded from now on disappear from the app; operations recorded from them stay.
            jdbc.sql("select external_account_id, label from external_account where bank_connection_id = ?").args(connectionId)
                .query { rs, _ -> rs.getLong(1) to rs.getString(2).orEmpty() }.list()
                .filter { MoneyFile.isExcluded(it.second, c.excluded) }
                .forEach { jdbc.sql("delete from external_account where external_account_id = ?").args(it.first).update() }
            accounts?.let { saveAccounts(ws, connectionId, it) }
        }
    }

    /** Replaces the uploaded file, once it is known to open with the stored password. */
    fun upload(ws: Ws, connectionId: Long, file: MultipartFile) {
        ws.requireAdmin()
        val c = load(ws, connectionId)
        if (!c.uploaded) throw BadRequestException("money_folder", "This connection reads the server's Money folder")
        val accounts = read(file::getInputStream, c.password, c.excluded)
        tx.executeWithoutResult {
            store(connectionId, file)
            save(ws, connectionId, c.copy(file = fileName(file)!!, stored = true))
            saveAccounts(ws, connectionId, accounts)
        }
    }

    /** Deletes the uploaded file from the server; the connection and what was recorded stay. */
    fun deleteFile(ws: Ws, connectionId: Long) {
        ws.requireAdmin()
        val c = load(ws, connectionId)
        tx.executeWithoutResult { discard(connectionId); save(ws, connectionId, c.copy(stored = false)) }
    }

    /** The name only: some browsers send a path. */
    private fun fileName(upload: MultipartFile?): String? =
        upload?.let { (it.originalFilename ?: "").substringAfterLast('/').substringAfterLast('\\').take(200).ifBlank { "money.mny" } }

    private fun store(connectionId: Long, upload: MultipartFile) {
        jdbc.sql(
            """insert into money_upload (bank_connection_id, content) values (?, ?)
               on conflict (bank_connection_id) do update set content = excluded.content, uploaded_at = now()""",
        ).args(connectionId, crypto.encrypt(upload.bytes)).update()
    }

    private fun discard(connectionId: Long) = jdbc.sql("delete from money_upload where bank_connection_id = ?").args(connectionId).update()

    private fun synchronised(connectionId: Long): Boolean = jdbc.sql(
        "select count(*) from bank_connection c join money_upload u on u.bank_connection_id = c.bank_connection_id where c.bank_connection_id = ? and c.last_sync_at > u.uploaded_at",
    ).args(connectionId).query(Long::class.java).single() > 0

    private fun save(ws: Ws, connectionId: Long, c: Stored) {
        jdbc.sql("update bank_connection set settings = ?::jsonb, secret = ?, status = 'OK', updated_at = now(), updated_by = ? where bank_connection_id = ? and workspace_id = ?")
            .args(settings(c), crypto.encrypt(c.password).toByteArray(), ws.actor, connectionId, ws.workspaceId).update()
    }

    private fun source(connectionId: Long, c: Stored): () -> InputStream {
        if (!c.uploaded) return inFolder(c.file)
        val content = jdbc.sql("select content from money_upload where bank_connection_id = ?").args(connectionId).query(ByteArray::class.java).optional()
            .orElseThrow { BadRequestException("money_upload_needed", "Send the Money file again: the last one was deleted from the server") }
        return { crypto.decrypt(content).inputStream() }
    }

    private fun saveAccounts(ws: Ws, connectionId: Long, accounts: List<MoneyAccount>) {
        val known = jdbc.sql("select external_id from external_account where bank_connection_id = ?").args(connectionId).query(String::class.java).set()
        val today = LocalDate.now()
        bank.saveAccounts(ws.workspaceId, connectionId, accounts.map { WoobAccount(it.id.toString(), it.name, it.kind, it.currency, it.balance(today), null) })
        accounts.filter { it.closed && it.id.toString() !in known }.forEach {
            jdbc.sql("update external_account set ignored = true where bank_connection_id = ? and external_id = ?").args(connectionId, it.id.toString()).update()
        }
    }

    private data class Stored(
        val file: String, val password: String, val excluded: List<String>,
        /** Sent from the browser rather than read in the server's folder; [stored]: it is on the server now. */
        val uploaded: Boolean, val keepFile: Boolean, val stored: Boolean,
    )

    private fun load(ws: Ws, connectionId: Long): Stored =
        jdbc.sql(
            """select c.settings->'fields'->>'file', c.settings->'fields'->>'excluded', c.secret, c.settings->'fields'->>'source' = 'UPLOAD',
                      c.settings->'fields'->>'keepFile' = 'true', u.bank_connection_id is not null
               from bank_connection c left join money_upload u on u.bank_connection_id = c.bank_connection_id
               where c.bank_connection_id = ? and c.workspace_id = ? and c.connector = 'MONEY'""",
        ).args(connectionId, ws.workspaceId)
            .query { rs, _ ->
                Stored(rs.getString(1), crypto.decrypt(String(rs.getBytes(3))), clean(rs.getString(2).orEmpty().lines()), rs.getBoolean(4), rs.getBoolean(5), rs.getBoolean(6))
            }.optional().orElseThrow { NotFoundException("Money connection") }

    /** Changes where the first sync of an account starts; null = the default. */
    fun readFrom(ws: Ws, externalAccountId: Long, date: LocalDate?) {
        ws.requireAdmin()
        val n = jdbc.sql(
            """update external_account e set history_from = ?, updated_at = now(), updated_by = ? from bank_connection c
               where c.bank_connection_id = e.bank_connection_id and c.connector = 'MONEY' and e.synced_until is null and e.external_account_id = ? and e.workspace_id = ?""",
        ).args(date, ws.actor, externalAccountId, ws.workspaceId).update()
        if (n == 0) throw NotFoundException("Money account")
    }

    private data class Linked(
        val id: Long, val externalId: String, val label: String?, val currency: String?, val positionId: Long,
        val synced: Boolean, val historyFrom: LocalDate?, val reconcilePending: Boolean,
    )

    private class Plan(
        val account: Linked, val source: MoneyAccount, val hashes: List<String>, val since: LocalDate?,
        /** Indexes in the account's lines: to record, recognised (with the operation), left out, changed in Money. */
        val create: List<Int>, val matched: Map<Int, Long>, val leftOut: List<Int>, val changed: List<Int>,
    ) {
        private fun view(i: Int) = source.lines[i].let { MoneyPreviewLine(it.date, it.amount, it.label) }
        fun view() = MoneyAccountPlan(
            account.id, account.label, account.currency, !account.synced, since.takeIf { !account.synced }, source.lines.size,
            create.map(::view), matched.size, leftOut.size, changed.map(::view),
        )
    }

    private fun plan(ws: Ws, a: Linked, source: MoneyAccount): Plan {
        val lines = source.lines.map { IncomingLine(it.date, it.amount, it.label, null) }
        val hashes = Dedup.hashes(lines)
        val known = jdbc.sql("select line_id, line_date, amount from money_line where external_account_id = ?").args(a.id)
            .query { rs, _ -> rs.getLong(1) to (rs.getObject(2, LocalDate::class.java) to rs.getBigDecimal(3)) }.list().toMap()
        val (seen, unseen) = lines.indices.partition { source.lines[it].id in known }
        val changed = seen.filter { i -> known.getValue(source.lines[i].id).let { (d, m) -> d != lines[i].date || m.compareTo(lines[i].amount) != 0 } }

        // Operations no Money line stands for yet. Their bank ids mean nothing here: Money has its own.
        val taken = jdbc.sql("select l.operation_id from money_line l join operation o on o.operation_id = l.operation_id where o.position_id = ?")
            .args(a.positionId).query(Long::class.java).set()
        val free = syncLog.existingLines(ws, a.positionId).filter { it.operationId !in taken }.map { it.copy(externalId = null) }
        val matched = LinkedHashMap<Int, Long>()
        Dedup.match(unseen.map { lines[it] }, unseen.map { hashes[it] }, free).forEachIndexed { n, m -> if (m != null) matched[unseen[n]] = m.operationId }
        var since: LocalDate? = null
        if (!a.synced) {
            matched += redated(lines, unseen.filter { it !in matched }, free.filter { it.operationId !in matched.values })
            since = a.historyFrom ?: free.map { it.date }.filter { !it.isAfter(LocalDate.now()) }.maxOrNull()
        }
        val (leftOut, create) = unseen.filter { it !in matched }.partition { since != null && lines[it].date < since }
        return Plan(a, source, hashes, since, create, matched, leftOut, changed)
    }

    /** Operations whose date was changed by hand in the app: same amount, up to [REDATED_DAYS] days apart, closest first. */
    private fun redated(lines: List<IncomingLine>, left: List<Int>, free: List<ExistingLine>): Map<Int, Long> {
        val byAmount = free.groupBy { it.amount.stripTrailingZeros() }
        val pairs = left.flatMap { i ->
            byAmount[lines[i].amount.stripTrailingZeros()].orEmpty().map { Triple(i, it.operationId, abs(ChronoUnit.DAYS.between(it.date, lines[i].date))) }
        }.filter { it.third <= REDATED_DAYS }.sortedBy { it.third }
        val result = LinkedHashMap<Int, Long>()
        val used = HashSet<Long>()
        for ((i, op, _) in pairs) if (i !in result && used.add(op)) result[i] = op
        return result
    }

    private fun linked(ws: Ws, connectionId: Long): List<Linked> =
        jdbc.sql(
            """select external_account_id, external_id, label, currency, position_id, synced_until is not null, history_from, reconcile_pending
               from external_account where bank_connection_id = ? and position_id is not null and not ignored order by label, external_account_id""",
        ).args(connectionId).query { rs, _ ->
            Linked(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getLong(5), rs.getBoolean(6), rs.getObject(7, LocalDate::class.java), rs.getBoolean(8))
        }.list().onEach { permissions.requireWritePosition(ws, it.positionId) }

    /** What [sync] would do, without recording anything. */
    fun preview(ws: Ws, connectionId: Long): List<MoneyAccountPlan> {
        ws.requireAdmin()
        val stored = load(ws, connectionId)
        val accounts = read(source(connectionId, stored), stored.password, stored.excluded).associateBy { it.id.toString() }
        return linked(ws, connectionId).mapNotNull { a -> accounts[a.externalId]?.let { plan(ws, a, it).view() } }
    }

    /** Reads the file and records the new lines of the linked accounts. */
    fun sync(ws: Ws, connectionId: Long): SyncResult {
        ws.requireAdmin()
        val stored = load(ws, connectionId)
        val accounts = read(source(connectionId, stored), stored.password, stored.excluded)
        tx.executeWithoutResult { saveAccounts(ws, connectionId, accounts) }
        val byId = accounts.associateBy { it.id.toString() }
        val linked = linked(ws, connectionId)
        var read = 0; var created = 0; var matched = 0; var changedCount = 0
        val errors = mutableListOf<String>()
        for (a in linked) {
            val source = byId[a.externalId]
            if (source == null) { errors += "${a.label}: no longer in the Money file"; continue }
            val runId = syncLog.startRun(ws, connectionId, a.positionId, stored.file)
            try {
                // One transaction per account: operations and the lines they come from go together, so a failure leaves nothing half done.
                val plan = tx.execute { plan(ws, a, source).also { apply(ws, it, runId) } }!!
                if (a.reconcilePending) bank.firstOpeningBalance(ws, a.id, a.positionId, source.balance(LocalDate.now()))
                val changed = plan.changed.map { source.lines[it] }
                syncLog.finishRun(runId, RunCounts(source.lines.size, plan.create.size, plan.matched.size), true, changed.takeIf { it.isNotEmpty() }?.let { c ->
                    "Changed in Money, not in the app: " + c.joinToString(", ") { "${it.date} ${it.amount.toPlainString()}" }
                })
                read += source.lines.size; created += plan.create.size; matched += plan.matched.size; changedCount += changed.size
            } catch (e: Exception) {
                syncLog.finishRun(runId, RunCounts(0, 0, 0), false, e.message)
                errors += "${a.label}: ${e.message ?: e.javaClass.simpleName}"
            }
        }
        bank.status(connectionId, if (errors.isEmpty()) "OK" else "ERROR", errors.firstOrNull(), null, synced = true)
        // The file goes once it was of use to a linked account (its balance at least) and everything is recorded.
        val used = jdbc.sql("select count(*) from external_account where bank_connection_id = ? and account_id is not null and not ignored")
            .args(connectionId).query(Long::class.java).single() > 0
        if (stored.uploaded && !stored.keepFile && used && errors.isEmpty()) deleteFile(ws, connectionId)
        return SyncResult(linked.size, created, matched, errors, read = read, changed = changedCount)
    }

    private fun apply(ws: Ws, plan: Plan, runId: Long) {
        val a = plan.account
        val lines = plan.source.lines
        val types = lists.values(ws.workspaceId, "OPERATION_TYPE").associateBy { it.code }
        val categorised = positions.find(ws.workspaceId, a.positionId).categoriesEnabled
        val cache = mutableMapOf<String, Long>()
        for ((i, operationId) in plan.matched) {
            syncLog.tag(ws, a.positionId, operationId, null, plan.hashes[i], lines[i].label, null)
            remember(a.id, lines[i], operationId)
        }
        for (i in plan.create) {
            val l = lines[i]
            val comment = listOfNotNull(l.memo, l.transfer ?: l.category.takeIf { !categorised }).joinToString(" · ").ifEmpty { null }
            val op = operations.create(
                ws,
                OperationRequest(
                    a.positionId, l.date, null, types.getValue(typeOf(l)).listValueId, l.amount, payee = l.payee,
                    comment = comment ?: "Money".takeIf { l.payee == null },
                    splits = if (categorised) importedCategories.splits(ws, l.amount, l.category, l.splits, cache) else null,
                ),
                "SYNC", null,
            ).first()
            syncLog.tag(ws, a.positionId, op.operationId, null, plan.hashes[i], l.label, runId)
            remember(a.id, l, op.operationId)
        }
        for (i in plan.leftOut) remember(a.id, lines[i], null)
        for (i in plan.changed) {
            jdbc.sql("update money_line set line_date = ?, amount = ? where external_account_id = ? and line_id = ?").args(lines[i].date, lines[i].amount, a.id, lines[i].id).update()
        }
        jdbc.sql("update external_account set synced_until = current_date, updated_at = now() where external_account_id = ?").args(a.id).update()
    }

    private fun remember(externalAccountId: Long, l: MoneyLine, operationId: Long?) {
        jdbc.sql("insert into money_line (external_account_id, line_id, line_date, amount, operation_id) values (?, ?, ?, ?, ?)")
            .args(externalAccountId, l.id, l.date, l.amount, operationId).update()
    }

    companion object {
        const val MODULE = "money"
        const val REDATED_DAYS = 60L
        private val INTEREST = Regex("\\b(interets?|interest)\\b")

        /** Interest is recognised by its Money category; anything else is a deposit or a withdrawal. */
        fun typeOf(l: MoneyLine): String = when {
            l.amount.signum() > 0 && l.category?.let { INTEREST.containsMatchIn(Parsers.normalise(it)) } == true -> OpType.INTEREST
            l.amount.signum() > 0 -> OpType.DEPOSIT
            else -> OpType.WITHDRAWAL
        }
    }
}

@RestController
@RequestMapping("/api/v1/money-sync")
class MoneySyncController(private val service: MoneySyncService) {
    /** The Money files found in the server's folder. */
    @GetMapping("/files")
    fun files(ws: Ws) = service.files(ws)

    @PostMapping("/connections", consumes = [MediaType.APPLICATION_JSON_VALUE])
    fun create(ws: Ws, @RequestBody req: MoneyConnectionRequest) = service.create(ws, req)

    /** Same, with the file sent by the browser; `settings` is a JSON part. */
    @PostMapping("/connections", consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    fun createWithFile(ws: Ws, @RequestPart("settings") req: MoneyConnectionRequest, @RequestPart("file") file: MultipartFile) = service.create(ws, req, file)

    /** Sends a newer file, read at the next sync. */
    @PutMapping("/connections/{id}/file", consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun upload(ws: Ws, @PathVariable id: Long, @RequestPart("file") file: MultipartFile) = service.upload(ws, id, file)

    @DeleteMapping("/connections/{id}/file")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteFile(ws: Ws, @PathVariable id: Long) = service.deleteFile(ws, id)

    @PutMapping("/connections/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun update(ws: Ws, @PathVariable id: Long, @RequestBody req: MoneyConnectionRequest) = service.update(ws, id, req)

    /** What a sync would record, account by account. */
    @GetMapping("/connections/{id}/preview")
    fun preview(ws: Ws, @PathVariable id: Long) = service.preview(ws, id)

    @PostMapping("/connections/{id}/sync")
    fun sync(ws: Ws, @PathVariable id: Long) = service.sync(ws, id)

    /** First day to record for an account not synchronised yet; the linking and creation of accounts are those of the banks. */
    @PutMapping("/accounts/{id}/read-from")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun readFrom(ws: Ws, @PathVariable id: Long, @RequestBody req: ReadFrom) = service.readFrom(ws, id, req.date)
}
