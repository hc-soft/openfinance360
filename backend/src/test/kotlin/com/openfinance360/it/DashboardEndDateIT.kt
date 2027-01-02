package com.openfinance360.it

import com.openfinance360.history.HistoryService
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.assertEquals

class DashboardEndDateIT : IntegrationTest() {
    @Autowired lateinit var history: HistoryService

    private fun dec(n: JsonNode) = BigDecimal(BigDecimal(n.asString()).stripTrailingZeros().toPlainString())

    @Test
    fun `the dashboards can stop at a past date`() {
        val admin = newWorkspace()
        val bank = account(admin, "Banque", "SAVINGS")
        val cash = position(admin, bank, "CC", "CASH", "NONE")
        val later = position(admin, bank, "LATER", "CASH", "NONE")
        val today = LocalDate.now()
        val end = today.minusDays(20)
        op(admin, cash, today.minusDays(40).toString(), "DEPOSIT", "1000")
        op(admin, cash, today.minusDays(10).toString(), "DEPOSIT", "500")
        // Opened after the end date: absent at that date.
        op(admin, later, today.minusDays(5).toString(), "DEPOSIT", "200")
        history.processQueue()
        post(admin, "/api/v1/loans", mapOf("name" to "Auto", "kind" to "CAR", "principal" to "10000", "annualRate" to "0.05", "durationMonths" to 48, "startDate" to today.minusDays(10).toString()), 201)

        val g = get(admin, "/api/v1/dashboard/global?period=ALL&to=$end")
        assertEquals(end.toString(), g["summary"]["asOf"].asString())
        assertEquals(BigDecimal("1000"), dec(g["summary"]["value"]))
        assertEquals(end.toString(), g["series"].last()["date"].asString())
        assertEquals(listOf(cash), g["positions"].toList().map { it["positionId"].asLong() })
        // The loan taken after the end date is not owed yet.
        assertEquals(BigDecimal("1000"), dec(g["netWorth"]["net"]))
        assertEquals(0, g["netWorth"]["loans"].size())

        val d = get(admin, "/api/v1/dashboard/detailed?period=1M&to=$end")
        assertEquals(1, d["assets"].size())
        assertEquals(BigDecimal("1000"), dec(d["assets"].single()["value"]))

        // A later date is today's situation.
        val now = get(admin, "/api/v1/dashboard/summary?period=ALL&to=${today.plusDays(30)}")
        assertEquals(BigDecimal("1700"), dec(now["value"]))
    }
}
