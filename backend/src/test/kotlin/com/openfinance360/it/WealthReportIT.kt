package com.openfinance360.it

import com.openfinance360.history.HistoryService
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WealthReportIT : IntegrationTest() {
    @Autowired lateinit var history: HistoryService

    private fun money(n: JsonNode) = BigDecimal(n.asString()).setScale(2, java.math.RoundingMode.HALF_EVEN)
    private fun eur(v: String) = BigDecimal(v).setScale(2)

    @Test
    fun `accounts, cards and loans are compared between two dates`() {
        val admin = newWorkspace()
        val today = LocalDate.now()
        val from = today.minusDays(30)
        val current = account(admin, "Compte chèque", "CASH")
        val currentPosition = position(admin, current, "CC", "CASH")
        val savings = account(admin, "Livret", "SAVINGS")
        val savingsPosition = position(admin, savings, "LIV", "CASH", "NONE")
        val card = post(
            admin, "/api/v1/accounts",
            mapOf("name" to "Carte", "accountTypeId" to listId(admin, "ACCOUNT_TYPE", "DEFERRED_CARD"), "settlementAccountId" to current), 201,
        )["accountId"].asLong()
        val cardPosition = get(admin, "/api/v1/accounts/$card/positions")[0]["positionId"].asLong()
        op(admin, currentPosition, today.minusDays(60).toString(), "DEPOSIT", "1000")
        op(admin, currentPosition, today.minusDays(10).toString(), "WITHDRAWAL", "-200")
        op(admin, savingsPosition, today.minusDays(60).toString(), "DEPOSIT", "10000")
        op(admin, savingsPosition, today.minusDays(10).toString(), "DEPOSIT", "2000")
        op(admin, savingsPosition, today.minusDays(5).toString(), "INTEREST", "110")
        op(admin, savingsPosition, today.minusDays(4).toString(), "FEE", "-10")
        op(admin, cardPosition, today.minusDays(3).toString(), "WITHDRAWAL", "-50")
        post(admin, "/api/v1/loans", mapOf(
            "name" to "Auto", "kind" to "CAR", "principal" to "5000", "annualRate" to "0.05", "durationMonths" to 48, "startDate" to today.minusDays(10).toString(),
        ), 201)
        history.processQueue()

        val r = get(admin, "/api/v1/reports/wealth?from=$from&to=$today")
        val sections = r["sections"].associateBy { it["name"].asString() }
        assertEquals(setOf("Livret", "Compte chèque"), sections.keys)

        val livret = sections.getValue("Livret")["figures"]
        assertEquals(eur("10000"), money(livret["fromValue"]))
        assertEquals(eur("12100"), money(livret["toValue"]))
        assertEquals(eur("2100"), money(livret["change"]))
        assertEquals(eur("2000"), money(livret["flows"]))
        assertEquals(eur("100"), money(livret["gain"]))
        assertEquals(eur("110"), money(livret["income"]))
        assertEquals(eur("-10"), money(livret["fees"]))
        assertEquals(eur("0"), money(livret["capital"]))
        assertTrue(BigDecimal(livret["pct"].asString()) > BigDecimal("0.008"))

        val cc = sections.getValue("Compte chèque")["figures"]
        assertEquals(eur("800"), money(cc["toValue"]))
        assertTrue(cc.path("pct").isMissingNode || cc.path("pct").isNull)
        assertEquals(eur("-50"), money(r["cards"]["figures"]["toValue"]))

        // The return of the total is the one of the savings account alone.
        assertEquals(livret["pct"].asString(), r["financial"]["pct"].asString())
        assertEquals(eur("12850"), money(r["financial"]["toValue"]))
        assertEquals(eur("0"), money(r["loans"][0]["fromValue"]))
        assertEquals(eur("5000"), money(r["loans"][0]["toValue"]))
        assertEquals(eur("11000"), money(r["totalFrom"]))
        assertEquals(eur("7850"), money(r["totalTo"]))

        // Financial view: no loan; by class, one section for the two accounts.
        val financial = get(admin, "/api/v1/reports/wealth?from=$from&to=$today&view=FINANCIAL&group=class")
        assertEquals(0, financial["loans"].size())
        assertEquals(1, financial["sections"].size())
        assertEquals(2, financial["sections"][0]["lines"].size())

        get(admin, "/api/v1/reports/wealth?from=$today&to=$from", 400)
    }
}
