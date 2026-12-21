package com.openfinance360.it

import com.openfinance360.history.HistoryService
import com.openfinance360.workspace.Role
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RealEstateIT : IntegrationTest() {
    @Autowired lateinit var history: HistoryService

    private fun dec(n: tools.jackson.databind.JsonNode) = BigDecimal(BigDecimal(n.asString()).stripTrailingZeros().toPlainString())
    private fun central(r: tools.jackson.databind.JsonNode) = r["scenarios"].first { it["scenario"].asString() == "CENTRAL" }["points"]

    @Test
    fun `properties, loans and the gross, net and ex real estate wealth`() {
        val admin = newWorkspace()
        val bank = account(admin, "Banque", "SAVINGS")
        val cash = position(admin, bank, "CC", "CASH", "NONE")
        val today = LocalDate.now()
        op(admin, cash, today.minusDays(10).toString(), "DEPOSIT", "50000")
        history.processQueue()

        // A main residence valued 300 000 and held at 50 %, with no change in value in the central scenario.
        val home = post(admin, "/api/v1/properties", mapOf(
            "name" to "Maison", "usage" to "MAIN_RESIDENCE", "ownershipPct" to "50", "acquisitionDate" to "2015-06-01", "acquisitionPrice" to "250000",
            "growth" to mapOf("central" to "0"),
        ), 201)
        val homeId = home["propertyId"].asLong()
        assertEquals(BigDecimal("250000"), dec(home["currentValue"]))
        post(admin, "/api/v1/properties/$homeId/values", mapOf("valueDate" to today.minusMonths(2).toString(), "value" to "300000"), 201)
        post(admin, "/api/v1/properties/$homeId/values", mapOf("valueDate" to today.minusMonths(2).toString(), "value" to "1"), 400)
        assertEquals(BigDecimal("150000"), dec(get(admin, "/api/v1/properties/$homeId")["heldValue"]))
        post(admin, "/api/v1/properties", mapOf("name" to "Maison", "usage" to "RENTAL"), 400)

        // A rental flat: 800 a month, 2 400 of charges a year; rents kept as cash (no position).
        val flat = post(admin, "/api/v1/properties", mapOf(
            "name" to "Studio", "usage" to "RENTAL", "acquisitionPrice" to "120000", "acquisitionFees" to "10000", "acquisitionDate" to "2020-01-01",
            "growth" to mapOf("central" to "0"), "monthlyRent" to "800", "propertyTax" to "1200", "condoFees" to "1200",
        ), 201)
        val rental = flat["rental"]
        assertEquals(BigDecimal("9600"), dec(rental["grossRent"]))
        assertEquals(BigDecimal("7200"), dec(rental["netIncome"]))
        assertEquals(BigDecimal("0.08"), dec(rental["grossYield"]))
        assertEquals(BigDecimal("0.06"), dec(rental["netYield"]))

        // A mortgage on the home released a year ago, 200 000 at 3.6 % over 20 years, paid from the current account; half borne.
        val loan = post(admin, "/api/v1/loans", mapOf(
            "name" to "Prêt maison", "kind" to "MORTGAGE", "propertyId" to homeId, "principal" to "200000", "annualRate" to "0.036",
            "durationMonths" to 240, "startDate" to today.minusYears(1).toString(), "insuranceMonthly" to "30", "ownershipPct" to "50",
            "paymentPositionId" to cash,
        ), 201)
        val loanId = loan["loanId"].asLong()
        assertEquals(BigDecimal("1170.22"), dec(loan["instalment"]))
        assertEquals(240, loan["schedule"].size())
        assertTrue(dec(loan["balance"]) < BigDecimal(200_000) && dec(loan["balance"]) > BigDecimal(190_000))
        assertEquals(1, get(admin, "/api/v1/loans").size())
        assertTrue(get(admin, "/api/v1/loans")[0].path("schedule").let { it.isNull || it.isMissingNode })

        // Early repayment that shortens the loan.
        val withPre = post(admin, "/api/v1/loans/$loanId/prepayments", mapOf(
            "prepaymentDate" to today.plusYears(2).toString(), "amount" to "50000", "mode" to "REDUCE_DURATION",
        ), 201)
        assertTrue(withPre["schedule"].size() < 240)
        post(admin, "/api/v1/loans/$loanId/prepayments", mapOf("prepaymentDate" to "2000-01-01", "amount" to "1"), 400)

        // Dated changes: a 2004 mortgage extended to 264 months in 2007, then renegotiated at 2.15 % in 2015.
        val hab = post(admin, "/api/v1/loans", mapOf(
            "name" to "Prêt Hab", "kind" to "MORTGAGE", "principal" to "147760", "annualRate" to "0.047", "durationMonths" to 240, "startDate" to "2004-07-05",
        ), 201)
        val habId = hab["loanId"].asLong()
        assertEquals(240, hab["schedule"].size())
        post(admin, "/api/v1/loans/$habId/changes", mapOf("changeDate" to "2007-07-05", "effect" to "SET_DURATION", "durationMonths" to 264), 201)
        val renegotiated = post(admin, "/api/v1/loans/$habId/changes", mapOf("changeDate" to "2015-07-05", "annualRate" to "0.0215", "effect" to "KEEP_END_DATE"), 201)
        assertEquals(264, renegotiated["schedule"].size())
        assertEquals("2026-07-05", renegotiated["endDate"].asText())
        assertEquals(2, renegotiated["changes"].size())
        assertEquals(BigDecimal("0.0215"), dec(renegotiated["currentRate"]))
        assertEquals(BigDecimal("0.0215"), dec(renegotiated["schedule"][131]["rate"]))
        assertTrue(dec(renegotiated["currentInstalment"]) < dec(renegotiated["instalment"]))
        // Refused: a duration already elapsed, an instalment below the interest, two changes on one day, an empty change.
        post(admin, "/api/v1/loans/$habId/changes", mapOf("changeDate" to "2010-01-05", "effect" to "SET_DURATION", "durationMonths" to 24), 400)
        post(admin, "/api/v1/loans/$habId/changes", mapOf("changeDate" to "2010-01-05", "effect" to "SET_INSTALMENT", "instalment" to "100"), 400)
        post(admin, "/api/v1/loans/$habId/changes", mapOf("changeDate" to "2015-07-05", "annualRate" to "0.02"), 400)
        post(admin, "/api/v1/loans/$habId/changes", mapOf("changeDate" to "2012-07-05"), 400)
        val changeId = renegotiated["changes"][1]["loanChangeId"].asLong()
        put(admin, "/api/v1/loans/$habId/changes/$changeId", mapOf("changeDate" to "2015-07-05", "annualRate" to "0.0215", "effect" to "KEEP_INSTALMENT"))
        assertTrue(get(admin, "/api/v1/loans/$habId")["schedule"].size() < 264)
        delete(admin, "/api/v1/loans/$habId/changes/$changeId")
        assertEquals(1, get(admin, "/api/v1/loans/$habId")["changes"].size())
        delete(admin, "/api/v1/loans/$habId")

        val r = get(admin, "/api/v1/projection?years=12")
        assertEquals(listOf(5, 10, 12), r["horizons"].values().map { it.asInt() }.toList())
        val pts = central(r)
        val now = pts[0]
        // Gross today: 50 000 of cash + 150 000 (half the home) + 120 000 (studio).
        assertEquals(BigDecimal("320000"), dec(now["total"]))
        assertEquals(dec(r["startValue"]), dec(now["total"]))
        assertEquals(BigDecimal("270000"), dec(now["realEstate"]))
        assertEquals(BigDecimal("50000"), dec(now["exRealEstate"]))
        val debtNow = dec(now["debt"])
        assertEquals(dec(get(admin, "/api/v1/loans/$loanId")["balance"]).divide(BigDecimal(2)).setScale(0, java.math.RoundingMode.HALF_EVEN), debtNow.setScale(0))
        assertEquals(dec(now["total"]) - debtNow, dec(now["net"]))
        assertTrue(now["byClass"].has("PROPERTIES"))

        // After a year: rents kept as cash (7 200), half the instalments and insurance paid from the current account.
        val y1 = pts[1]
        assertTrue(y1["byClass"].has("RENTAL_CASH"))
        assertEquals(BigDecimal("7200"), dec(y1["byClass"]["RENTAL_CASH"]))
        val paid = 12 * (1170.22 + 30) / 2
        val cashY1 = dec(y1["exRealEstate"]).toDouble() - 7200
        assertTrue(kotlin.math.abs(cashY1 - (50_000 - paid)) < 5, "cash after a year $cashY1")
        // Loan instalments and rents are not counted as paid in.
        assertEquals(0, dec(y1["contributions"]).signum())
        assertTrue(r["flows"].any { it["source"].asString() == "LOAN" && it["label"].asString() == "Prêt maison" })
        assertTrue(r["flows"].any { it["source"].asString() == "RENT" })
        assertTrue(dec(pts[12]["debt"]) < debtNow)
        assertEquals(2, r["properties"].size())
        assertEquals(1, r["loans"].size())
        assertEquals(3, r["loans"][0]["atHorizons"].size())

        // Without real estate: the cash alone.
        val without = get(admin, "/api/v1/projection?years=5&realEstate=false")
        assertEquals(BigDecimal("50000"), dec(central(without)[0]["total"]))
        assertEquals(0, dec(central(without)[0]["debt"]).signum())

        // Free horizon up to 50 years.
        assertEquals(51, central(get(admin, "/api/v1/projection?years=50")).size())

        // Readers see but cannot change.
        val reader = memberOf(admin, Role.READER)
        get(reader, "/api/v1/properties")
        put(reader, "/api/v1/properties/$homeId", mapOf("name" to "X", "usage" to "MAIN_RESIDENCE"), 403)
        delete(reader, "/api/v1/loans/$loanId", 403)

        // Deleting the property keeps the loan, detached.
        delete(admin, "/api/v1/properties/$homeId")
        assertTrue(get(admin, "/api/v1/loans/$loanId").path("propertyId").let { it.isNull || it.isMissingNode })
        delete(admin, "/api/v1/loans/$loanId")
        get(admin, "/api/v1/loans/$loanId", 404)
    }

    @Test
    fun `a property recording an existing position replaces it`() {
        val admin = newWorkspace()
        val acc = account(admin, "Immo", "REAL_ESTATE")
        val pos = position(admin, acc, "APPT", "REAL_ESTATE", "NONE")
        op(admin, pos, LocalDate.now().minusDays(10).toString(), "DEPOSIT", "200000")
        history.processQueue()
        assertEquals(BigDecimal("200000"), dec(central(get(admin, "/api/v1/projection?years=5"))[0]["realEstate"]))
        post(admin, "/api/v1/properties", mapOf("name" to "Appartement", "usage" to "SECONDARY_RESIDENCE", "positionId" to pos, "growth" to mapOf("central" to "0.01")), 201)
        val r = get(admin, "/api/v1/projection?years=5")
        // Valued from the position today, not counted twice.
        assertEquals(BigDecimal("200000"), dec(central(r)[0]["total"]))
        assertTrue(r["positions"].none { it["positionId"].asLong() == pos })
        val in5 = dec(central(r)[5]["realEstate"]).toDouble()
        assertTrue(kotlin.math.abs(in5 - 200_000 * Math.pow(1.01, 5.0)) < 200, "in 5 years $in5")
    }
}
