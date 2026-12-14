package com.openfinance360.projection

/**
 * Default projection assumptions per asset class (list ASSET_CLASS code), in % a year, nominal,
 * before the support's social charges. Rough long-run averages (about 30 years) rounded down,
 * meant as a starting point that the user replaces in each asset's projection settings:
 * - equity ETF: world equities (MSCI World, net dividends reinvested, in EUR) about 7 % a year 1995-2025;
 * - SCPI: distribution rate 4 to 5 % a year over 2015-2025 (ASPIM), share prices roughly flat over the period;
 * - euro funds: long-term rate used only when no dated rate covers the date;
 * - livrets, cash, term deposits: no default, the dated rates of the position or the asset apply.
 *
 * The four values are read as percentiles of the annualised return over a long horizon (15 to 30 years):
 * P10 pessimistic, P25 prudent, P50 central (median), P75 optimistic. The spread follows the historical
 * dispersion of 20-year annualised returns: for world equities (yearly volatility about 15 %) the 20-year
 * annualised return has a standard deviation of about 3.5 points, so P10 ~ median - 4.5, P25 ~ median - 2.5,
 * P75 ~ median + 2. Assumptions to edit, not forecasts.
 */
data class ClassDefaults(val growth: ScenarioValues, val yield: ScenarioValues = ScenarioValues.NONE)

object ProjectionDefaults {
    private val byClass = mapOf(
        "ETF_EQUITY" to ClassDefaults(ScenarioValues.pct(2.5, 4.0, 7.0, 9.0)),
        "ETF_MONEY_MARKET" to ClassDefaults(ScenarioValues.pct(1.0, 1.5, 2.0, 3.0)),
        "FUND" to ClassDefaults(ScenarioValues.pct(0.5, 2.0, 4.5, 6.5)),
        "STOCK" to ClassDefaults(ScenarioValues.pct(0.0, 3.0, 7.0, 10.0)),
        "BOND" to ClassDefaults(ScenarioValues.pct(0.0, 1.0, 2.5, 4.0)),
        "SCPI" to ClassDefaults(ScenarioValues.pct(-2.5, -1.0, 0.0, 1.0), ScenarioValues.pct(3.5, 4.0, 4.5, 5.0)),
        "REAL_ESTATE" to ClassDefaults(ScenarioValues.pct(-1.0, 0.0, 1.5, 3.0)),
        "CRYPTO" to ClassDefaults(ScenarioValues.pct(-10.0, 0.0, 5.0, 15.0)),
        "EMPLOYEE_SAVINGS" to ClassDefaults(ScenarioValues.pct(0.5, 2.0, 4.5, 6.5)),
        "PRECIOUS_METALS" to ClassDefaults(ScenarioValues.pct(0.0, 2.0, 5.0, 7.0)),
        "EURO_FUND" to ClassDefaults(ScenarioValues.pct(1.0, 1.5, 2.5, 3.0)),
    )

    fun of(classCode: String): ClassDefaults = byClass[classCode] ?: ClassDefaults(ScenarioValues.NONE)
}
