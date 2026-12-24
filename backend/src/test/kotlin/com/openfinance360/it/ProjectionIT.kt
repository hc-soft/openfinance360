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
    @Autowired lateinit var jdbc: org.springframework.jdbc.core.simple.JdbcClient

    private fun dec(n: tools.jackson.databind.JsonNode) = BigDecimal(n.asString()).stripTrailingZeros()

    @Test
    fun `contract management fee on units of account and ongoing charges lower the projection`() {
        val admin = newWorkspace()
        val av = account(admin, "Assurance vie")
        val etf = position(admin, av, "WLD", "ETF_EQUITY")
        val fe = position(admin, av, "FE", "EURO_FUND", "DAILY", socialChargesRate = "0")
        val etfAsset = get(admin, "/api/v1/positions/$etf")["position"]["assetId"].asLong()
        val d = LocalDate.now().minusDays(20)
        op(admin, etf, d.toString(), "DEPOSIT", "10000", "100")
        post(admin, "/api/v1/prices", mapOf("assetId" to etfAsset, "priceDate" to d.toString(), "price" to "100"), 201)
        op(admin, fe, d.toString(), "DEPOSIT", "10000")
        history.processQueue()
        put(admin, "/api/v1/assets/$etfAsset/projection", mapOf("growth" to mapOf("central" to "0.07")))
        val before = get(admin, "/api/v1/projection?years=10")["scenarios"].first { it["scenario"].asString() == "CENTRAL" }["points"].last()["total"]

        val accountBody = get(admin, "/api/v1/accounts/$av")["account"]
        put(admin, "/api/v1/accounts/$av", mapOf("name" to "Assurance vie", "accountTypeId" to accountBody["accountTypeId"].asLong(), "managementFeeRate" to "0.0075"))
        put(admin, "/api/v1/accounts/$av", mapOf("name" to "Assurance vie", "accountTypeId" to accountBody["accountTypeId"].asLong(), "managementFeeRate" to "0.5"), 400)
        assertEquals(BigDecimal("0.0075"), dec(get(admin, "/api/v1/accounts/$av")["account"]["managementFeeRate"]))
        val asset = get(admin, "/api/v1/assets/$etfAsset")
        put(admin, "/api/v1/assets/$etfAsset", mapOf("name" to asset["name"].asString(), "code" to asset["code"].asString(),
            "assetClassId" to asset["assetClassId"].asLong(), "ongoingChargesRate" to "0.0025"))

        val r = get(admin, "/api/v1/projection?years=10")
        val fees = r["positions"].associate { it["positionId"].asLong() to dec(it["feeRate"]) }
        // The contract fee applies to the unit of account only; the euro fund's rate is already net.
        assertEquals(BigDecimal("0.01"), fees.getValue(etf))
        assertEquals(BigDecimal.ZERO, fees.getValue(fe).stripTrailingZeros())
        val after = r["scenarios"].first { it["scenario"].asString() == "CENTRAL" }["points"].last()["total"]
        val drop = dec(before).toDouble() - dec(after).toDouble()
        val expected = 10_000 * Math.pow(1.07, 10.0) * (1 - Math.pow(0.99, 10.0))
        assertTrue(kotlin.math.abs(drop - expected) < 0.01 * expected, "drop $drop, expected about $expected")
    }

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
        assertEquals(listOf("PESSIMISTIC", "PRUDENT", "CENTRAL", "OPTIMISTIC"), r["scenarios"].values().map { it["scenario"].asString() }.toList())
        // No pessimistic value entered: the class default (2.5 %) is capped to the prudent 2 %, so both scenarios match.
        assertEquals(totals.getValue("PRUDENT"), totals.getValue("PESSIMISTIC"))
        assertTrue(totals.getValue("PRUDENT") < totals.getValue("CENTRAL") && totals.getValue("CENTRAL") < totals.getValue("OPTIMISTIC"))
        // Average annualised return of each scenario, weighted by the composition: between the livret's 3 % and the ETF's rate.
        val avg = r["averageReturns"].associate { it["scenario"].asString() to dec(it["annualReturn"]).toDouble() }
        assertEquals(listOf(10, 25, 50, 75), r["averageReturns"].values().map { it["percentile"].asInt() }.toList())
        assertTrue(avg.getValue("CENTRAL") > 0.03 && avg.getValue("CENTRAL") < 0.05, "central ${avg["CENTRAL"]}")
        assertTrue(avg.getValue("PESSIMISTIC") <= avg.getValue("PRUDENT"))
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

    @Test
    fun `asset types share assumptions, assets override them`() {
        val admin = newWorkspace()
        val bank = account(admin, "Banque H", "SAVINGS")
        val bank2 = account(admin, "Banque P", "SAVINGS")
        val la1 = position(admin, bank, "LA-H", "SAVINGS", "FORTNIGHT", socialChargesRate = "0")
        val la2 = position(admin, bank2, "LA-P", "SAVINGS", "FORTNIGHT", socialChargesRate = "0")
        val a1 = get(admin, "/api/v1/positions/$la1")["position"]["assetId"].asLong()
        val a2 = get(admin, "/api/v1/positions/$la2")["position"]["assetId"].asLong()
        val d = LocalDate.now().minusDays(20).toString()
        op(admin, la1, d, "DEPOSIT", "10000")
        op(admin, la2, d, "DEPOSIT", "10000")
        history.processQueue()
        val savings = listId(admin, "ASSET_CLASS", "SAVINGS")

        val type = post(admin, "/api/v1/asset-types", mapOf("name" to "Livret test", "assetClassId" to savings, "assetIds" to listOf(a1, a2)), 201)
        val typeId = type["assetTypeId"].asLong()
        assertEquals("RATE", type["kind"].asString())
        assertEquals(2, type["assets"].size())
        post(admin, "/api/v1/asset-types", mapOf("name" to "livret TEST", "assetClassId" to savings), 400)
        post(admin, "/api/v1/asset-types/$typeId/projection/rates", mapOf("annualRate" to "0.02", "effectiveDate" to "2000-01-01"), 201)
        put(admin, "/api/v1/asset-types/$typeId/projection", mapOf("growth" to mapOf("central" to "0.015")))

        // The asset sees its type's rates and values as what it follows.
        val p1 = get(admin, "/api/v1/assets/$a1/projection")
        assertEquals("Livret test", p1["assetTypeName"].asString())
        assertEquals(1, p1["typeRates"].size())
        assertEquals(BigDecimal("0.015"), dec(p1["defaultGrowth"]["central"]))
        assertEquals("Livret test", get(admin, "/api/v1/assets/$a1")["assetTypeName"].asString())

        // Both positions earn the type's 2 %; an asset rate starting later overrides it for that asset only.
        val r1 = get(admin, "/api/v1/projection?years=5")
        val rates = r1["positions"].associate { it["positionId"].asLong() to dec(it["growth"]["central"]) }
        assertEquals(BigDecimal("0.02"), rates[la1])
        assertEquals(BigDecimal("0.02"), rates[la2])
        assertEquals("Livret test", r1["positions"].first()["assetTypeName"].asString())
        post(admin, "/api/v1/assets/$a2/projection/rates", mapOf("annualRate" to "0.03", "effectiveDate" to "2010-01-01"), 201)
        val r2 = get(admin, "/api/v1/projection?years=5").let { r -> r["positions"].associate { it["positionId"].asLong() to dec(it["growth"]["central"]) } }
        assertEquals(BigDecimal("0.02"), r2[la1])
        assertEquals(BigDecimal("0.03"), r2[la2])

        // Removing an asset from the type; deleting the type.
        put(admin, "/api/v1/asset-types/$typeId", mapOf("name" to "Livret test", "assetClassId" to savings, "assetIds" to listOf(a1)))
        assertTrue(get(admin, "/api/v1/assets/$a2/projection").path("assetTypeId").let { it.isMissingNode || it.isNull })
        delete(admin, "/api/v1/asset-types/$typeId")
        assertTrue(get(admin, "/api/v1/assets/$a1").path("assetTypeId").let { it.isMissingNode || it.isNull })
        val reader = memberOf(admin, Role.READER)
        post(reader, "/api/v1/asset-types", mapOf("name" to "X", "assetClassId" to savings), 403)
    }

    @Test
    fun `dca plans with an end date and dca simulations by class or asset`() {
        val admin = newWorkspace()
        val acc = account(admin, "PEA", "CTO")
        val w1 = position(admin, acc, "W1", "ETF_EQUITY")
        val w2 = position(admin, acc, "W2", "ETF_EQUITY")
        val w1Asset = get(admin, "/api/v1/positions/$w1")["position"]["assetId"].asLong()
        val w2Asset = get(admin, "/api/v1/positions/$w2")["position"]["assetId"].asLong()
        val d = LocalDate.now().minusDays(20).toString()
        op(admin, w1, d, "DEPOSIT", "3000", "30")
        op(admin, w2, d, "DEPOSIT", "1000", "10")
        post(admin, "/api/v1/prices", mapOf("assetId" to w1Asset, "priceDate" to d, "price" to "100"), 201)
        post(admin, "/api/v1/prices", mapOf("assetId" to w2Asset, "priceDate" to d, "price" to "100"), 201)
        history.processQueue()

        // A half-yearly DCA plan of 600 that ends within two years: 4 occurrences at most.
        val next = LocalDate.now().plusDays(10)
        post(admin, "/api/v1/recurring", mapOf(
            "positionId" to w1, "operationTypeId" to listId(admin, "OPERATION_TYPE", "DEPOSIT"), "amount" to "600",
            "frequency" to "SEMIANNUAL", "nextDate" to next.toString(), "endDate" to next.plusMonths(18).toString(),
        ), 201)
        post(admin, "/api/v1/recurring", mapOf(
            "positionId" to w1, "operationTypeId" to listId(admin, "OPERATION_TYPE", "DEPOSIT"), "amount" to "1",
            "frequency" to "MONTHLY", "nextDate" to next.toString(), "endDate" to next.minusDays(1).toString(),
        ), 400)
        val plan = get(admin, "/api/v1/projection?years=5")
        val paid = dec(plan["scenarios"].first { it["scenario"].asString() == "CENTRAL" }["points"].last()["contributions"])
        assertEquals(0, BigDecimal("2400").compareTo(paid))
        assertTrue(plan.path("baseline").let { it.isMissingNode || it.isNull })

        // 100 a month on the equity ETF class, split 3:1 by value, plus 100 a quarter on W2 alone.
        val cls = listId(admin, "ASSET_CLASS", "ETF_EQUITY")
        val sim = get(admin, "/api/v1/projection?years=5&recurring=false&dca=CLASS:$cls:100:MONTHLY&dca=ASSET:$w2Asset:100:QUARTERLY&dca=ASSET:999999:100:YEARLY")
        val sims = sim["flows"].filter { it["source"].asString() == "SIMULATION" }
        assertEquals(3, sims.size)
        val byPos = sims.groupBy { it["positionId"].asLong() }
        assertEquals(BigDecimal("75"), dec(byPos.getValue(w1).single()["amount"]))
        assertEquals(setOf(25, 100), byPos.getValue(w2).map { dec(it["amount"]).toInt() }.toSet())
        assertEquals(listOf(2), sim["unmatchedSimulations"].values().map { it.asInt() }.toList())
        val central = sim["scenarios"].first { it["scenario"].asString() == "CENTRAL" }["points"].last()
        assertEquals(0, BigDecimal("8000").compareTo(dec(central["contributions"])))
        val baseline = sim["baseline"].last()
        assertEquals(0, dec(baseline["contributions"]).signum())
        assertTrue(dec(central["total"]) > dec(baseline["total"]))
        get(admin, "/api/v1/projection?dca=CLASS:$cls:-5:MONTHLY", 400)
        get(admin, "/api/v1/projection?dca=FOO:1:5", 400)
    }

    @Test
    fun `dated rates of the asset type drive the real interest, a position rate overrides them`() {
        val admin = newWorkspace()
        val bank = account(admin, "Banque", "SAVINGS")
        val bank2 = account(admin, "Banque 2", "SAVINGS")
        val p1 = position(admin, bank, "FE1", "EURO_FUND", "DAILY", socialChargesRate = "0")
        val p2 = position(admin, bank2, "FE2", "EURO_FUND", "DAILY", socialChargesRate = "0")
        val a1 = get(admin, "/api/v1/positions/$p1")["position"]["assetId"].asLong()
        val a2 = get(admin, "/api/v1/positions/$p2")["position"]["assetId"].asLong()
        val d = LocalDate.now().minusDays(40).toString()
        op(admin, p1, d, "DEPOSIT", "36500")
        op(admin, p2, d, "DEPOSIT", "36500")
        history.processQueue()
        fun accrued(p: Long) = BigDecimal(get(admin, "/api/v1/positions/$p")["summary"]["accruedInterest"].asString())
        assertEquals(0, accrued(p1).signum())

        // One rate on the type: both positions earn it, in their summary and in their stored history.
        val euro = listId(admin, "ASSET_CLASS", "EURO_FUND")
        val type = post(admin, "/api/v1/asset-types", mapOf("name" to "Fonds euros test", "assetClassId" to euro, "assetIds" to listOf(a1, a2)), 201)["assetTypeId"].asLong()
        post(admin, "/api/v1/asset-types/$type/projection/rates", mapOf("annualRate" to "0.03", "effectiveDate" to "2000-01-01"), 201)
        assertTrue(accrued(p1) > BigDecimal("100"), "accrued ${accrued(p1)}")
        assertEquals(0, accrued(p1).compareTo(accrued(p2)))
        assertEquals("TYPE", get(admin, "/api/v1/positions/$p1")["inheritedRates"].first()["source"].asString())
        history.processQueue()
        val stored = jdbc.sql("select accrued_interest from daily_position_value where position_id = ? order by value_date desc limit 1")
            .param(p1).query(BigDecimal::class.java).single()
        assertTrue(stored > BigDecimal("100"), "stored $stored")

        // A rate on the position starting the same day wins over the type for that position only.
        post(admin, "/api/v1/positions/$p2/rates", mapOf("annualRate" to "0", "effectiveDate" to "2000-01-01"), 201)
        assertEquals(0, accrued(p2).signum())
        assertTrue(accrued(p1) > BigDecimal("100"))

        // Leaving the type: no rate any more.
        put(admin, "/api/v1/asset-types/$type", mapOf("name" to "Fonds euros test", "assetClassId" to euro, "assetIds" to listOf(a2)))
        assertEquals(0, accrued(p1).signum())
    }

    @Test
    fun `the projection starts from the dashboard's value, estimated interest counted once`() {
        val admin = newWorkspace()
        val fund = position(admin, account(admin, "AV"), "FE", "EURO_FUND", "DAILY") // workspace rate (17.2 %)
        val start = LocalDate.now().minusDays(40)
        post(admin, "/api/v1/positions/$fund/rates", mapOf("annualRate" to "0.03", "effectiveDate" to start.toString()), 201)
        op(admin, fund, start.toString(), "DEPOSIT", "36500")
        history.processQueue()
        val summary = get(admin, "/api/v1/dashboard/summary?period=ALL")
        assertTrue(BigDecimal(summary["estimatedInterestNet"].asString()) > BigDecimal("50"))
        for (s in get(admin, "/api/v1/projection?years=5")["scenarios"]) {
            assertEquals(summary["value"].asString().toDouble(), s["points"].first()["total"].asString().toDouble(), 0.01)
        }
    }

    @Test
    fun `new workspaces get the predefined asset types, an existing type of the same name is kept`() {
        val admin = newWorkspace()
        val types = get(admin, "/api/v1/asset-types")
        val byName = (0 until types.size()).map { types[it] }.associateBy { it["name"].asString() }
        assertTrue(byName.keys.containsAll(listOf("Livret A", "LDDS", "LEP", "Fonds euros", "ETF MSCI World", "SCPI de rendement")))
        val livretA = byName.getValue("Livret A")
        assertEquals("RATE", livretA["kind"].asString())
        val r = livretA["rates"]
        val rates = (0 until r.size()).map { r[it] }.map { it["effectiveDate"].asString() to dec(it["annualRate"]) }
        assertEquals("2026-08-01" to BigDecimal("0.017"), rates.maxBy { it.first })
        val scpi = get(admin, "/api/v1/asset-types/${byName.getValue("SCPI de rendement")["assetTypeId"].asLong()}/projection")
        assertEquals(BigDecimal("0.045"), dec(scpi["yield"]["central"]))

        // Seeding again adds nothing; a type named another way ("LIVRET-A") stands for the predefined one.
        assertEquals(emptyList(), com.openfinance360.projection.AssetTypeCatalog.seed(jdbc, admin.workspaceId!!, "test"))
        delete(admin, "/api/v1/asset-types/${livretA["assetTypeId"].asLong()}")
        val savings = listId(admin, "ASSET_CLASS", "SAVINGS")
        post(admin, "/api/v1/asset-types", mapOf("name" to "LIVRET-A", "assetClassId" to savings), 201)
        assertEquals(emptyList(), com.openfinance360.projection.AssetTypeCatalog.seed(jdbc, admin.workspaceId!!, "test"))
    }
}
