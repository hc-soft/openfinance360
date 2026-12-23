package com.openfinance360.calc

import java.math.BigDecimal
import java.time.LocalDate

enum class ValuationMode { MARKET_PRICE, BALANCE }
enum class InterestMethod { DAILY, FORTNIGHT, NONE }

/** Operation type codes that drive calculations (list_value.code of list OPERATION_TYPE). */
object OpType {
    const val DEPOSIT = "DEPOSIT"
    const val WITHDRAWAL = "WITHDRAWAL"
    const val TRANSFER = "TRANSFER"
    const val BUY = "BUY"
    const val SELL = "SELL"
    const val INTEREST = "INTEREST"
    const val DIVIDEND = "DIVIDEND"
    const val FEE = "FEE"
    const val TAX = "TAX"
    const val CAPITAL_GAIN = "CAPITAL_GAIN"
    const val VALUATION = "VALUATION"
    const val ADJUSTMENT = "ADJUSTMENT"

    /** Money moving in or out of a position: not a gain. */
    val FLOW = setOf(DEPOSIT, WITHDRAWAL, TRANSFER, BUY, SELL)

    /** Money entering or leaving the workspace. */
    val EXTERNAL = setOf(DEPOSIT, WITHDRAWAL)
    val INCOME = setOf(INTEREST, DIVIDEND)

    /** Default sign shown by the In / Out toggle: +1 in, -1 out, 0 either. */
    fun defaultSign(code: String): Int = when (code) {
        DEPOSIT, BUY, INTEREST, DIVIDEND -> 1
        WITHDRAWAL, SELL, FEE, TAX -> -1
        else -> 0
    }
}

data class CalcOperation(
    val date: LocalDate,
    val valueDate: LocalDate = date,
    val type: String,
    /** Signed: + into the position, - out. For VALUATION: the statement balance. */
    val amount: BigDecimal,
    /** Signed units (market-price assets). */
    val quantity: BigDecimal? = null,
    val transferId: String? = null,
)

data class CalcRate(val effectiveDate: LocalDate, val endDate: LocalDate?, val annualRate: BigDecimal)

data class PositionInput(
    val valuationMode: ValuationMode,
    val interestMethod: InterestMethod = InterestMethod.NONE,
    val operations: List<CalcOperation>,
    val prices: Map<LocalDate, BigDecimal> = emptyMap(),
    val rates: List<CalcRate> = emptyList(),
)

data class DailyRow(
    val date: LocalDate,
    val value: BigDecimal,
    val quantity: BigDecimal?,
    val price: BigDecimal?,
    /** Money in (+) or out (-) of the position that day: not a gain. */
    val netFlow: BigDecimal,
    /** Part of [netFlow] that enters or leaves the workspace. */
    val externalFlow: BigDecimal,
    val cumulativeNetDeposits: BigDecimal,
    val accruedInterest: BigDecimal,
    val dailyGain: BigDecimal,
    val cumulativeGain: BigDecimal,
    val dailyReturn: BigDecimal,
    val estimated: Boolean,
)

data class PositionSummary(
    val value: BigDecimal,
    val quantity: BigDecimal?,
    val price: BigDecimal?,
    val netDeposits: BigDecimal,
    val costBasis: BigDecimal,
    val accruedInterest: BigDecimal,
    val unrealisedGain: BigDecimal,
    val realisedGain: BigDecimal,
    val income: BigDecimal,
    val feesAndTaxes: BigDecimal,
    val totalGain: BigDecimal,
    /** Gain share of withdrawals, pro rata to the gain at each withdrawal date (French life-insurance rule). */
    val withdrawalGainShare: BigDecimal,
    /** Total gain ÷ average balance since the first operation. */
    val totalGainPct: BigDecimal?,
    val twr: BigDecimal?,
    val xirr: BigDecimal?,
)
