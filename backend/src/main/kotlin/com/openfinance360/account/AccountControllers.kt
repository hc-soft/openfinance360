package com.openfinance360.account

import com.openfinance360.calc.PositionSummary
import com.openfinance360.dashboard.Figures
import com.openfinance360.dashboard.netAccruedInterest
import com.openfinance360.dashboard.PeriodGain
import com.openfinance360.dashboard.Period
import com.openfinance360.calc.Returns
import com.openfinance360.history.HistoryService
import com.openfinance360.security.Ws
import jakarta.validation.Valid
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
import java.math.BigDecimal
import java.time.LocalDate

data class AccountFigures(
    val value: BigDecimal,
    val netDeposits: BigDecimal,
    val totalGain: BigDecimal,
    /** Total gain ÷ average balance since the first operation. */
    val totalGainPct: BigDecimal?,
    val twr: BigDecimal?,
    val xirr: BigDecimal?,
    val accruedInterest: BigDecimal,
    /** Accrued interest net of social charges, each position at its own rate. */
    val accruedInterestNet: BigDecimal,
    val periodGain: PeriodGain?,
)

data class AccountWithFigures(val account: Account, val figures: AccountFigures, val positionCount: Int)
data class PositionDetail(
    val position: Position, val summary: PositionSummary, val rates: List<PositionRate>,
    /** Rates of its asset and the asset's type, which apply too. */
    val inheritedRates: List<InheritedRate> = emptyList(),
)

@RestController
@RequestMapping("/api/v1/accounts")
class AccountController(
    private val accounts: AccountService,
    private val positions: PositionService,
    private val figures: Figures,
    private val history: HistoryService,
    private val cards: com.openfinance360.card.CardService,
) {
    private fun figuresOf(ws: Ws, ps: List<Position>, period: String?, withXirr: Boolean): AccountFigures {
        val ids = ps.map { it.positionId }
        val series = figures.totals(ws.workspaceId, ids, null, null)
        val last = series.lastOrNull()
        val value = last?.value ?: BigDecimal.ZERO
        val deposits = last?.cumulativeNetDeposits ?: BigDecimal.ZERO
        val latest = figures.latest(ws.workspaceId, ids)
        val accrued = latest.values.fold(BigDecimal.ZERO) { a, f -> a + f.accruedInterest }
        val gain = value - deposits
        return AccountFigures(
            value, deposits, gain, figures.returnOnAverage(gain, series),
            figures.twr(series, null),
            if (withXirr) Returns.xirr(series.filter { it.flow.signum() != 0 }.map { it.date to it.flow.negate() } + listOfNotNull(last?.let { it.date to it.value })) else null,
            accrued,
            netAccruedInterest(ps, latest),
            period?.let { figures.periodGain(series, Period.of(it).start(history.today(ws.workspaceId))) },
        )
    }

    /** Accounts the caller can see, with value, net deposits, gain and performance. */
    @GetMapping
    fun list(ws: Ws, @RequestParam(required = false) period: String?): List<AccountWithFigures> {
        val byAccount = positions.visible(ws).groupBy { it.accountId }
        return accounts.list(ws).map { a ->
            val ps = byAccount[a.accountId].orEmpty().filter { it.currency == a.currency }
            AccountWithFigures(a, figuresOf(ws, ps, period ?: "YTD", false), byAccount[a.accountId]?.size ?: 0)
        }
    }

    @GetMapping("/{id}")
    fun get(ws: Ws, @PathVariable id: Long): AccountWithFigures {
        val a = accounts.get(ws, id)
        val ps = positions.byAccount(ws, id)
        return AccountWithFigures(a, figuresOf(ws, ps.filter { it.currency == a.currency }, "YTD", true), ps.size)
    }

    @GetMapping("/{id}/series")
    fun series(ws: Ws, @PathVariable id: Long, @RequestParam(required = false) period: String?) = run {
        val ps = positions.byAccount(ws, id)
        val start = Period.of(period ?: "ALL").start(history.today(ws.workspaceId))
        figures.totals(ws.workspaceId, ps.map { it.positionId }, start, null)
            .map { mapOf("date" to it.date, "value" to it.value, "netDeposits" to it.cumulativeNetDeposits, "cumulativeGain" to it.cumulativeGain) }
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun create(ws: Ws, @Valid @RequestBody req: AccountRequest) = cards.create(ws, req)

    @PutMapping("/{id}")
    fun update(ws: Ws, @PathVariable id: Long, @Valid @RequestBody req: AccountRequest) = accounts.update(ws, id, req)

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(ws: Ws, @PathVariable id: Long) = accounts.delete(ws, id)

    @GetMapping("/{id}/permissions")
    fun permissions(ws: Ws, @PathVariable id: Long) = accounts.permissions(ws, id)

    @PutMapping("/{id}/permissions")
    fun setPermission(ws: Ws, @PathVariable id: Long, @RequestBody req: PermissionRequest) = accounts.setPermission(ws, id, req)

    @DeleteMapping("/{id}/permissions/{userId}")
    fun removePermission(ws: Ws, @PathVariable id: Long, @PathVariable userId: Long) = accounts.removePermission(ws, id, userId)

    @GetMapping("/{id}/positions")
    fun positions(ws: Ws, @PathVariable id: Long) = positions.byAccount(ws, id)

    @PostMapping("/{id}/positions")
    @ResponseStatus(HttpStatus.CREATED)
    fun createPosition(ws: Ws, @PathVariable id: Long, @RequestBody req: PositionRequest) = positions.create(ws, id, req)
}

@RestController
@RequestMapping("/api/v1/positions")
class PositionController(private val positions: PositionService, private val history: HistoryService) {
    @GetMapping
    fun list(ws: Ws) = positions.visible(ws)

    /** Calculated figures (value, gains, WAC, TWR, XIRR...) computed live from the operations. */
    @GetMapping("/{id}")
    fun get(ws: Ws, @PathVariable id: Long, @RequestParam(required = false) asOf: LocalDate?): PositionDetail {
        val p = positions.get(ws, id)
        return PositionDetail(p, history.summary(ws.workspaceId, p, asOf ?: history.today(ws.workspaceId)), positions.rates(ws.workspaceId, id), positions.inheritedRates(ws.workspaceId, p.assetId))
    }

    @PutMapping("/{id}")
    fun update(ws: Ws, @PathVariable id: Long, @RequestBody req: PositionRequest) = positions.update(ws, id, req)

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(ws: Ws, @PathVariable id: Long) = positions.delete(ws, id)

    @GetMapping("/{id}/rates")
    fun rates(ws: Ws, @PathVariable id: Long) = positions.ratesOf(ws, id)

    @PostMapping("/{id}/rates")
    @ResponseStatus(HttpStatus.CREATED)
    fun addRate(ws: Ws, @PathVariable id: Long, @RequestBody req: RateRequest) = positions.saveRate(ws, id, null, req)

    @PutMapping("/{id}/rates/{rateId}")
    fun updateRate(ws: Ws, @PathVariable id: Long, @PathVariable rateId: Long, @RequestBody req: RateRequest) = positions.saveRate(ws, id, rateId, req)

    @DeleteMapping("/{id}/rates/{rateId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteRate(ws: Ws, @PathVariable id: Long, @PathVariable rateId: Long) = positions.deleteRate(ws, id, rateId)
}
