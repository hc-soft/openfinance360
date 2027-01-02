package com.openfinance360.operation

import com.openfinance360.security.Ws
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

@RestController
@RequestMapping("/api/v1/operations")
class OperationController(private val operations: OperationService) {
    @GetMapping
    fun list(
        ws: Ws,
        @RequestParam(required = false) accountId: Long?,
        @RequestParam(required = false) positionId: Long?,
        @RequestParam(required = false) operationTypeId: Long?,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) from: LocalDate?,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) to: LocalDate?,
        @RequestParam(defaultValue = "1000") limit: Int,
        @RequestParam(required = false) categoryId: Long?,
    ) = operations.list(ws, OperationFilter(accountId, positionId, operationTypeId, from, to, limit, categoryId))

    @GetMapping("/{id}")
    fun get(ws: Ws, @PathVariable id: Long) = operations.get(ws, id)

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun create(ws: Ws, @RequestBody req: OperationRequest) = operations.create(ws, req)

    /** Several operations at once (a fee spread over holdings). Atomic. */
    @PostMapping("/batch")
    @ResponseStatus(HttpStatus.CREATED)
    fun createAll(ws: Ws, @RequestBody req: BatchRequest) = operations.createAll(ws, req)

    /** One action, two linked operations (arbitrage or move between accounts). Atomic. */
    @PostMapping("/transfer")
    @ResponseStatus(HttpStatus.CREATED)
    fun transfer(ws: Ws, @RequestBody req: TransferRequest) = operations.transfer(ws, req)

    /** Income paid to another position (dividend on the source + linked transfer). Atomic. */
    @PostMapping("/income")
    @ResponseStatus(HttpStatus.CREATED)
    fun income(ws: Ws, @RequestBody req: IncomeRequest) = operations.income(ws, req)

    @PutMapping("/{id}")
    fun update(ws: Ws, @PathVariable id: Long, @RequestBody req: OperationRequest) = operations.update(ws, id, req)

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(ws: Ws, @PathVariable id: Long) = operations.delete(ws, id)
}

@RestController
@RequestMapping("/api/v1/recurring")
class RecurringController(private val recurring: RecurringService) {
    @GetMapping
    fun list(ws: Ws) = recurring.list(ws)

    @GetMapping("/due")
    fun due(ws: Ws) = recurring.due(ws, LocalDate.now())

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun create(ws: Ws, @RequestBody req: RecurringRequest) = recurring.save(ws, null, req)

    @PutMapping("/{id}")
    fun update(ws: Ws, @PathVariable id: Long, @RequestBody req: RecurringRequest) = recurring.save(ws, id, req)

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(ws: Ws, @PathVariable id: Long) = recurring.delete(ws, id)

    @PostMapping("/{id}/confirm")
    @ResponseStatus(HttpStatus.CREATED)
    fun confirm(ws: Ws, @PathVariable id: Long, @RequestBody(required = false) req: ConfirmRequest?) = recurring.confirm(ws, id, req ?: ConfirmRequest())
}
