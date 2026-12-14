package com.openfinance360.projection

/**
 * Default projection assumptions per asset class (list ASSET_CLASS code), in % a year, nominal,
 * before the support's social charges. Rough long-run averages (about 30 years) rounded down,
 * meant as a starting point that the user replaces in each asset's projection settings:
 * - equity ETF: world equities (MSCI World, net dividends reinvested, in EUR) about 7 % a year 1995-2025;
 * - SCPI: distribution rate 4 to 5 % a year over 2015-2025 (ASPIM), share prices roughly flat over the period;
 * - euro funds: long-term rate used only when no dated rate covers the date;
 * - livrets, cash, term deposits: no default, the dated rates of the position or the asset apply.
 */
data class ClassDefaults(val growth: Triple3, val yield: Triple3 = Triple3.NONE)

object ProjectionDefaults {
    private val byClass = mapOf(
        "ETF_EQUITY" to ClassDefaults(Triple3.pct(4.0, 7.0, 9.0)),
        "ETF_MONEY_MARKET" to ClassDefaults(Triple3.pct(1.5, 2.0, 3.0)),
        "FUND" to ClassDefaults(Triple3.pct(2.0, 4.5, 6.5)),
        "STOCK" to ClassDefaults(Triple3.pct(3.0, 7.0, 10.0)),
        "BOND" to ClassDefaults(Triple3.pct(1.0, 2.5, 4.0)),
        "SCPI" to ClassDefaults(Triple3.pct(-1.0, 0.0, 1.0), Triple3.pct(4.0, 4.5, 5.0)),
        "REAL_ESTATE" to ClassDefaults(Triple3.pct(0.0, 1.5, 3.0)),
        "CRYPTO" to ClassDefaults(Triple3.pct(0.0, 5.0, 15.0)),
        "EMPLOYEE_SAVINGS" to ClassDefaults(Triple3.pct(2.0, 4.5, 6.5)),
        "PRECIOUS_METALS" to ClassDefaults(Triple3.pct(2.0, 5.0, 7.0)),
        "EURO_FUND" to ClassDefaults(Triple3.pct(1.5, 2.5, 3.0)),
    )

    fun of(classCode: String): ClassDefaults = byClass[classCode] ?: ClassDefaults(Triple3.NONE)
}
