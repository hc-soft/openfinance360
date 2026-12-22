package com.openfinance360.importexport

import com.openfinance360.account.AccountService
import com.openfinance360.account.PositionService
import com.openfinance360.asset.AssetService
import com.openfinance360.asset.PriceFilter
import com.openfinance360.asset.PriceService
import com.openfinance360.calc.OpType
import com.openfinance360.category.CategoryKind
import com.openfinance360.category.OperationCategoryService
import com.openfinance360.common.BadRequestException
import com.openfinance360.common.args
import com.openfinance360.list.ListService
import com.openfinance360.operation.OperationFilter
import com.openfinance360.operation.OperationRequest
import com.openfinance360.operation.OperationService
import com.openfinance360.operation.SplitRequest
import com.openfinance360.security.PermissionService
import com.openfinance360.security.Ws
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RequestPart
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile
import tools.jackson.databind.ObjectMapper
import java.math.BigDecimal
import java.nio.charset.Charset
import java.time.LocalDate

data class PreviewRow(
    val date: LocalDate, val amount: BigDecimal, val quantity: BigDecimal?, val operationTypeId: Long, val operationTypeCode: String,
    val comment: String?,
    /** A certain duplicate (same id, fingerprint, or same day and amount): not imported by default. */
    val duplicate: Boolean,
    val externalId: String? = null,
    val importHash: String? = null,
    /** The label as read from the file, kept on the operation even if the comment is edited later. */
    val bankLabel: String? = null,
    /** How the line matched an existing operation (MatchKind), or null for a new line. */
    val match: String? = null,
    val matchedOperationId: Long? = null,
    val matchedDate: LocalDate? = null,
    /** On confirm: IMPORT (default) creates the operation, LINK stores the line's ids on the matched one. */
    val action: String? = null,
    /** QIF category ("Category:Subcategory") of a line that is not split. */
    val category: String? = null,
    /** QIF split lines. */
    val splits: List<ParsedSplit>? = null,
    val payee: String? = null,
)
data class Preview(
    val fileName: String, val rows: List<PreviewRow>,
    /** The institution account number found in the file (OFX ACCTID). */
    val accountRef: String? = null,
    /** The position that account was imported into last time, when it differs from the chosen one. */
    val mappedPositionId: Long? = null,
)
data class ConfirmImport(
    val positionId: Long, val fileName: String, val rows: List<PreviewRow>,
    val accountRef: String? = null,
    /** Lines in the file, for the import log (defaults to the lines sent). */
    val readCount: Int? = null,
    /**
     * Fill the categories of operations already recorded: a line that matched one (action LINK, or
     * CATEGORIZE for a line otherwise skipped) gives it its category lines when it has none.
     */
    val fillCategories: Boolean = false,
)
data class SavedMapping(val institution: String, val mapping: CsvMapping)

@RestController
@RequestMapping("/api/v1/import")
class ImportController(
    private val permissions: PermissionService,
    private val lists: ListService,
    private val operations: OperationService,
    private val jdbc: JdbcClient,
    private val mapper: ObjectMapper,
    private val syncLog: SyncLog,
    private val positions: PositionService,
    private val categories: OperationCategoryService,
) {
    /** Reads a file (CSV with a mapping, QIF, OFX/QFX) and flags operations that already exist. */
    @PostMapping("/preview", consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    fun preview(
        ws: Ws,
        @RequestPart("file") file: MultipartFile,
        @RequestParam positionId: Long,
        @RequestParam(defaultValue = "CSV") format: String,
        @RequestParam(required = false) mapping: String?,
        @RequestParam(defaultValue = "UTF-8") encoding: String,
        @RequestParam(defaultValue = "AUTO") dateOrder: String,
        @RequestParam(defaultValue = "MDY") ambiguousDateOrder: String,
    ): Preview {
        permissions.requireWritePosition(ws, positionId)
        val text = String(file.bytes, Charset.forName(encoding))
        val rows = try {
            when (format.uppercase()) {
                "CSV" -> Parsers.csv(text, mapping?.let { mapper.readValue(it, CsvMapping::class.java) } ?: CsvMapping())
                "QIF" -> Parsers.qif(
                    text,
                    runCatching { Parsers.DateOrder.valueOf(dateOrder.uppercase()) }.getOrDefault(Parsers.DateOrder.AUTO),
                    runCatching { Parsers.DateOrder.valueOf(ambiguousDateOrder.uppercase()) }.getOrDefault(Parsers.DateOrder.MDY),
                )
                "OFX", "QFX" -> Parsers.ofx(text)
                else -> throw BadRequestException("unknown_format", "Unknown format")
            }
        } catch (e: IllegalArgumentException) {
            throw BadRequestException("parse_error", e.message ?: "Unreadable file")
        } catch (e: IllegalStateException) {
            throw BadRequestException("parse_error", e.message ?: "Unreadable file")
        }
        val types = lists.values(ws.workspaceId, "OPERATION_TYPE")
        val incoming = rows.map { IncomingLine(it.date, it.amount, it.label, it.externalId) }
        val hashes = Dedup.hashes(incoming)
        val matches = Dedup.match(incoming, hashes, syncLog.existingLines(ws, positionId))
        val accountRef = if (format.uppercase() in setOf("OFX", "QFX")) Parsers.ofxAccountId(text) else null
        val mapped = accountRef?.let { syncLog.positionForFileAccount(ws, it) }
            ?.takeIf { it != positionId && runCatching { permissions.requireWritePosition(ws, it) }.isSuccess }
        return Preview(file.originalFilename ?: "import", rows.mapIndexed { i, r ->
            val type = r.typeCode?.let { t -> types.firstOrNull { v -> v.code.equals(t, true) || v.labels.values.any { it.equals(t, true) } } }
                ?: types.first { it.code == if (r.amount.signum() >= 0) OpType.DEPOSIT else OpType.WITHDRAWAL }
            val m = matches[i]
            PreviewRow(
                r.date, r.amount, r.quantity, type.listValueId, type.code, r.comment, m?.kind?.certain == true,
                r.externalId, hashes[i], r.label, m?.kind?.name, m?.operationId, m?.date,
                category = r.category, splits = r.splits.ifEmpty { null }, payee = r.payee,
            )
        }, accountRef, mapped)
    }

    /**
     * Creates the kept lines, or for a line the user recognised as an existing operation (LINK), stores the
     * line's ids on that operation so the next import of the same line is a certain duplicate.
     */
    @PostMapping("/confirm")
    @Transactional
    fun confirm(ws: Ws, @RequestBody req: ConfirmImport): Map<String, Int> {
        permissions.requireWritePosition(ws, req.positionId)
        val toLink = req.rows.filter { it.action.equals("LINK", true) && it.matchedOperationId != null }
        val toCategorise = req.rows.filter { it.action.equals("CATEGORIZE", true) && it.matchedOperationId != null }
        val toCreate = req.rows - toLink.toSet() - toCategorise.toSet()
        val runId = syncLog.fileRun(ws, req.positionId, req.fileName, RunCounts(maxOf(req.readCount ?: 0, req.rows.size), toCreate.size, toLink.size))
        for (r in toLink) {
            if (!syncLog.tag(ws, req.positionId, r.matchedOperationId!!, r.externalId, r.importHash, r.bankLabel, null)) {
                throw BadRequestException("unknown_operation", "The matched operation is not on this position")
            }
        }
        val categorised = positions.find(ws.workspaceId, req.positionId).categoriesEnabled
        val cache = mutableMapOf<String, Long>()
        for (r in toCreate) {
            val splits = if (categorised) importSplits(ws, r, cache) else null
            val created = operations.create(
                ws, OperationRequest(req.positionId, r.date, null, r.operationTypeId, r.amount, r.quantity, splits = splits,
                    payee = r.payee, comment = r.comment ?: "import".takeIf { r.payee.isNullOrBlank() }),
                "IMPORT", req.fileName,
            )
            syncLog.tag(ws, req.positionId, created.first().operationId, r.externalId, r.importHash, r.bankLabel, runId)
        }
        var categorisedCount = 0
        if (categorised && (req.fillCategories || toCategorise.isNotEmpty())) {
            for (r in (if (req.fillCategories) toLink else emptyList()) + toCategorise) {
                val splits = importSplits(ws, r, cache) ?: continue
                if (operations.get(ws, r.matchedOperationId!!).positionId != req.positionId) {
                    throw BadRequestException("unknown_operation", "The matched operation is not on this position")
                }
                if (operations.categoriseIfEmpty(ws, r.matchedOperationId, splits)) categorisedCount++
            }
        }
        req.accountRef?.let { syncLog.rememberFileAccount(ws, it, req.positionId) }
        return mapOf("created" to toCreate.size, "linked" to toLink.size, "categorised" to categorisedCount)
    }

    /**
     * Category lines of an imported line: its QIF splits (a remainder line keeps the total right when
     * the file's splits do not add up), else its single category. Missing categories are created, as
     * income for money in and expense for money out.
     */
    private fun importSplits(ws: Ws, r: PreviewRow, cache: MutableMap<String, Long>): List<SplitRequest>? {
        fun kind(a: BigDecimal) = if (a.signum() > 0) CategoryKind.INCOME else CategoryKind.EXPENSE
        val splits = r.splits.orEmpty()
        if (splits.isNotEmpty()) {
            val lines = splits.map { SplitRequest(it.category?.let { c -> categories.resolveQifField(ws, c, kind(it.amount), cache) }, it.amount, it.memo) }
            val rest = r.amount - splits.fold(BigDecimal.ZERO) { a, s -> a + s.amount }
            return if (rest.setScale(2, java.math.RoundingMode.HALF_EVEN).signum() == 0) lines else lines + SplitRequest(null, rest, null)
        }
        val c = r.category ?: return null
        return listOf(SplitRequest(categories.resolveQifField(ws, c, kind(r.amount), cache), null, null))
    }

    @GetMapping("/mappings")
    fun mappings(ws: Ws): List<SavedMapping> =
        jdbc.sql("select institution, mapping from import_mapping where workspace_id = ? order by institution").param(ws.workspaceId)
            .query { rs, _ -> SavedMapping(rs.getString(1), mapper.readValue(rs.getString(2), CsvMapping::class.java)) }.list()

    @PutMapping("/mappings")
    fun saveMapping(ws: Ws, @RequestBody m: SavedMapping): List<SavedMapping> {
        ws.requireNotReader()
        jdbc.sql(
            """insert into import_mapping (workspace_id, institution, mapping, created_by, updated_by) values (?, ?, ?::jsonb, ?, ?)
               on conflict (workspace_id, institution) do update set mapping = excluded.mapping, updated_at = now(), updated_by = excluded.updated_by""",
        ).args(ws.workspaceId, m.institution, mapper.writeValueAsString(m.mapping), ws.actor, ws.actor).update()
        return mappings(ws)
    }
}

@RestController
@RequestMapping("/api/v1/export")
class ExportController(
    private val accounts: AccountService,
    private val positions: PositionService,
    private val operations: OperationService,
    private val assets: AssetService,
    private val prices: PriceService,
    private val lists: ListService,
    private val mapper: ObjectMapper,
    private val categories: OperationCategoryService,
) {
    private fun csvCell(v: Any?): String {
        val s = v?.toString() ?: ""
        return if (s.any { it == ';' || it == '"' || it == '\n' }) "\"" + s.replace("\"", "\"\"") + "\"" else s
    }

    private fun csv(name: String, header: List<String>, rows: List<List<Any?>>): ResponseEntity<String> {
        val body = "﻿" + (listOf(header) + rows).joinToString("\r\n") { r -> r.joinToString(";") { csvCell(it) } }
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"$name\"")
            .contentType(MediaType("text", "csv", Charsets.UTF_8)).body(body)
    }

    @GetMapping("/operations.csv")
    fun operationsCsv(ws: Ws) = csv(
        "operations.csv",
        listOf("operation_id", "account", "asset", "operation_date", "value_date", "type", "amount", "quantity", "unit_price", "fees", "transfer_id", "comment", "source", "categories", "payee"),
        categories.list(ws.workspaceId).associate { it.categoryId to it.path }.let { paths ->
            operations.list(ws, OperationFilter(limit = 10000)).map {
                listOf(it.operationId, it.accountName, it.assetCode, it.operationDate, it.valueDate, it.operationTypeCode, it.amount.toPlainString(),
                    it.quantity?.toPlainString(), it.unitPrice?.toPlainString(), it.fees?.toPlainString(), it.transferId, it.comment, it.source,
                    // "Category:Subcategory=amount" per line, separated by " | ".
                    it.splits.joinToString(" | ") { s -> "${s.categoryId?.let(paths::get) ?: ""}=${s.amount.toPlainString()}" }, it.payee)
            }
        },
    )

    @GetMapping("/accounts.csv")
    fun accountsCsv(ws: Ws) = csv(
        "accounts.csv", listOf("account_id", "name", "holder", "institution", "type", "currency", "opening_date", "closed"),
        accounts.list(ws).map { listOf(it.accountId, it.name, it.holderName, it.institution, it.accountTypeCode, it.currency, it.openingDate, it.closed) },
    )

    @GetMapping("/positions.csv")
    fun positionsCsv(ws: Ws) = csv(
        "positions.csv", listOf("position_id", "account", "asset", "asset_class", "valuation_mode", "interest_method", "closed"),
        positions.visible(ws).map { listOf(it.positionId, it.accountName, it.assetCode, it.assetClassCode, it.valuationMode, it.interestMethod, it.closed) },
    )

    /** JSON export of everything the caller can see (the whole workspace for an admin: backup). */
    @GetMapping("/workspace.json")
    fun workspaceJson(ws: Ws): ResponseEntity<String> {
        val ps = positions.visible(ws)
        val assetIds = ps.map { it.assetId }.toSet()
        val data = linkedMapOf(
            "format" to "openfinance360-export-v1",
            "exportedAt" to java.time.OffsetDateTime.now().toString(),
            "lists" to lists.values(ws.workspaceId),
            "currencies" to lists.currencies(ws.workspaceId),
            "categories" to categories.list(ws.workspaceId),
            "accounts" to accounts.list(ws),
            "assets" to assets.list(ws.workspaceId).filter { ws.isAdmin || it.assetId in assetIds },
            "positions" to ps,
            "rates" to ps.flatMap { positions.rates(ws.workspaceId, it.positionId) },
            "prices" to assetIds.flatMap { prices.list(ws.workspaceId, PriceFilter(assetId = it, limit = 5000)) },
            "operations" to operations.list(ws, OperationFilter(limit = 10000)),
        )
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"openfinance360-export.json\"")
            .contentType(MediaType.APPLICATION_JSON).body(mapper.writerWithDefaultPrettyPrinter().writeValueAsString(data))
    }
}
