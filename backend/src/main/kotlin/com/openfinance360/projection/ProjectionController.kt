package com.openfinance360.projection

import com.openfinance360.dashboard.ScopeParams
import com.openfinance360.security.Ws
import jakarta.validation.Valid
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
    /** Projected wealth of the visible positions (dashboard filters apply), year by year, for the four scenarios, with the properties and loans. */
    @GetMapping("/api/v1/projection")
    fun project(
        ws: Ws,
        @ModelAttribute scope: ScopeParams,
        @RequestParam(defaultValue = "15") years: Int,
        @RequestParam(defaultValue = "true") recurring: Boolean,
        @RequestParam(required = false) monthlyAmount: BigDecimal?,
        @RequestParam(required = false) monthlyPositionId: Long?,
        /** DCA simulations, each "CLASS|ASSET:id:amount per payment:MONTHLY|QUARTERLY|SEMIANNUAL|YEARLY". */
        @RequestParam(required = false) dca: List<String>?,
        /** Include the properties and loans. */
        @RequestParam(defaultValue = "true") realEstate: Boolean,
        /** Include the DCA per year and the one-off events. */
        @RequestParam(defaultValue = "true") plan: Boolean,
    ) = projections.project(
        ws, scope.scope(),
        ProjectionParams(years, recurring, monthlyAmount, monthlyPositionId, dca.orEmpty().filter { it.isNotBlank() }.map(DcaSimulation::parse), realEstate, plan),
    )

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

    // Asset types: projection assumptions shared by several assets.
    @GetMapping("/api/v1/asset-types")
    fun types(ws: Ws) = projections.types(ws)

    @GetMapping("/api/v1/asset-types/{id}")
    fun type(ws: Ws, @PathVariable id: Long) = projections.type(ws, id)

    @PostMapping("/api/v1/asset-types")
    @ResponseStatus(HttpStatus.CREATED)
    fun createType(ws: Ws, @Valid @RequestBody req: AssetTypeRequest) = projections.saveType(ws, null, req)

    @PutMapping("/api/v1/asset-types/{id}")
    fun updateType(ws: Ws, @PathVariable id: Long, @Valid @RequestBody req: AssetTypeRequest) = projections.saveType(ws, id, req)

    @DeleteMapping("/api/v1/asset-types/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteType(ws: Ws, @PathVariable id: Long) = projections.deleteType(ws, id)

    @GetMapping("/api/v1/asset-types/{id}/projection")
    fun typeProjection(ws: Ws, @PathVariable id: Long) = projections.typeProjection(ws, id)

    @PutMapping("/api/v1/asset-types/{id}/projection")
    fun saveTypeProjection(ws: Ws, @PathVariable id: Long, @RequestBody req: AssetProjectionRequest) = projections.saveTypeProjection(ws, id, req)

    @PostMapping("/api/v1/asset-types/{id}/projection/rates")
    @ResponseStatus(HttpStatus.CREATED)
    fun addTypeRate(ws: Ws, @PathVariable id: Long, @RequestBody req: ProjectionRateRequest) = projections.saveTypeRate(ws, id, null, req)

    @PutMapping("/api/v1/asset-types/{id}/projection/rates/{rateId}")
    fun updateTypeRate(ws: Ws, @PathVariable id: Long, @PathVariable rateId: Long, @RequestBody req: ProjectionRateRequest) =
        projections.saveTypeRate(ws, id, rateId, req)

    @DeleteMapping("/api/v1/asset-types/{id}/projection/rates/{rateId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteTypeRate(ws: Ws, @PathVariable id: Long, @PathVariable rateId: Long) = projections.deleteTypeRate(ws, id, rateId)
}
