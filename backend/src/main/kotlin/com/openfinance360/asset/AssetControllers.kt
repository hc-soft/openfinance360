package com.openfinance360.asset

import com.openfinance360.history.RecomputeQueue
import com.openfinance360.security.Ws
import jakarta.validation.Valid
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate

data class BackfillRequest(val from: LocalDate, val to: LocalDate)

@RestController
@RequestMapping("/api/v1/assets")
class AssetController(private val assets: AssetService, private val prices: PriceService, private val job: PriceJob) {
    @GetMapping
    fun list(ws: Ws) = assets.list(ws.workspaceId)

    @GetMapping("/sources")
    fun sources() = PRICE_SOURCES

    /** Price change of every asset since [from] (the period's baseline date; none = since the first price). */
    @GetMapping("/price-changes")
    fun priceChanges(ws: Ws, @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) from: LocalDate?) =
        prices.changes(ws.workspaceId, from)

    @GetMapping("/{id}")
    fun get(ws: Ws, @PathVariable id: Long) = assets.get(ws.workspaceId, id)

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun create(ws: Ws, @Valid @RequestBody req: AssetRequest) = assets.create(ws, req)

    @PutMapping("/{id}")
    fun update(ws: Ws, @PathVariable id: Long, @Valid @RequestBody req: AssetRequest) = assets.update(ws, id, req)

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(ws: Ws, @PathVariable id: Long) = assets.delete(ws, id)

    @GetMapping("/{id}/prices")
    fun prices(ws: Ws, @PathVariable id: Long) = prices.list(ws.workspaceId, PriceFilter(assetId = id, limit = 5000))

    @PostMapping("/{id}/backfill")
    fun backfill(ws: Ws, @PathVariable id: Long, @RequestBody req: BackfillRequest) = mapOf("prices" to job.backfill(ws, id, req.from, req.to))
}

@RestController
@RequestMapping("/api/v1/prices")
class PriceController(private val prices: PriceService) {
    @GetMapping
    fun list(
        ws: Ws,
        @RequestParam(required = false) assetId: Long?,
        @RequestParam(required = false) isin: String?,
        @RequestParam(required = false) priceKey: String?,
        @RequestParam(required = false) source: String?,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) from: LocalDate?,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) to: LocalDate?,
        @RequestParam(defaultValue = "500") limit: Int,
    ) = prices.list(ws.workspaceId, PriceFilter(assetId, isin?.ifBlank { null }, priceKey?.ifBlank { null }, source?.ifBlank { null }, from, to, limit))

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun create(ws: Ws, @RequestBody req: PriceRequest) = prices.saveManual(ws, null, req)

    @PutMapping("/{id}")
    fun update(ws: Ws, @PathVariable id: Long, @RequestBody req: PriceRequest) = prices.saveManual(ws, id, req)

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(ws: Ws, @PathVariable id: Long) = prices.delete(ws, id)
}
