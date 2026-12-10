package com.openfinance360.importexport

import com.openfinance360.account.AccountService
import com.openfinance360.account.PositionService
import com.openfinance360.asset.AssetService
import com.openfinance360.asset.PriceFilter
import com.openfinance360.asset.PriceService
import com.openfinance360.calc.OpType
import com.openfinance360.common.BadRequestException
import com.openfinance360.common.args
import com.openfinance360.list.ListService
import com.openfinance360.operation.OperationFilter
import com.openfinance360.operation.OperationRequest
import com.openfinance360.operation.OperationService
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
    val comment: String?, val duplicate: Boolean,
)
data class Preview(val fileName: String, val rows: List<PreviewRow>)
data class ConfirmImport(val positionId: Long, val fileName: String, val rows: List<PreviewRow>)
data class SavedMapping(val institution: String, val mapping: CsvMapping)

@RestController
@RequestMapping("/api/v1/import")
class ImportController(
    private val permissions: PermissionService,
    private val lists: ListService,
    private val operations: OperationService,
    private val jdbc: JdbcClient,
    private val mapper: ObjectMapper,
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
        val existing = operations.list(ws, OperationFilter(positionId = positionId, limit = 10000)).map { it.operationDate to it.amount.stripTrailingZeros() }.toMutableList()
        return Preview(file.originalFilename ?: "import", rows.map { r ->
            val type = r.typeCode?.let { t -> types.firstOrNull { v -> v.code.equals(t, true) || v.labels.values.any { it.equals(t, true) } } }
                ?: types.first { it.code == if (r.amount.signum() >= 0) OpType.DEPOSIT else OpType.WITHDRAWAL }
            val key = r.date to r.amount.stripTrailingZeros()
            val dup = existing.remove(key)
            PreviewRow(r.date, r.amount, r.quantity, type.listValueId, type.code, r.comment, dup)
        })
    }

    @PostMapping("/confirm")
    @Transactional
    fun confirm(ws: Ws, @RequestBody req: ConfirmImport): Map<String, Int> {
        permissions.requireWritePosition(ws, req.positionId)
        var n = 0
        for (r in req.rows) {
            operations.create(ws, OperationRequest(req.positionId, r.date, null, r.operationTypeId, r.amount, r.quantity, comment = r.comment ?: "import"), "IMPORT", req.fileName)
            n++
        }
        return mapOf("created" to n)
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
        listOf("operation_id", "account", "asset", "operation_date", "value_date", "type", "amount", "quantity", "unit_price", "fees", "transfer_id", "comment", "source"),
        operations.list(ws, OperationFilter(limit = 10000)).map {
            listOf(it.operationId, it.accountName, it.assetCode, it.operationDate, it.valueDate, it.operationTypeCode, it.amount.toPlainString(),
                it.quantity?.toPlainString(), it.unitPrice?.toPlainString(), it.fees?.toPlainString(), it.transferId, it.comment, it.source)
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
