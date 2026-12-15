package com.openfinance360.banksync

import com.openfinance360.common.AppProperties
import com.openfinance360.security.Ws
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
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
import java.net.URI

data class BankSyncStatus(val enableBankingConfigured: Boolean, val redirectUrl: String, val defaultCountry: String, val source: CredentialSource)
data class StartConnection(val aspsp: String, val country: String? = null, val connectionId: Long? = null)
data class AccountLink(val positionId: Long? = null, val ignored: Boolean = false)

@RestController
@RequestMapping("/api/v1/bank-sync")
class BankSyncController(private val service: BankSyncService, private val settings: BankSyncSettingsService) {
    @GetMapping("/status")
    fun status(ws: Ws): BankSyncStatus {
        val s = settings.get(ws)
        return BankSyncStatus(service.configured(ws.workspaceId), service.redirectUrl, settings.country(ws.workspaceId), s.source)
    }

    /** The workspace's own Enable Banking application (the private key is never returned). */
    @GetMapping("/settings")
    fun getSettings(ws: Ws) = settings.get(ws)

    @PutMapping("/settings")
    fun putSettings(ws: Ws, @RequestBody req: BankSyncSettingsRequest) = settings.update(ws, req)

    @GetMapping("/enable-banking/aspsps")
    fun aspsps(ws: Ws, @RequestParam(required = false) country: String?) = service.aspsps(ws, country ?: settings.country(ws.workspaceId))

    /** Starts a consent: the browser goes to the returned URL (the bank), then comes back to the callback. */
    @PostMapping("/enable-banking/start")
    fun start(ws: Ws, @RequestBody req: StartConnection) =
        mapOf("url" to service.start(ws, req.aspsp, req.country ?: settings.country(ws.workspaceId), req.connectionId))

    /** The bank's redirect. No user session here: the one-time state identifies the connection. */
    @GetMapping("/enable-banking/callback")
    fun callback(@RequestParam(required = false) code: String?, @RequestParam(required = false) state: String?, @RequestParam(required = false) error: String?): ResponseEntity<Void> =
        ResponseEntity.status(HttpStatus.FOUND).location(URI.create(service.callback(code, state, error))).build()

    @GetMapping("/connections")
    fun connections(ws: Ws) = service.connections(ws)

    @PostMapping("/connections/{id}/sync")
    fun sync(ws: Ws, @PathVariable id: Long) = service.sync(ws, id)

    @DeleteMapping("/connections/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(ws: Ws, @PathVariable id: Long) = service.delete(ws, id)

    @PutMapping("/accounts/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun link(ws: Ws, @PathVariable id: Long, @RequestBody req: AccountLink) = service.updateAccount(ws, id, req.positionId, req.ignored)

    @GetMapping("/runs")
    fun runs(ws: Ws, @RequestParam(defaultValue = "30") limit: Int) = service.runs(ws, limit)
}

/** Daily synchronisation, early morning (banks limit unattended access to a few calls a day). */
@Component
class BankSyncJob(private val service: BankSyncService, private val props: AppProperties) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Scheduled(cron = "0 30 6 * * *")
    fun daily() {
        if (!props.jobs.enabled) return
        runCatching { service.syncAll() }.onFailure { log.error("Bank sync failed", it) }
    }
}
