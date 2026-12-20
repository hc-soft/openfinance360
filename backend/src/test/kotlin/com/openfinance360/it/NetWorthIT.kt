package com.openfinance360.it

import com.openfinance360.history.HistoryService
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NetWorthIT : IntegrationTest() {
    @Autowired lateinit var history: HistoryService

    private fun dec(n: JsonNode) = BigDecimal(BigDecimal(n.asString()).stripTrailingZeros().toPlainString())

    @Test
    fun `the dashboard adds real estate and deducts loans`() {
        val admin = newWorkspace()
        val bank = account(admin, "Banque", "SAVINGS")
        val cash = position(admin, bank, "CC", "CASH", "NONE")
        val today = LocalDate.now()
        op(admin, cash, today.minusDays(40).toString(), "DEPOSIT", "50000")
        history.processQueue()

        // No property, no loan: financial wealth only, nothing to choose.
        val before = get(admin, "/api/v1/dashboard/global?period=ALL")["netWorth"]
        assertFalse(before["available"].asBoolean())
        assertEquals(BigDecimal("50000"), dec(before["net"]))

        // Home held at 50 %, valued 300 000 since two months ago (250 000 at purchase); a car loan and a mortgage.
        val home = post(admin, "/api/v1/properties", mapOf(
            "name" to "Maison", "usage" to "MAIN_RESIDENCE", "ownershipPct" to "50", "acquisitionDate" to today.minusDays(20).toString(), "acquisitionPrice" to "250000",
        ), 201)["propertyId"].asLong()
        post(admin, "/api/v1/properties/$home/values", mapOf("valueDate" to today.minusDays(5).toString(), "value" to "300000"), 201)
        post(admin, "/api/v1/loans", mapOf(
            "name" to "Prêt maison", "kind" to "MORTGAGE", "propertyId" to home, "principal" to "200000", "annualRate" to "0.03",
            "durationMonths" to 240, "startDate" to today.minusDays(20).toString(), "ownershipPct" to "50",
        ), 201)
        post(admin, "/api/v1/loans", mapOf(
            "name" to "Auto", "kind" to "CAR", "principal" to "10000", "annualRate" to "0.05", "durationMonths" to 48, "startDate" to today.minusDays(10).toString(),
        ), 201)

        val nw = get(admin, "/api/v1/dashboard/global?period=ALL")["netWorth"]
        assertTrue(nw["available"].asBoolean() && nw["included"].asBoolean())
        assertEquals(BigDecimal("50000"), dec(nw["financial"]))
        assertEquals(BigDecimal("150000"), dec(nw["realEstate"]))
        // No instalment paid yet: half the mortgage + the car loan.
        assertEquals(BigDecimal("110000"), dec(nw["debt"]))
        assertEquals(BigDecimal("200000"), dec(nw["gross"]))
        assertEquals(BigDecimal("90000"), dec(nw["net"]))
        assertEquals(2, nw["loans"].size())
        val alloc = nw["allocationByClass"].associate { it["key"].asString() to dec(it["weight"]) }
        assertEquals(BigDecimal("0.75"), alloc["PROPERTIES"])

        // History: nothing before the purchase, 125 000 then 150 000 after the valuation; loans from their start.
        val pts = nw["series"]
        val first = pts.first()
        assertEquals(0, dec(first["realEstate"]).signum())
        assertEquals(0, dec(first["debt"]).signum())
        val mid = pts.first { LocalDate.parse(it["date"].asString()) == today.minusDays(15) }
        assertEquals(BigDecimal("125000"), dec(mid["realEstate"]))
        assertEquals(BigDecimal("100000"), dec(mid["debt"]))
        assertEquals(BigDecimal("150000"), dec(pts.last()["realEstate"]))

        // A filter leaves real estate and loans out.
        val filtered = get(admin, "/api/v1/dashboard/global?period=ALL&accounts=$bank")["netWorth"]
        assertTrue(filtered["available"].asBoolean())
        assertFalse(filtered["included"].asBoolean())
        assertEquals(BigDecimal("50000"), dec(filtered["net"]))
    }

    @Test
    fun `a position recording a property is counted once, as real estate`() {
        val admin = newWorkspace()
        val acc = account(admin, "Immo", "REAL_ESTATE")
        val pos = position(admin, acc, "APPT", "REAL_ESTATE", "NONE")
        val bank = account(admin, "Banque", "SAVINGS")
        val cash = position(admin, bank, "CC", "CASH", "NONE")
        op(admin, pos, LocalDate.now().minusDays(10).toString(), "DEPOSIT", "200000")
        op(admin, cash, LocalDate.now().minusDays(10).toString(), "DEPOSIT", "10000")
        history.processQueue()
        post(admin, "/api/v1/properties", mapOf("name" to "Appartement", "usage" to "SECONDARY_RESIDENCE", "positionId" to pos), 201)
        val nw = get(admin, "/api/v1/dashboard/global?period=ALL")["netWorth"]
        assertEquals(BigDecimal("10000"), dec(nw["financial"]))
        assertEquals(BigDecimal("200000"), dec(nw["realEstate"]))
        assertEquals(BigDecimal("210000"), dec(nw["gross"]))
        assertEquals(BigDecimal("10000"), dec(nw["series"].last()["financial"]))
        assertTrue(nw["allocationByClass"].none { it["key"].asString() == "REAL_ESTATE" })
    }
}
