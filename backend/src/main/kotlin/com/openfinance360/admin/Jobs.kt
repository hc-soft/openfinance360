package com.openfinance360.admin

import com.openfinance360.account.PositionService
import com.openfinance360.asset.PriceJob
import com.openfinance360.auth.RefreshTokens
import com.openfinance360.common.AppProperties
import com.openfinance360.email.EmailJob
import com.openfinance360.history.HistoryService
import com.openfinance360.history.RecomputeQueue
import com.openfinance360.security.Ws
import org.slf4j.LoggerFactory
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.annotation.Configuration
import org.springframework.context.event.EventListener
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.scheduling.annotation.SchedulingConfigurer
import org.springframework.scheduling.config.ScheduledTaskRegistrar
import org.springframework.scheduling.support.CronTrigger
import org.springframework.stereotype.Component
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Scheduled jobs (replace the former Python scripts). All are idempotent: safe to re-run and they
 * catch up on days missed while the server was down.
 */
@Component
class Scheduler(
    private val props: AppProperties,
    private val history: HistoryService,
    private val priceJob: PriceJob,
    private val emailJob: EmailJob,
    private val refresh: RefreshTokens,
    private val params: ServerParameters,
) : SchedulingConfigurer {
    private val log = LoggerFactory.getLogger(javaClass)
    private val busy = AtomicBoolean(false)

    private fun guarded(name: String, block: () -> Unit) {
        if (!props.jobs.enabled) return
        runCatching(block).onFailure { log.error("Job {} failed", name, it) }
    }

    /** Background recompute of the daily history after changes. */
    @Scheduled(fixedDelay = 5_000, initialDelay = 10_000)
    fun recompute() = guarded("recompute") {
        if (busy.compareAndSet(false, true)) try { history.processQueue() } finally { busy.set(false) }
    }

    /** Extends the history to today (missed days included), then sends due e-mails. */
    @Scheduled(cron = "0 15 * * * *")
    fun hourly() = guarded("hourly") {
        history.extendAll()
        emailJob.sendDue()
    }

    @Scheduled(cron = "0 0 4 * * *")
    fun nightly() = guarded("nightly") { refresh.purgeExpired() }

    @EventListener(ApplicationReadyEvent::class)
    fun onStart() = guarded("startup") { Thread.ofVirtual().start { guarded("startup catch-up") { history.extendAll() } } }

    /** Price refresh on the cron of the server parameter prices.schedule (read at each run). */
    override fun configureTasks(registrar: ScheduledTaskRegistrar) {
        registrar.addTriggerTask({
            if (props.prices.enabled) guarded("prices") {
                priceJob.run()
                history.processQueue()
            }
        }) { ctx ->
            val cron = runCatching { params.get("prices.schedule") }.getOrNull()?.takeIf { org.springframework.scheduling.support.CronExpression.isValidExpression(it) }
                ?: "0 30 18 * * MON-FRI"
            CronTrigger(cron).nextExecution(ctx) ?: Instant.now().plusSeconds(3600)
        }
    }
}

data class RecomputeRequest(val from: LocalDate? = null)

/** Workspace admin actions on the jobs of their workspace. */
@RestController
@RequestMapping("/api/v1/admin")
class WorkspaceAdminController(
    private val priceJob: PriceJob,
    private val history: HistoryService,
    private val queue: RecomputeQueue,
    private val positions: PositionService,
    private val emailJob: EmailJob,
) {
    @PostMapping("/prices/run")
    fun runPrices(ws: Ws): Any {
        ws.requireAdmin()
        val r = priceJob.run(ws.workspaceId)
        history.processQueue()
        return r
    }

    @PostMapping("/history/recompute")
    fun recompute(ws: Ws, @RequestBody(required = false) req: RecomputeRequest?): Map<String, Int> {
        ws.requireAdmin()
        positions.all(ws.workspaceId).forEach { queue.enqueuePosition(ws.workspaceId, it.positionId, req?.from) }
        return mapOf("positions" to history.processQueue())
    }

    @PostMapping("/email/send")
    fun sendNow(ws: Ws): Map<String, Any> {
        ws.requireAdmin()
        return mapOf("sent" to emailJob.send(ws.workspaceId, force = true))
    }
}

@Configuration
class SchedulingSupport
