package com.openfinance360.it

import com.openfinance360.history.HistoryService
import com.openfinance360.workspace.Role
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ProjectionPlanIT : IntegrationTest() {
    @Autowired lateinit var history: HistoryService

    private fun dec(n: tools.jackson.databind.JsonNode) = BigDecimal(BigDecimal(n.asString()).stripTrailingZeros().toPlainString())
    private fun central(r: tools.jackson.databind.JsonNode) = r["scenarios"].first { it["scenario"].asString() == "CENTRAL" }["points"]

    @Test
    fun `DCA per year replaces the plan, and one-off events`() {
        val admin = newWorkspace()
        val bank = account(admin, "Banque", "SAVINGS")
        val a = position(admin, bank, "CA", "CASH", "NONE")
        val b = position(admin, bank, "CB", "CASH", "NONE")
        val today = LocalDate.now()
        op(admin, a, today.minusDays(10).toString(), "DEPOSIT", "30000")
        op(admin, b, today.minusDays(10).toString(), "DEPOSIT", "10000")
        history.processQueue()
        val assetA = get(admin, "/api/v1/positions/$a")["position"]["assetId"].asLong()
        // A monthly plan of 100 into A.
        post(admin, "/api/v1/recurring", mapOf(
            "positionId" to a, "operationTypeId" to listId(admin, "OPERATION_TYPE", "DEPOSIT"), "amount" to "100", "frequency" to "MONTHLY",
            "nextDate" to today.plusDays(3).toString(),
        ), 201)
        val y1 = today.year + 1
        val y3 = today.year + 3
        // 1 500 a quarter (6 000 a year) on A for three years, then 0 the year after: the plan stops for those 4 years.
        val plan = post(admin, "/api/v1/projection-plan/dca", mapOf("assetId" to assetA, "fromYear" to y1, "toYear" to y3, "amount" to "1500", "frequency" to "QUARTERLY"))
        assertEquals(3, plan["dcaYears"].size())
        assertEquals(0, BigDecimal("1500").compareTo(dec(plan["dcaYears"][0]["amount"])))
        assertEquals(0, BigDecimal("6000").compareTo(dec(plan["dcaYears"][0]["yearlyAmount"])))
        post(admin, "/api/v1/projection-plan/dca", mapOf("assetId" to assetA, "fromYear" to y3 + 1, "amount" to "0"))
        // Same years again: updated, not duplicated.
        assertEquals(4, post(admin, "/api/v1/projection-plan/dca", mapOf("assetId" to assetA, "fromYear" to y1, "toYear" to y3, "amount" to "1500", "frequency" to "QUARTERLY"))["dcaYears"].size())
        post(admin, "/api/v1/projection-plan/dca", mapOf("assetId" to assetA, "fromYear" to y3, "toYear" to y1, "amount" to "1"), 400)

        // A car of 20 000 spread over the wealth, an inheritance of 15 000 into B.
        post(admin, "/api/v1/projection-plan/events", mapOf("label" to "Voiture", "eventDate" to LocalDate.of(y1, 6, 15).toString(), "amount" to "-20000"), 201)
        val ev = post(admin, "/api/v1/projection-plan/events", mapOf("label" to "Héritage", "eventDate" to LocalDate.of(y1, 9, 1).toString(), "amount" to "15000", "positionId" to b), 201)
        assertEquals(2, ev["events"].size())
        post(admin, "/api/v1/projection-plan/events", mapOf("label" to "X", "eventDate" to today.toString(), "amount" to "0"), 400)

        val years = 6
        val r = get(admin, "/api/v1/projection?years=$years")
        val pts = central(r)
        val recurringLine = r["flows"].first { it["source"].asString() == "RECURRING" }
        assertEquals(listOf(y1, y1 + 1, y3, y3 + 1), recurringLine["skipYears"].values().map { it.asInt() }.toList())
        assertTrue(r["flows"].any { it["source"].asString() == "DCA_YEAR" && it["label"].asString().isNotEmpty() })
        assertTrue(r["flows"].any { it["source"].asString() == "EVENT" && it["prorata"].asBoolean() })
        // Paid in over the horizon: plan months outside the 4 replaced years + 3 × 6 000 − 20 000 + 15 000.
        val without = get(admin, "/api/v1/projection?years=$years&plan=false")
        val planOnly = dec(central(without)[years]["contributions"]).toDouble()
        val replacedMonths = 4 * 12
        val expected = planOnly - replacedMonths * 100 + 3 * 6000 - 20000 + 15000
        assertEquals(expected, dec(pts[years]["contributions"]).toDouble(), 1.0)
        // Cash earns nothing: the total is the start plus what was paid in.
        assertEquals(40000 + expected, dec(pts[years]["total"]).toDouble(), 1.0)
        val bLine = r["positions"].first { it["positionId"].asLong() == b }
        // B: 10 000, its share of the car (pro rata to the wealth when it is bought), then the inheritance. That wealth
        // depends on the day of the run: what is left of this year's monthly plan, and the quarters paid before the car.
        val monthlyLeft = generateSequence(today.plusDays(3)) { it.plusMonths(1) }.takeWhile { it.year == today.year }.count()
        // The projection moves month by month from today: the car is shared out at the end of the month that holds it.
        val bought = (1..years * 12).map { today.plusMonths(it.toLong()) }.first { !it.isBefore(LocalDate.of(y1, 6, 15)) }
        val quarters = generateSequence(LocalDate.of(y1, 1, minOf(today.dayOfMonth, 28))) { it.plusMonths(3) }.takeWhile { !it.isAfter(bought) }.count()
        val wealth = 40000.0 + 100 * monthlyLeft + 1500 * quarters
        assertEquals(10000 + 15000 - 20000 * 10000 / wealth, dec(bLine["atHorizons"]["CENTRAL"].last()).toDouble(), 1.0)

        val reader = memberOf(admin, Role.READER)
        get(reader, "/api/v1/projection-plan")
        post(reader, "/api/v1/projection-plan/events", mapOf("label" to "X", "eventDate" to today.toString(), "amount" to "1"), 403)
        val id = get(admin, "/api/v1/projection-plan")["events"][0]["eventId"].asLong()
        delete(admin, "/api/v1/projection-plan/events/$id")
        delete(admin, "/api/v1/projection-plan/dca/${plan["dcaYears"][0]["dcaYearId"].asLong()}")
        assertEquals(3, get(admin, "/api/v1/projection-plan")["dcaYears"].size())
    }
}
