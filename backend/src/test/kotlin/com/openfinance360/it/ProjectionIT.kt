package com.openfinance360.it

import com.openfinance360.history.HistoryService
import com.openfinance360.workspace.Role
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ProjectionIT : IntegrationTest() {
    @Autowired lateinit var history: HistoryService

    private fun dec(n: tools.jackson.databind.JsonNode) = BigDecimal(n.asString()).stripTrailingZeros()

    @Test
    fun `assumptions per asset, dated rates and the projection by scenario`() {
        val admin = newWorkspace()
        val acc = account(admin, "Courtier", "CTO")
        val etf = position(admin, acc, "WORLD", "ETF_EQUITY")
        val etfAsset = get(admin, "/api/v1/positions/$etf")["position"]["assetId"].asLong()
        val bank = account(admin, "Banque", "SAVINGS")
        val livret = position(admin, bank, "LA", "SAVINGS", "FORTNIGHT", socialChargesRate = "0")
        val livretAsset = get(admin, "/api/v1/positions/$livret")["position"]["assetId"].asLong()
        val d = LocalDate.now().minusDays(20)
        op(admin, etf, d.toString(), "DEPOSIT", "10000", "100")
        post(admin, "/api/v1/prices", mapOf("assetId" to etfAsset, "priceDate" to d.toString(), "price" to "100"), 201)
        op(admin, livret, d.toString(), "DEPOSIT", "20000")
        history.processQueue()

        // Defaults of the class until the user sets values.
        val p0 = get(admin, "/api/v1/assets/$etfAsset/projection")
        assertEquals("MARKET", p0["kind"].asString())
        assertEquals(BigDecimal("0.07"), dec(p0["defaultGrowth"]["central"]))
        assertTrue(p0["growth"].path("central").let { it.isMissingNode || it.isNull })

        put(admin, "/api/v1/assets/$etfAsset/projection", mapOf("growth" to mapOf("prudent" to "0.02", "central" to "0.05", "optimistic" to "0.08")))
        post(admin, "/api/v1/assets/$livretAsset/projection/rates", mapOf("annualRate" to "0.03", "effectiveDate" to "2000-01-01"), 201)
        post(admin, "/api/v1/assets/$livretAsset/projection/rates", mapOf("annualRate" to "0.03", "effectiveDate" to "2000-01-01"), 400)
        assertEquals(1, get(admin, "/api/v1/assets/$livretAsset/projection")["rates"].size())

        val r = get(admin, "/api/v1/projection?years=10")
        assertEquals(listOf(5, 10), r["horizons"].values().map { it.asInt() }.toList())
        assertEquals(BigDecimal("30000").stripTrailingZeros(), dec(r["startValue"]))
        val totals = r["scenarios"].associate { it["scenario"].asString() to dec(it["points"].last()["total"]) }
        assertTrue(totals.getValue("PRUDENT") < totals.getValue("CENTRAL") && totals.getValue("CENTRAL") < totals.getValue("OPTIMISTIC"))
        // ETF at 5 % over 10 years and livret at 3 % (no charges) credited each year end, within rounding of the monthly steps.
        val central = totals.getValue("CENTRAL").toDouble()
        val expected = 10_000 * Math.pow(1.05, 10.0) + 20_000 * Math.pow(1.03, 10.0)
        assertTrue(kotlin.math.abs(central - expected) < 0.01 * expected, "central $central, expected about $expected")
        val etfLine = r["positions"].first { it["positionId"].asLong() == etf }
        assertTrue(etfLine["customised"].asBoolean())
        assertEquals(2, etfLine["atHorizons"]["CENTRAL"].size())

        // A monthly amount and a recurring transfer from the livret to the ETF.
        post(admin, "/api/v1/recurring", mapOf(
            "positionId" to etf, "operationTypeId" to listId(admin, "OPERATION_TYPE", "TRANSFER"), "destinationPositionId" to livret,
            "amount" to "100", "frequency" to "MONTHLY", "nextDate" to LocalDate.now().plusDays(3).toString(),
        ), 201)
        val withFlows = get(admin, "/api/v1/projection?years=5&monthlyAmount=200&monthlyPositionId=$livret")
        assertEquals(2, withFlows["flows"].size())
        val last = withFlows["scenarios"].first { it["scenario"].asString() == "CENTRAL" }["points"].last()
        assertEquals(BigDecimal("12000").stripTrailingZeros(), dec(last["contributions"]))
        get(admin, "/api/v1/projection?years=5&monthlyAmount=200", 400)

        // Readers see the projection but cannot change assumptions.
        val reader = memberOf(admin, Role.READER)
        put(reader, "/api/v1/assets/$etfAsset/projection", mapOf("growth" to mapOf("central" to "0.1")), 403)
        get(reader, "/api/v1/projection")
    }
}
