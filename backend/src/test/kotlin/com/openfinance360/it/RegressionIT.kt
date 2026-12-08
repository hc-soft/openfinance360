package com.openfinance360.it

import com.openfinance360.history.HistoryService
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import kotlin.test.assertEquals

/**
 * Regression tests: fixed reference datasets (src/test/resources/regression) loaded through the API,
 * with expected values, gains and performance at a given date.
 */
class RegressionIT : IntegrationTest() {
    @Autowired lateinit var history: HistoryService
    @Autowired lateinit var jdbc: JdbcClient

    private fun close(expected: String, actual: BigDecimal?, label: String) =
        assertEquals(BigDecimal(expected).setScale(2, RoundingMode.HALF_EVEN), actual?.setScale(2, RoundingMode.HALF_EVEN), label)

    @Test
    fun `dataset 2025 Q1`() = run("regression/dataset-2025q1.json")

    private fun run(resource: String) {
        val data = mapper.readTree(javaClass.classLoader.getResourceAsStream(resource))
        val admin = newWorkspace()
        val accounts = data["accounts"].associate { it["key"].asString() to account(admin, it["name"].asString(), it["type"].asString()) }
        val positions = data["positions"].associate { p ->
            val id = position(admin, accounts.getValue(p["account"].asString()), p["code"].asString(), p["class"].asString(), p["interest"]?.asString() ?: "NONE")
            p["rates"]?.forEach { r -> post(admin, "/api/v1/positions/$id/rates", mapOf("annualRate" to r["rate"].asString(), "effectiveDate" to r["from"].asString()), 201) }
            val assetId = get(admin, "/api/v1/positions/$id")["position"]["assetId"].asLong()
            p["prices"]?.properties()?.forEach { (d, v) -> post(admin, "/api/v1/prices", mapOf("assetId" to assetId, "priceDate" to d, "price" to v.asString()), 201) }
            p["key"].asString() to id
        }
        for (o in data["operations"]) {
            when {
                o.has("transfer") -> o["transfer"].let { t ->
                    post(admin, "/api/v1/operations/transfer", mapOf("fromPositionId" to positions[t["from"].asString()], "toPositionId" to positions[t["to"].asString()],
                        "operationDate" to t["date"].asString(), "amount" to t["amount"].asString()), 201)
                }
                o.has("income") -> o["income"].let { t ->
                    post(admin, "/api/v1/operations/income", mapOf("sourcePositionId" to positions[t["from"].asString()], "destinationPositionId" to positions[t["to"].asString()],
                        "operationDate" to t["date"].asString(), "amount" to t["amount"].asString()), 201)
                }
                else -> op(admin, positions.getValue(o["position"].asString()), o["date"].asString(), o["type"].asString(), o["amount"].asString(), o["quantity"]?.asString())
            }
        }
        history.processQueue()

        val exp = data["expected"]
        val asOf = exp["asOf"].asString()
        for ((key, e) in exp["positions"].properties()) {
            val s = get(admin, "/api/v1/positions/${positions[key]}?asOf=$asOf")["summary"]
            for ((field, v) in e.properties()) close(v.asString(), s[field]?.asString()?.let { BigDecimal(it) }, "$key.$field")
        }
        // Stored daily history gives the same workspace totals.
        val totals = jdbc.sql("select sum(value), sum(cumulative_net_deposits), sum(cumulative_gain) from daily_position_value where workspace_id = ? and value_date = ?")
            .params(admin.workspaceId!!, LocalDate.parse(asOf)).query { rs, _ -> Triple(rs.getBigDecimal(1), rs.getBigDecimal(2), rs.getBigDecimal(3)) }.single()
        close(exp["workspace"]["value"].asString(), totals.first, "workspace.value")
        close(exp["workspace"]["netDeposits"].asString(), totals.second, "workspace.netDeposits")
        close(exp["workspace"]["totalGain"].asString(), totals.third, "workspace.totalGain")
    }
}
