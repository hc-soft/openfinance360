package com.openfinance360.projection

import com.openfinance360.dashboard.ScopeParams
import com.openfinance360.security.Ws
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.math.BigDecimal

@RestController
class ProjectionController(private val projections: ProjectionService) {
    /** Projected wealth of the visible positions (dashboard filters apply), year by year, for the three scenarios. */
    @GetMapping("/api/v1/projection")
    fun project(
        ws: Ws,
        @ModelAttribute scope: ScopeParams,
        @RequestParam(defaultValue = "15") years: Int,
        @RequestParam(defaultValue = "true") recurring: Boolean,
        @RequestParam(required = false) monthlyAmount: BigDecimal?,
        @RequestParam(required = false) monthlyPositionId: Long?,
    ) = projections.project(ws, scope.scope(), ProjectionParams(years, recurring, monthlyAmount, monthlyPositionId))

    @GetMapping("/api/v1/assets/{id}/projection")
    fun get(ws: Ws, @PathVariable id: Long) = projections.get(ws.workspaceId, id)

    @PutMapping("/api/v1/assets/{id}/projection")
    fun save(ws: Ws, @PathVariable id: Long, @RequestBody req: AssetProjectionRequest) = projections.save(ws, id, req)

    @GetMapping("/api/v1/assets/{id}/projection/history")
    fun history(ws: Ws, @PathVariable id: Long) = projections.historicalReturn(ws, id)

    @PostMapping("/api/v1/assets/{id}/projection/rates")
    @ResponseStatus(HttpStatus.CREATED)
    fun addRate(ws: Ws, @PathVariable id: Long, @RequestBody req: ProjectionRateRequest) = projections.saveRate(ws, id, null, req)

    @PutMapping("/api/v1/assets/{id}/projection/rates/{rateId}")
    fun updateRate(ws: Ws, @PathVariable id: Long, @PathVariable rateId: Long, @RequestBody req: ProjectionRateRequest) =
        projections.saveRate(ws, id, rateId, req)

    @DeleteMapping("/api/v1/assets/{id}/projection/rates/{rateId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteRate(ws: Ws, @PathVariable id: Long, @PathVariable rateId: Long) = projections.deleteRate(ws, id, rateId)
}
