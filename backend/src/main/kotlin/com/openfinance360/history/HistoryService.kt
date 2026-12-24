package com.openfinance360.history

import com.openfinance360.account.Position
import com.openfinance360.account.PositionService
import com.openfinance360.asset.PriceService
import com.openfinance360.calc.CalcOperation
import com.openfinance360.calc.CalcRate
import com.openfinance360.calc.DailyRow
import com.openfinance360.calc.PositionCalculator
import com.openfinance360.calc.PositionInput
import com.openfinance360.calc.PositionSummary
import com.openfinance360.common.args
import com.openfinance360.operation.OperationService
import com.openfinance360.workspace.WorkspaceService
import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger

/** Builds the calculation input of a position and stores its daily history (daily_position_value). */
@Service
class HistoryService(
    private val jdbc: JdbcClient,
    private val positions: PositionService,
    private val operations: OperationService,
    private val prices: PriceService,
    private val workspaces: WorkspaceService,
    private val queue: RecomputeQueue,
    private val tx: TransactionTemplate,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val running = AtomicInteger()

    /** Positions whose figures are still to be updated, those being recomputed included (taken off the queue already). */
    fun pending(workspaceId: Long): Int = queue.pending(workspaceId) + running.get()

    fun today(workspaceId: Long): LocalDate = LocalDate.now(ZoneId.of(workspaces.get(workspaceId).timezone))

    fun input(workspaceId: Long, p: Position): PositionInput = PositionInput(
        valuationMode = p.valuationMode,
        interestMethod = p.interestMethod,
        operations = operations.ofPosition(workspaceId, p.positionId).map {
            CalcOperation(it.operationDate, it.valueDate, it.operationTypeCode, it.amount, it.quantity, it.transferId?.toString())
        },
        prices = prices.series(p.assetId),
        // Type, then asset, then position: on the same start date the latter wins (the calculator keeps the last one).
        rates = positions.inheritedRates(workspaceId, p.assetId).sortedBy { if (it.source == "TYPE") 0 else 1 }
            .map { CalcRate(it.effectiveDate, it.endDate, it.annualRate) } +
            positions.rates(workspaceId, p.positionId).map { CalcRate(it.effectiveDate, it.endDate, it.annualRate) },
    )

    fun summary(workspaceId: Long, p: Position, asOf: LocalDate = today(workspaceId)): PositionSummary =
        PositionCalculator.summary(input(workspaceId, p), asOf)

    /**
     * Recomputes one position from [from] (null = from its first operation) to today. After a change dated in the
     * future, today is recomputed: no rows at all must only mean that nothing happened up to today.
     */
    fun recompute(workspaceId: Long, positionId: Long, from: LocalDate?) {
        val p = runCatching { positions.find(workspaceId, positionId) }.getOrNull() ?: return
        val to = today(workspaceId)
        val start = from?.let { minOf(it, to) }
        val rows = PositionCalculator.daily(input(workspaceId, p), start, to)
        val deleteFrom = if (rows.isEmpty()) null else start
        tx.executeWithoutResult {
            jdbc.sql("delete from daily_position_value where position_id = ? and (?::date is null or value_date >= ?)")
                .args(positionId, deleteFrom, deleteFrom).update()
            insert(workspaceId, positionId, rows)
            autoClose(workspaceId, p, rows.lastOrNull())
        }
    }

    private fun insert(workspaceId: Long, positionId: Long, rows: List<DailyRow>) {
        rows.chunked(500).forEach { chunk ->
            jdbc.sql(
                "insert into daily_position_value (workspace_id, position_id, value_date, value, quantity, price, net_deposits, external_deposits, " +
                    "cumulative_net_deposits, accrued_interest, daily_gain, cumulative_gain, daily_return, estimated) values " +
                    chunk.joinToString(",") { "(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)" },
            ).args(*chunk.flatMap<DailyRow, Any?> {
                listOf(
                    workspaceId, positionId, it.date, it.value, it.quantity, it.price, it.netFlow, it.externalFlow,
                    it.cumulativeNetDeposits, it.accruedInterest, it.dailyGain, it.cumulativeGain, it.dailyReturn, it.estimated,
                )
            }.toTypedArray()).update()
        }
    }

    /** A market-price position whose quantity fell under the workspace threshold is closed. */
    private fun autoClose(workspaceId: Long, p: Position, last: DailyRow?) {
        val q = last?.quantity ?: return
        val threshold = workspaces.get(workspaceId).closedPositionThreshold
        val closed = q.abs() < threshold
        if (closed != p.closed) {
            jdbc.sql("update position set closed = ?, updated_at = now(), updated_by = 'system' where position_id = ?").args(closed, p.positionId).update()
        }
    }

    /** Processes the queue. Returns the number of positions recomputed. */
    fun processQueue(): Int {
        var n = 0
        // Counted before leaving the queue, so that [pending] never misses a position between the two.
        running.incrementAndGet()
        try {
            while (true) {
                val batch = queue.take()
                if (batch.isEmpty()) return n
                for (r in batch) {
                    runCatching { recompute(r.workspaceId, r.positionId, r.from) }
                        .onFailure { log.error("History recompute failed for position {}", r.positionId, it) }
                    n++
                }
            }
        } finally {
            running.decrementAndGet()
        }
    }

    /** Daily run: extends every position up to today, filling days missed while the server was down. */
    fun extendAll() {
        for (ws in workspaces.all()) {
            val last = jdbc.sql("select position_id, max(value_date) from daily_position_value where workspace_id = ? group by position_id")
                .param(ws.workspaceId).query { rs, _ -> rs.getLong(1) to rs.getObject(2, LocalDate::class.java) }.list().toMap()
            for (p in positions.all(ws.workspaceId)) {
                val from = last[p.positionId]?.plusDays(1)
                if (from != null && from.isAfter(today(ws.workspaceId))) continue
                queue.enqueuePosition(ws.workspaceId, p.positionId, from)
            }
        }
        processQueue()
    }

    fun clearPosition(positionId: Long) {
        jdbc.sql("delete from daily_position_value where position_id = ?").param(positionId).update()
    }
}
