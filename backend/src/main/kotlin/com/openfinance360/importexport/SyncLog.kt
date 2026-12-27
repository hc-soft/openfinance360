package com.openfinance360.importexport

import com.openfinance360.common.args
import com.openfinance360.security.Ws
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service

/** What a file import did, written to sync_run. */
data class RunCounts(val read: Int, val created: Int, val linked: Int) {
    val skipped get() = (read - created - linked).coerceAtLeast(0)
}

/** Lines known by their identity only (fingerprint, or institution id and amount), never by a resembling amount or date. */
class KnownLines(lines: List<ExistingLine>) {
    private val hashes = lines.mapNotNull { it.importHash }.toSet()
    private val ids = lines.filter { it.externalId != null }.groupBy { it.externalId }
    fun has(line: IncomingLine, hash: String): Boolean =
        hash in hashes || (line.externalId != null && ids[line.externalId].orEmpty().any { it.amount.compareTo(line.amount) == 0 })
}

/**
 * Bank synchronisation bookkeeping shared by file imports and, later, bank connectors: the log of runs,
 * the operations already on a position, and the institution accounts recognised in files.
 */
@Service
class SyncLog(private val jdbc: JdbcClient) {
    /** Operations of the position with what duplicate detection needs. */
    fun existingLines(ws: Ws, positionId: Long): List<ExistingLine> =
        jdbc.sql("select operation_id, operation_date, amount, external_id, import_hash from operation where workspace_id = ? and position_id = ? order by operation_date, operation_id")
            .args(ws.workspaceId, positionId)
            .query { rs, _ -> ExistingLine(rs.getLong(1), rs.getObject(2, java.time.LocalDate::class.java), rs.getBigDecimal(3), rs.getString(4), rs.getString(5)) }
            .list()

    /** Bank lines already recorded on the other positions of the position's account. */
    fun knownElsewhere(ws: Ws, positionId: Long): KnownLines =
        KnownLines(
            jdbc.sql(
                """select o.operation_id, o.operation_date, o.amount, o.external_id, o.import_hash from operation o
                   join position p on p.position_id = o.position_id join position self on self.account_id = p.account_id
                   where o.workspace_id = ? and self.position_id = ? and p.position_id <> ? and (o.external_id is not null or o.import_hash is not null)""",
            ).args(ws.workspaceId, positionId, positionId)
                .query { rs, _ -> ExistingLine(rs.getLong(1), rs.getObject(2, java.time.LocalDate::class.java), rs.getBigDecimal(3), rs.getString(4), rs.getString(5)) }
                .list(),
        )

    /** Records a file import and returns its id. */
    fun fileRun(ws: Ws, positionId: Long, fileName: String, counts: RunCounts): Long =
        jdbc.sql(
            """insert into sync_run (workspace_id, position_id, kind, file_name, finished_at, read_count, created_count, linked_count, skipped_count, created_by, updated_by)
               values (?, ?, 'FILE', ?, now(), ?, ?, ?, ?, ?, ?) returning sync_run_id""",
        ).args(ws.workspaceId, positionId, fileName.take(255), counts.read, counts.created, counts.linked, counts.skipped, ws.actor, ws.actor)
            .query(Long::class.java).single()

    /** Stores the institution's identifiers on an operation of the position; ids already there are kept. */
    fun tag(ws: Ws, positionId: Long, operationId: Long, externalId: String?, importHash: String?, bankLabel: String?, runId: Long?): Boolean =
        jdbc.sql(
            """update operation set external_id = coalesce(external_id, ?), import_hash = coalesce(import_hash, ?), bank_label = coalesce(bank_label, ?),
               sync_run_id = coalesce(sync_run_id, ?), updated_at = now(), updated_by = ?
               where operation_id = ? and position_id = ? and workspace_id = ?""",
        ).args(externalId?.take(100), importHash, bankLabel?.take(500), runId, ws.actor, operationId, positionId, ws.workspaceId).update() == 1

    /** The position an institution account was imported into last time, if any. */
    fun positionForFileAccount(ws: Ws, accountRef: String): Long? =
        jdbc.sql(
            """select e.position_id from external_account e join bank_connection c on c.bank_connection_id = e.bank_connection_id
               where c.workspace_id = ? and c.connector = 'FILE' and e.external_id = ? and e.position_id is not null and not e.ignored""",
        ).args(ws.workspaceId, accountRef.take(100)).query(Long::class.java).optional().orElse(null)

    /** Remembers that the institution account [accountRef] goes into [positionId]. */
    fun rememberFileAccount(ws: Ws, accountRef: String, positionId: Long) {
        val connectionId = jdbc.sql("select bank_connection_id from bank_connection where workspace_id = ? and connector = 'FILE' order by bank_connection_id limit 1")
            .args(ws.workspaceId).query(Long::class.java).optional().orElseGet {
                jdbc.sql("insert into bank_connection (workspace_id, name, connector, created_by, updated_by) values (?, 'Files', 'FILE', ?, ?) returning bank_connection_id")
                    .args(ws.workspaceId, ws.actor, ws.actor).query(Long::class.java).single()
            }
        jdbc.sql(
            """insert into external_account (workspace_id, bank_connection_id, external_id, position_id, created_by, updated_by) values (?, ?, ?, ?, ?, ?)
               on conflict (bank_connection_id, external_id) do update set position_id = excluded.position_id, updated_at = now(), updated_by = excluded.updated_by""",
        ).args(ws.workspaceId, connectionId, accountRef.take(100), positionId, ws.actor, ws.actor).update()
    }

    /** Opens a run of a bank connector; [finishRun] records what it did. */
    fun startRun(ws: Ws, connectionId: Long, positionId: Long?, fileName: String? = null): Long =
        jdbc.sql(
            """insert into sync_run (workspace_id, bank_connection_id, position_id, kind, file_name, created_by, updated_by)
               values (?, ?, ?, 'SYNC', ?, ?, ?) returning sync_run_id""",
        ).args(ws.workspaceId, connectionId, positionId, fileName?.take(255), ws.actor, ws.actor).query(Long::class.java).single()

    fun finishRun(runId: Long, counts: RunCounts, success: Boolean, message: String?) {
        jdbc.sql(
            """update sync_run set finished_at = now(), read_count = ?, created_count = ?, linked_count = ?, skipped_count = ?,
               success = ?, message = ?, updated_at = now() where sync_run_id = ?""",
        ).args(counts.read, counts.created, counts.linked, counts.skipped, success, message?.take(2000), runId).update()
    }
}
