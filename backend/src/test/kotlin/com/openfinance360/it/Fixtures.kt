package com.openfinance360.it

import tools.jackson.databind.JsonNode

/** Helpers to build accounts, assets, positions and operations through the API. */
fun IntegrationTest.listId(c: IntegrationTest.Caller, type: String, code: String): Long =
    get(c, "/api/v1/lists/$type").first { it["code"].asString() == code }["listValueId"].asLong()

fun IntegrationTest.account(c: IntegrationTest.Caller, name: String, type: String = "LIFE_INSURANCE", ownerUserId: Long? = null): Long =
    post(c, "/api/v1/accounts", mapOf("name" to name, "accountTypeId" to listId(c, "ACCOUNT_TYPE", type), "ownerUserId" to ownerUserId), 201)["accountId"].asLong()

fun IntegrationTest.position(
    c: IntegrationTest.Caller, accountId: Long, code: String, assetClass: String, interest: String = "NONE", priceSource: String = "MANUAL",
    socialChargesRate: String? = null,
): Long {
    val asset = mapOf(
        "name" to "$code asset", "code" to code, "assetClassId" to listId(c, "ASSET_CLASS", assetClass),
        "interestMethod" to interest, "priceSource" to priceSource, "socialChargesRate" to socialChargesRate,
    )
    return post(c, "/api/v1/accounts/$accountId/positions", mapOf("newAsset" to asset), 201)["positionId"].asLong()
}

fun IntegrationTest.op(c: IntegrationTest.Caller, positionId: Long, date: String, type: String, amount: String, quantity: String? = null, valueDate: String? = null): JsonNode =
    post(c, "/api/v1/operations", mapOf(
        "positionId" to positionId, "operationDate" to date, "valueDate" to valueDate,
        "operationTypeId" to listId(c, "OPERATION_TYPE", type), "amount" to amount, "quantity" to quantity,
    ), 201)
