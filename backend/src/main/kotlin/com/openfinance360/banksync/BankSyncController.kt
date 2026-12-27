package com.openfinance360.banksync

import com.openfinance360.common.AppProperties
import com.openfinance360.security.Ws
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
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

data class BankSyncStatus(val woobConfigured: Boolean, val moneyConfigured: Boolean)
/** [accountId]: the app's account. [positionId]: where to record the transactions, for an account with several positions. */
data class AccountLink(val accountId: Long? = null, val positionId: Long? = null, val ignored: Boolean = false)

@RestController
@RequestMapping("/api/v1/bank-sync")
class BankSyncController(private val service: BankSyncService, private val money: MoneySyncService) {
    @GetMapping("/status")
    fun status(ws: Ws): BankSyncStatus {
        ws.requireAdmin()
        return BankSyncStatus(service.configured, money.configured)
    }

    /** The banks offered and the login fields each one asks for. */
    @GetMapping("/woob/modules")
    fun modules(ws: Ws) = service.modules(ws)

    /** Saves the login and lists the accounts; the answer may carry what the bank asks for (a code). */
    @PostMapping("/connections")
    fun create(ws: Ws, @RequestBody req: NewConnection) = service.create(ws, req)

    @GetMapping("/connections")
    fun connections(ws: Ws) = service.connections(ws)

    @PutMapping("/connections/{id}/credentials")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun credentials(ws: Ws, @PathVariable id: Long, @RequestBody req: Credentials) = service.updateCredentials(ws, id, req)

    /** Synchronises now; `answers` carries the code the bank asked for (or `resume` after a validation in its app). */
    @PostMapping("/connections/{id}/sync")
    fun sync(ws: Ws, @PathVariable id: Long, @RequestBody(required = false) req: SyncRequest?) = service.sync(ws, id, req?.answers.orEmpty())

    @DeleteMapping("/connections/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(ws: Ws, @PathVariable id: Long) = service.delete(ws, id)

    @PutMapping("/accounts/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun link(ws: Ws, @PathVariable id: Long, @RequestBody req: AccountLink) = service.updateAccount(ws, id, req.accountId, req.positionId, req.ignored)

    /** Creates the account (and asset) for a bank account and links it; returns the new account and position ids. */
    @PostMapping("/accounts/{id}/create")
    fun createFromBank(ws: Ws, @PathVariable id: Long, @RequestBody req: CreateFromBank) = service.createFromBank(ws, id, req)

    /** Adds the opening balance that brings the linked position to the bank's balance. */
    @PostMapping("/accounts/{id}/reconcile")
    fun reconcile(ws: Ws, @PathVariable id: Long) = mapOf("amount" to service.reconcile(ws, id))

    /** The bank accounts linked to an app account (read-only, for anyone who can read it). */
    @GetMapping("/linked")
    fun linked(ws: Ws, @RequestParam accountId: Long) = service.linkedTo(ws, accountId)

    @GetMapping("/runs")
    fun runs(ws: Ws, @RequestParam(defaultValue = "30") limit: Int) = service.runs(ws, limit)
}

/** Daily synchronisation, early morning. */
@Component
class BankSyncJob(private val service: BankSyncService, private val props: AppProperties) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Scheduled(cron = "0 30 6 * * *")
    fun daily() {
        if (!props.jobs.enabled) return
        runCatching { service.syncAll() }.onFailure { log.error("Bank sync failed", it) }
    }
}
