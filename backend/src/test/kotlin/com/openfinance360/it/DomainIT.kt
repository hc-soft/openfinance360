package com.openfinance360.it

import com.openfinance360.history.HistoryService
import com.openfinance360.workspace.Role
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DomainIT : IntegrationTest() {
    @Autowired lateinit var history: HistoryService

    private fun dec(n: tools.jackson.databind.JsonNode) = BigDecimal(n.asString()).stripTrailingZeros()

    @Test
    fun `account, position, operations and dashboard`() {
        val admin = newWorkspace()
        val acc = account(admin, "Alpha Vie")
        val fund = position(admin, acc, "EURO", "EURO_FUND", "DAILY")
        val etf = position(admin, acc, "WORLD", "ETF_EQUITY")
        val y = LocalDate.now().minusDays(10)
        op(admin, fund, y.toString(), "DEPOSIT", "10000")
        op(admin, etf, y.toString(), "DEPOSIT", "1000", "10")
        post(admin, "/api/v1/prices", mapOf("assetId" to get(admin, "/api/v1/positions/$etf")["position"]["assetId"].asLong(), "priceDate" to y.plusDays(1).toString(), "price" to "110"), 201)
        history.processQueue()

        val s = get(admin, "/api/v1/dashboard/summary?period=ALL")
        assertEquals(BigDecimal("11100").stripTrailingZeros(), dec(s["value"]))
        assertEquals(BigDecimal("11000").stripTrailingZeros(), dec(s["netDeposits"]))
        assertEquals(BigDecimal("100").stripTrailingZeros(), dec(s["periodGain"]["gain"]))
        // ALL, not YTD: on the first days of January the year holds fewer points than the history.
        val g = get(admin, "/api/v1/dashboard/global?period=ALL")
        assertEquals(2, g["positions"].size())
        assertTrue(g["series"].size() > 5)
    }

    @Test
    fun `an operation or a price dated in the future keeps the history up to today`() {
        val admin = newWorkspace()
        val current = position(admin, account(admin, "Compte", "SAVINGS"), "CC", "SAVINGS")
        val etf = position(admin, account(admin, "PEA", "PEA"), "WORLD", "ETF_EQUITY")
        val etfAsset = get(admin, "/api/v1/positions/$etf")["position"]["assetId"].asLong()
        val start = LocalDate.now().minusDays(10)
        op(admin, current, start.toString(), "DEPOSIT", "1000")
        op(admin, etf, start.toString(), "DEPOSIT", "500", "5")
        history.processQueue()
        fun points() = get(admin, "/api/v1/dashboard/global?period=ALL").let { it["series"].size() to dec(it["summary"]["value"]) }
        val before = points()
        assertEquals(BigDecimal("1500").stripTrailingZeros(), before.second)

        val later = LocalDate.now().plusDays(20).toString()
        val planned = op(admin, current, later, "WITHDRAWAL", "-50")[0]["operationId"].asLong()
        post(admin, "/api/v1/prices", mapOf("assetId" to etfAsset, "priceDate" to later, "price" to "200"), 201)
        history.processQueue()
        assertEquals(before, points())

        delete(admin, "/api/v1/operations/$planned")
        history.processQueue()
        assertEquals(before, points())
    }

    @Test
    fun `deleting the only past operation clears the history, a planned one left or not`() {
        val admin = newWorkspace()
        val current = position(admin, account(admin, "Compte", "SAVINGS"), "CC", "SAVINGS")
        val past = op(admin, current, LocalDate.now().minusDays(10).toString(), "DEPOSIT", "1000")[0]["operationId"].asLong()
        op(admin, current, LocalDate.now().plusDays(10).toString(), "DEPOSIT", "20")
        history.processQueue()
        delete(admin, "/api/v1/operations/$past")
        history.processQueue()
        assertEquals(0, dec(get(admin, "/api/v1/dashboard/summary?period=ALL")["value"]).signum())
    }

    @Test
    fun `gain percentages are on the average balance, the same everywhere`() {
        val admin = newWorkspace()
        val acc = account(admin, "Livret", "SAVINGS")
        val livret = position(admin, acc, "LIVRET", "SAVINGS")
        val today = LocalDate.now()
        op(admin, livret, today.minusDays(30).toString(), "DEPOSIT", "10000")
        op(admin, livret, today.minusDays(20).toString(), "INTEREST", "100")
        op(admin, livret, today.minusDays(10).toString(), "WITHDRAWAL", "-9900")
        history.processQueue()

        // 11 days at 10,000, 10 at 10,100 and 10 at 200; the gain over net deposits would be 100 %.
        val expected = 100.0 / ((11 * 10_000 + 10 * 10_100 + 10 * 200) / 31.0)
        fun check(n: tools.jackson.databind.JsonNode) = assertEquals(expected, n.asString().toDouble(), 1e-9)
        val s = get(admin, "/api/v1/dashboard/summary?period=ALL")
        check(s["totalGainPct"])
        check(s["periodGain"]["pct"])
        check(get(admin, "/api/v1/dashboard/positions").single()["totalGainPct"])
        check(get(admin, "/api/v1/dashboard/detailed?period=ALL")["assets"].single()["totalGainPct"])
        check(get(admin, "/api/v1/accounts/$acc")["figures"]["totalGainPct"])
        check(get(admin, "/api/v1/positions/$livret")["summary"]["totalGainPct"])
    }

    @Test
    fun `interest net of social charges uses each asset's rate, else the workspace's`() {
        val admin = newWorkspace()
        val acc = account(admin, "Bank", "SAVINGS")
        val livretA = position(admin, acc, "LIVRET_A", "SAVINGS", "DAILY", socialChargesRate = "0")
        val taxable = position(admin, acc, "LIVRET_PLUS", "SAVINGS", "DAILY", socialChargesRate = "0.186")
        val fund = position(admin, account(admin, "AV"), "FE", "EURO_FUND", "DAILY") // workspace rate (17.2 %)
        val start = LocalDate.now().minusDays(30)
        for (p in listOf(livretA, taxable, fund)) {
            post(admin, "/api/v1/positions/$p/rates", mapOf("annualRate" to "0.03", "effectiveDate" to start.minusDays(1).toString()), 201)
            op(admin, p, start.toString(), "DEPOSIT", "10000")
        }
        history.processQueue()

        val lines = get(admin, "/api/v1/dashboard/positions").associateBy { it["positionId"].asLong() }
        fun accrued(p: Long) = BigDecimal(lines.getValue(p)["accruedInterest"].asString())
        fun net(p: Long) = BigDecimal(lines.getValue(p)["accruedInterestNet"].asString())
        assertTrue(accrued(livretA).signum() > 0)
        assertEquals(0, accrued(livretA).compareTo(net(livretA)))
        assertTrue((accrued(taxable) * BigDecimal("0.814") - net(taxable)).abs() < BigDecimal("0.000001"))
        assertTrue((accrued(fund) * BigDecimal("0.828") - net(fund)).abs() < BigDecimal("0.000001"))

        val s = get(admin, "/api/v1/dashboard/summary?period=ALL")
        val expected = net(livretA) + net(taxable) + net(fund)
        assertEquals(0, expected.compareTo(BigDecimal(s["estimatedInterestNet"].asString())))
        val a = get(admin, "/api/v1/accounts/$acc")["figures"]
        assertEquals(0, (net(livretA) + net(taxable)).compareTo(BigDecimal(a["accruedInterestNet"].asString())))
        assertEquals(0, BigDecimal("0.186").compareTo(BigDecimal(get(admin, "/api/v1/positions/$taxable")["position"]["socialChargesRate"].asString())))

        val asset = get(admin, "/api/v1/positions/$fund")["position"]["assetId"].asLong()
        put(admin, "/api/v1/assets/$asset", mapOf("name" to "FE", "code" to "FE", "assetClassId" to listId(admin, "ASSET_CLASS", "EURO_FUND"),
            "interestMethod" to "DAILY", "socialChargesRate" to "1.5"), 400)
    }

    @Test
    fun `an asset without its own tax rate follows its type, else the workspace`() {
        val admin = newWorkspace()
        val types = get(admin, "/api/v1/asset-types").associateBy { it["name"].asString() }
        fun rate(name: String) = types.getValue(name)["socialChargesRate"]?.takeUnless { it.isNull }?.let { dec(it) }
        assertEquals(BigDecimal("0.314"), rate("Livret bancaire"))
        assertEquals(BigDecimal("0.172"), rate("Fonds euros"))
        assertEquals(0, rate("Livret A")!!.signum())
        assertEquals(null, rate("ETF MSCI World"))

        val acc = account(admin, "Bank", "SAVINGS")
        val taxed = position(admin, acc, "SUPER", "SAVINGS", "DAILY")
        val own = position(admin, acc, "OWN", "SAVINGS", "DAILY", socialChargesRate = "0.1")
        val assetOf = { p: Long -> get(admin, "/api/v1/positions/$p")["position"]["assetId"].asLong() }
        val type = types.getValue("Livret bancaire")
        val id = type["assetTypeId"].asLong()
        fun save(rate: String?, expect: Int = 200) = put(admin, "/api/v1/asset-types/$id", mapOf("name" to "Livret bancaire",
            "assetClassId" to type["assetClassId"].asLong(), "assetIds" to listOf(assetOf(taxed), assetOf(own)), "socialChargesRate" to rate), expect)
        fun effective(p: Long) = dec(get(admin, "/api/v1/positions/$p")["position"]["socialChargesRate"])
        save("0.314")
        assertEquals(BigDecimal("0.314"), effective(taxed))
        assertEquals(BigDecimal("0.1"), effective(own))
        save(null)
        assertEquals(BigDecimal("0.172"), effective(taxed))
        save("2", 400)
    }

    @Test
    fun `transfer is neutral on workspace net deposits`() {
        val admin = newWorkspace()
        val a = position(admin, account(admin, "Livret", "SAVINGS"), "LA", "SAVINGS")
        val b = position(admin, account(admin, "AV"), "EUR", "EURO_FUND")
        val d = LocalDate.now().minusDays(5).toString()
        op(admin, a, d, "DEPOSIT", "5000")
        post(admin, "/api/v1/operations/transfer", mapOf("fromPositionId" to a, "toPositionId" to b, "operationDate" to d, "amount" to "2000"), 201)
        history.processQueue()
        val s = get(admin, "/api/v1/dashboard/summary?period=ALL")
        assertEquals(BigDecimal("5000").stripTrailingZeros(), dec(s["netDeposits"]))
        assertEquals(BigDecimal("5000").stripTrailingZeros(), dec(s["value"]))
        // Editing one side updates the other; deleting removes both.
        val ops = get(admin, "/api/v1/operations?positionId=$a").filter { it["operationTypeCode"].asString() == "TRANSFER" }
        val id = ops.first()["operationId"].asLong()
        put(admin, "/api/v1/operations/$id", mapOf("positionId" to a, "operationDate" to d, "operationTypeId" to listId(admin, "OPERATION_TYPE", "TRANSFER"), "amount" to "-1500"))
        assertEquals(BigDecimal("1500").stripTrailingZeros(), dec(get(admin, "/api/v1/operations?positionId=$b")[0]["amount"]))
        delete(admin, "/api/v1/operations/$id")
        assertEquals(0, get(admin, "/api/v1/operations?positionId=$b").size())
    }

    @Test
    fun `income paid to another position`() {
        val admin = newWorkspace()
        val acc = account(admin, "Courtier Gamma")
        val scpi = position(admin, acc, "EFIMMO", "SCPI")
        val fund = position(admin, acc, "FE", "EURO_FUND")
        val d = LocalDate.now().minusDays(3).toString()
        op(admin, scpi, d, "DEPOSIT", "2000", "10")
        post(admin, "/api/v1/operations/income", mapOf("sourcePositionId" to scpi, "destinationPositionId" to fund, "operationDate" to d, "amount" to "30"), 201)
        history.processQueue()
        val scpiDetail = get(admin, "/api/v1/positions/$scpi")["summary"]
        assertEquals(BigDecimal("30").stripTrailingZeros(), dec(scpiDetail["totalGain"]))
        val fundDetail = get(admin, "/api/v1/positions/$fund")["summary"]
        assertEquals(BigDecimal("30").stripTrailingZeros(), dec(fundDetail["value"]))
        assertEquals(BigDecimal("0").stripTrailingZeros(), dec(fundDetail["totalGain"]))
        assertEquals(BigDecimal("2000").stripTrailingZeros(), dec(get(admin, "/api/v1/dashboard/summary?period=ALL")["netDeposits"]))
    }

    @Test
    fun `price change of the assets over a period`() {
        val admin = newWorkspace()
        val acc = account(admin, "PEA", "PEA")
        fun asset(code: String) = get(admin, "/api/v1/positions/${position(admin, acc, code, "ETF_EQUITY")}")["position"]["assetId"].asLong()
        val world = asset("WORLD")
        val single = asset("SINGLE")
        val none = asset("NONE")
        fun price(id: Long, date: String, price: String) = post(admin, "/api/v1/prices", mapOf("assetId" to id, "priceDate" to date, "price" to price), 201)
        price(world, "2026-01-05", "100"); price(world, "2026-02-02", "80"); price(world, "2026-03-02", "120")
        price(single, "2026-03-02", "50")
        fun changes(from: String?, c: Caller = admin) =
            get(c, "/api/v1/assets/price-changes" + (from?.let { "?from=$it" } ?: "")).associateBy { it["assetId"].asLong() }

        // Since the beginning: from the first price. An asset without prices is left out, one price gives no change.
        val all = changes(null)
        assertEquals(dec(all.getValue(world)["change"]), BigDecimal("0.2"))
        assertTrue(all.getValue(single)["change"] == null)
        assertTrue(none !in all)
        // Starts from the last price on or before the baseline date.
        val feb = changes("2026-02-15").getValue(world)
        assertEquals("2026-02-02", feb["startDate"].asString())
        assertEquals(BigDecimal("0.5"), dec(feb["change"]))
        // A period older than the first price starts from it; one after the last price has no change.
        assertEquals("2026-01-05", changes("2025-12-31").getValue(world)["startDate"].asString())
        assertTrue(changes("2026-03-02").getValue(world)["change"] == null)
        // Another workspace sees nothing of it.
        assertTrue(changes(null, newWorkspace()).isEmpty())
    }

    @Test
    fun `confirming a recurring deposit on an ETF records the units`() {
        val admin = newWorkspace()
        val acc = account(admin, "PEA", "PEA")
        val etf = position(admin, acc, "CW8", "ETF_EQUITY")
        val assetId = get(admin, "/api/v1/positions/$etf")["position"]["assetId"].asLong()
        // Three monthly occurrences, all in the past.
        val d = LocalDate.now().minusDays(80)
        op(admin, etf, d.minusDays(30).toString(), "DEPOSIT", "1000", "2")
        post(admin, "/api/v1/prices", mapOf("assetId" to assetId, "priceDate" to d.minusDays(2).toString(), "price" to "400"), 201)
        val template = post(admin, "/api/v1/recurring", mapOf(
            "positionId" to etf, "operationTypeId" to listId(admin, "OPERATION_TYPE", "DEPOSIT"), "amount" to "200",
            "frequency" to "MONTHLY", "nextDate" to d.toString(),
        ), 201)["recurringTemplateId"].asLong()

        // Without quantity: amount / last known price on that date (400) = 0.5 units.
        val first = post(admin, "/api/v1/recurring/$template/confirm", emptyMap<String, Any>(), 201)
        assertEquals(BigDecimal("0.5").stripTrailingZeros(), dec(first[0]["quantity"]))
        // With a unit price typed on confirm: 200 / 250 = 0.8 units.
        val second = post(admin, "/api/v1/recurring/$template/confirm", mapOf("unitPrice" to "250"), 201)
        assertEquals(BigDecimal("0.8").stripTrailingZeros(), dec(second[0]["quantity"]))
        // With a quantity typed on confirm.
        val third = post(admin, "/api/v1/recurring/$template/confirm", mapOf("quantity" to "0.45"), 201)
        assertEquals(BigDecimal("0.45").stripTrailingZeros(), dec(third[0]["quantity"]))

        history.processQueue()
        val summary = get(admin, "/api/v1/positions/$etf")["summary"]
        assertEquals(BigDecimal("3.75").stripTrailingZeros(), dec(summary["quantity"]))
    }

    @Test
    fun `confirming a recurring deposit on an ETF without any price asks for the units`() {
        val admin = newWorkspace()
        val etf = position(admin, account(admin, "PEA", "PEA"), "CW8", "ETF_EQUITY")
        val template = post(admin, "/api/v1/recurring", mapOf(
            "positionId" to etf, "operationTypeId" to listId(admin, "OPERATION_TYPE", "DEPOSIT"), "amount" to "200",
            "frequency" to "MONTHLY", "nextDate" to LocalDate.now().minusDays(1).toString(),
        ), 201)["recurringTemplateId"].asLong()
        post(admin, "/api/v1/recurring/$template/confirm", emptyMap<String, Any>(), 400)
    }

    @Test
    fun `an occurrence confirmed twice is recorded once`() {
        val admin = newWorkspace()
        val fund = position(admin, account(admin, "AV"), "FE", "EURO_FUND", "DAILY")
        val due = LocalDate.now().minusDays(1)
        val template = post(admin, "/api/v1/recurring", mapOf(
            "positionId" to fund, "operationTypeId" to listId(admin, "OPERATION_TYPE", "DEPOSIT"), "amount" to "90",
            "frequency" to "MONTHLY", "nextDate" to due.toString(),
        ), 201)["recurringTemplateId"].asLong()
        val statuses = java.util.Collections.synchronizedList(mutableListOf<Boolean>())
        // The refused requests fail the helper's status check.
        (1..4).map { Thread { statuses += runCatching { post(admin, "/api/v1/recurring/$template/confirm", mapOf("occurrence" to due.toString()), 201) }.isSuccess } }
            .onEach { it.start() }.forEach { it.join() }
        assertEquals(1, statuses.count { it })
        assertEquals(1, get(admin, "/api/v1/operations?positionId=$fund").size())
        post(admin, "/api/v1/recurring/$template/confirm", mapOf("occurrence" to due.toString()), 409)
    }

    @Test
    fun `pending recompute until the queue is processed`() {
        val admin = newWorkspace()
        op(admin, position(admin, account(admin, "Compte", "SAVINGS"), "CC", "SAVINGS"), "2026-01-05", "DEPOSIT", "10")
        assertEquals(1, get(admin, "/api/v1/history/pending")["pending"].asInt())
        history.processQueue()
        assertEquals(0, get(admin, "/api/v1/history/pending")["pending"].asInt())
    }

    @Test
    fun `confirming a recurring deposit on a euro fund records no units`() {
        val admin = newWorkspace()
        val fund = position(admin, account(admin, "AV"), "FE", "EURO_FUND", "DAILY")
        val template = post(admin, "/api/v1/recurring", mapOf(
            "positionId" to fund, "operationTypeId" to listId(admin, "OPERATION_TYPE", "DEPOSIT"), "amount" to "300",
            "frequency" to "QUARTERLY", "nextDate" to LocalDate.now().minusDays(1).toString(),
        ), 201)["recurringTemplateId"].asLong()
        val ops = post(admin, "/api/v1/recurring/$template/confirm", emptyMap<String, Any>(), 201)
        val q = ops[0].path("quantity")
        assertTrue(q.isNull || q.isMissingNode)
        assertEquals(BigDecimal("300").stripTrailingZeros(), dec(ops[0]["amount"]))
    }

    @Test
    fun `account permissions`() {
        val admin = newWorkspace()
        val user = memberOf(admin, Role.USER)
        val reader = memberOf(admin, Role.READER)
        // Only an admin creates accounts.
        post(user, "/api/v1/accounts", mapOf("name" to "X", "accountTypeId" to listId(user, "ACCOUNT_TYPE", "PEA")), 403)
        val own = account(admin, "PEA Alex", "PEA", ownerUserId = user.userId)
        val other = account(admin, "PEA Camille", "PEA")
        // Owner edits; a stranger does not even see it.
        put(user, "/api/v1/accounts/$own", mapOf("name" to "PEA H", "accountTypeId" to listId(user, "ACCOUNT_TYPE", "PEA")))
        get(user, "/api/v1/accounts/$other", 404)
        assertEquals(1, get(user, "/api/v1/accounts").size())
        // Reader sees only what is granted, read-only.
        assertEquals(0, get(reader, "/api/v1/accounts").size())
        put(admin, "/api/v1/accounts/$other/permissions", mapOf("userId" to reader.userId, "accessLevel" to "WRITE"))
        assertEquals(1, get(reader, "/api/v1/accounts").size())
        val pos = position(admin, other, "CW8", "ETF_EQUITY")
        post(reader, "/api/v1/operations", mapOf("positionId" to pos, "operationDate" to "2026-01-02", "operationTypeId" to listId(reader, "OPERATION_TYPE", "DEPOSIT"), "amount" to "1"), 403)
        // Users cannot delete accounts.
        delete(user, "/api/v1/accounts/$own", 403)
        delete(admin, "/api/v1/accounts/$own")
    }

    @Test
    fun `workspace isolation on business data`() {
        val a = newWorkspace()
        val b = newWorkspace()
        val accB = account(b, "Secret")
        val posB = position(b, accB, "S", "EURO_FUND")
        get(a, "/api/v1/accounts/$accB", 404)
        get(a, "/api/v1/positions/$posB", 404)
        post(a, "/api/v1/operations", mapOf("positionId" to posB, "operationDate" to "2026-01-02", "operationTypeId" to listId(a, "OPERATION_TYPE", "DEPOSIT"), "amount" to "1"), 404)
        val assetB = get(b, "/api/v1/positions/$posB")["position"]["assetId"].asLong()
        get(a, "/api/v1/assets/$assetB", 404)
        post(a, "/api/v1/prices", mapOf("assetId" to assetB, "priceDate" to "2026-01-02", "price" to "1"), 404)
        assertTrue(get(a, "/api/v1/operations").isEmpty)
        // A list value of B cannot be used in A.
        val typeB = listId(b, "ACCOUNT_TYPE", "PEA")
        post(a, "/api/v1/accounts", mapOf("name" to "x", "accountTypeId" to typeB), 400)
    }

    @Test
    fun `assets are tagged by category and the dashboard breaks the value down`() {
        val admin = newWorkspace()
        // Template categories are copied into new workspaces, with their values attached.
        val purpose = get(admin, "/api/v1/lists/TAG_DIMENSION").first { it["code"].asString() == "PURPOSE" }
        assertEquals("Objectif", purpose["labels"]["fr"].asString())
        val tags = get(admin, "/api/v1/lists/TAG")
        val safety = tags.first { it["code"].asString() == "EMERGENCY_FUND" }
        assertEquals(purpose["listValueId"].asLong(), safety["parentId"].asLong())
        assertEquals("Matelas de sécurité", safety["labels"]["fr"].asString())
        val invest = listId(admin, "TAG", "INVESTMENT")
        val defensive = listId(admin, "TAG", "DEFENSIVE")
        val aggressive = listId(admin, "TAG", "AGGRESSIVE")
        // A tag needs a category.
        post(admin, "/api/v1/lists/TAG", mapOf("code" to "LOOSE"), 400)

        val acc = account(admin, "Alpha Vie")
        val fund = position(admin, acc, "EURO", "EURO_FUND")
        val etf = position(admin, acc, "WORLD", "ETF_EQUITY")
        val fundAsset = get(admin, "/api/v1/positions/$fund")["position"]["assetId"].asLong()
        val etfAsset = get(admin, "/api/v1/positions/$etf")["position"]["assetId"].asLong()
        fun tagAsset(assetId: Long, ids: List<Long>, expect: Int = 200) {
            val a = get(admin, "/api/v1/assets/$assetId")
            put(admin, "/api/v1/assets/$assetId", mapOf(
                "name" to a["name"].asString(), "code" to a["code"].asString(), "assetClassId" to a["assetClassId"].asLong(),
                "categoryTagIds" to ids,
            ), expect)
        }
        tagAsset(fundAsset, listOf(safety["listValueId"].asLong(), defensive))
        tagAsset(etfAsset, listOf(invest, aggressive))
        // One value per category.
        tagAsset(etfAsset, listOf(defensive, aggressive), 400)
        assertEquals(2, get(admin, "/api/v1/assets/$etfAsset")["categoryTagIds"].size())

        val d = LocalDate.now().minusDays(5).toString()
        op(admin, fund, d, "DEPOSIT", "3000")
        op(admin, etf, d, "DEPOSIT", "1000", "10")
        history.processQueue()

        fun byCategory(code: String, query: String = ""): Map<Long?, BigDecimal> = get(admin, "/api/v1/dashboard/global?period=ALL$query")["allocationByCategory"]
            .first { it["dimensionId"].asLong() == listId(admin, "TAG_DIMENSION", code) }["items"]
            .associate<tools.jackson.databind.JsonNode, Long?, BigDecimal> { (if (it["id"] == null || it["id"].isNull) null else it["id"].asLong()) to dec(it["value"]) }
        assertEquals(mapOf<Long?, BigDecimal>(defensive to BigDecimal("3000").stripTrailingZeros(), aggressive to BigDecimal("1000").stripTrailingZeros()), byCategory("RISK"))

        // A position overrides its asset's value for a category; other categories still come from the asset.
        put(admin, "/api/v1/positions/$etf", mapOf("categoryOverrideIds" to listOf(listId(admin, "TAG", "BALANCED"))))
        val etfPos = get(admin, "/api/v1/positions/$etf")["position"]
        assertEquals(setOf(invest, listId(admin, "TAG", "BALANCED")), (0 until etfPos["categoryTagIds"].size()).map { etfPos["categoryTagIds"][it].asLong() }.toSet())
        assertEquals(1000.0, byCategory("RISK")[listId(admin, "TAG", "BALANCED")]!!.toDouble())

        // Filter on a category value.
        val s = get(admin, "/api/v1/dashboard/summary?period=ALL&tags=${safety["listValueId"].asLong()}")
        assertEquals(BigDecimal("3000").stripTrailingZeros(), dec(s["value"]))

        // Untagged positions are grouped under a null id.
        position(admin, acc, "CASH", "EURO_FUND").also { op(admin, it, d, "DEPOSIT", "500") }
        history.processQueue()
        assertEquals(BigDecimal("500").stripTrailingZeros(), byCategory("PURPOSE")[null])

        // Deleting a category removes its values and the assets' tags.
        delete(admin, "/api/v1/lists/TAG_DIMENSION/${purpose["listValueId"].asLong()}")
        assertEquals(1, get(admin, "/api/v1/assets/$fundAsset")["categoryTagIds"].size())
    }

    @Test
    fun `lists are translated and system values protected`() {
        val admin = newWorkspace()
        val deposit = get(admin, "/api/v1/lists/OPERATION_TYPE").first { it["code"].asString() == "DEPOSIT" }
        assertEquals("Versement", deposit["labels"]["fr"].asString())
        assertEquals("Einzahlung", deposit["labels"]["de"].asString())
        delete(admin, "/api/v1/lists/OPERATION_TYPE/${deposit["listValueId"].asLong()}", 400)
        val fam = post(admin, "/api/v1/lists/FAMILY", mapOf("code" to "MSCI_WORLD", "labels" to mapOf("en" to "MSCI World")), 201)
        delete(admin, "/api/v1/lists/FAMILY/${fam["listValueId"].asLong()}")
    }

    @Test
    fun `csv import with duplicate detection`() {
        val admin = newWorkspace()
        val pos = position(admin, account(admin, "Livret A", "SAVINGS"), "LA", "SAVINGS")
        op(admin, pos, "2026-01-15", "DEPOSIT", "100")
        val csv = "Date;Montant;Libellé\n15/01/2026;100,00;Virement\n20/01/2026;-50,00;Retrait\n"
        val file = org.springframework.mock.web.MockMultipartFile("file", "releve.csv", "text/csv", csv.toByteArray())
        val res = mvc.perform(
            org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart("/api/v1/import/preview").file(file)
                .param("positionId", pos.toString()).param("mapping", """{"commentColumn":"2"}""")
                .header("Authorization", "Bearer ${admin.token}").header("X-Workspace-Id", admin.workspaceId.toString()),
        ).andReturn().response
        assertEquals(200, res.status, res.contentAsString)
        val preview = mapper.readTree(res.contentAsString)
        assertEquals(2, preview["rows"].size())
        assertTrue(preview["rows"][0]["duplicate"].asBoolean())
        assertEquals("WITHDRAWAL", preview["rows"][1]["operationTypeCode"].asString())
        val rows = preview["rows"].filter { !it["duplicate"].asBoolean() }
        post(admin, "/api/v1/import/confirm", mapOf("positionId" to pos, "fileName" to "releve.csv", "rows" to rows))
        assertEquals(2, get(admin, "/api/v1/operations?positionId=$pos").size())
    }

    private fun ofxPreview(admin: Caller, pos: Long, ofx: String): tools.jackson.databind.JsonNode {
        val file = org.springframework.mock.web.MockMultipartFile("file", "releve.ofx", "application/x-ofx", ofx.toByteArray())
        val res = mvc.perform(
            org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart("/api/v1/import/preview").file(file)
                .param("positionId", pos.toString()).param("format", "OFX")
                .header("Authorization", "Bearer ${admin.token}").header("X-Workspace-Id", admin.workspaceId.toString()),
        ).andReturn().response
        assertEquals(200, res.status, res.contentAsString)
        return mapper.readTree(res.contentAsString)
    }

    private fun ofx(vararg lines: Triple<String, String, String>) =
        "<OFX><BANKACCTFROM><ACCTID>FR-001</BANKACCTFROM><BANKTRANLIST>" +
            lines.joinToString("") { (date, amount, id) -> "<STMTTRN><DTPOSTED>$date<TRNAMT>$amount<FITID>$id<NAME>VIR $id</STMTTRN>" } +
            "</BANKTRANLIST></OFX>"

    @Test
    fun `ofx import keeps transaction ids, matches hand-typed lines and remembers the account`() {
        val admin = newWorkspace()
        val acc = account(admin, "Livret A", "SAVINGS")
        val pos = position(admin, acc, "LA", "SAVINGS")
        val other = position(admin, account(admin, "LDDS", "SAVINGS"), "LDDS", "SAVINGS")
        op(admin, pos, "2026-01-14", "DEPOSIT", "100") // typed by hand, the bank books it a day later

        val first = ofxPreview(admin, pos, ofx(Triple("20260115", "100.00", "T1"), Triple("20260120", "-50.00", "T2")))
        assertEquals("FR-001", first["accountRef"].asString())
        assertEquals("NEAR_DATE", first["rows"][0]["match"].asString())
        assertTrue(first["rows"][1]["match"].let { it == null || it.isNull })
        @Suppress("UNCHECKED_CAST")
        fun asMap(n: tools.jackson.databind.JsonNode) = mapper.convertValue(n, Map::class.java) as Map<String, Any?>
        val rows = listOf(asMap(first["rows"][0]) + ("action" to "LINK"), asMap(first["rows"][1]))
        val done = post(admin, "/api/v1/import/confirm", mapOf("positionId" to pos, "fileName" to "releve.ofx", "accountRef" to "FR-001", "rows" to rows, "readCount" to 2))
        assertEquals(1, done["created"].asInt())
        assertEquals(1, done["linked"].asInt())
        assertEquals(2, get(admin, "/api/v1/operations?positionId=$pos").size())

        // The same statement again, one day longer: both old lines are known by their ids.
        val again = ofxPreview(admin, pos, ofx(Triple("20260115", "100.00", "T1"), Triple("20260120", "-50.00", "T2"), Triple("20260125", "-50.00", "T3")))
        assertEquals(listOf("EXTERNAL_ID", "EXTERNAL_ID"), again["rows"].take(2).map { it["match"].asString() })
        assertTrue(again["rows"][2]["match"].let { it == null || it.isNull })

        // Opened on another position, the preview says where this account went last time.
        assertEquals(pos, ofxPreview(admin, other, ofx(Triple("20260125", "-50.00", "T3")))["mappedPositionId"].asLong())
    }
}
