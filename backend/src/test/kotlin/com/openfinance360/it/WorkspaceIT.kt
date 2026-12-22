package com.openfinance360.it

import com.openfinance360.workspace.Role
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WorkspaceIT : IntegrationTest() {
    @Test
    fun `me lists the workspaces and the role`() {
        val admin = newWorkspace()
        val me = get(admin.copy(workspaceId = null), "/api/v1/me")
        assertEquals(admin.email, me["email"].asString())
        assertEquals("ADMIN", me["workspaces"][0]["role"].asString())
        val perms = get(admin, "/api/v1/me/permissions")
        assertTrue(perms["canCreateAccounts"].asBoolean())
    }

    @Test
    fun `the version comes from the build`() {
        val v = get(newWorkspace(), "/api/v1/version")
        assertTrue(v["version"].asString().startsWith("0.2.0"), v.toString())
        assertTrue(v.has("buildTime"))
    }

    @Test
    fun `the trend line is set for the workspace, and for an account or an asset apart`() {
        val admin = newWorkspace()
        val ws = get(admin, "/api/v1/workspace")
        assertEquals("LONG", ws["trendMode"].asString())
        val settings = listOf("name", "defaultCurrency", "defaultLocale", "timezone", "socialChargesRate", "closedPositionThreshold")
            .associateWith<String, Any> { ws[it].asString() } + ("enabledPriceConnectors" to listOf("YAHOO"))
        assertEquals("LINEAR", put(admin, "/api/v1/workspace", settings + ("trendMode" to "LINEAR"))["trendMode"].asString())
        // A client that does not know the setting leaves it as it is.
        assertEquals("LINEAR", put(admin, "/api/v1/workspace", settings)["trendMode"].asString())

        val id = account(admin, "PEA")
        val position = position(admin, id, "WLD", "ETF_EQUITY")
        // Without a setting of its own (left out of the response), it follows the workspace.
        val account = get(admin, "/api/v1/accounts/$id")["account"]
        assertFalse(account.has("trendMode"))
        val body = mapOf("name" to "PEA", "accountTypeId" to account["accountTypeId"].asLong())
        assertEquals("OFF", put(admin, "/api/v1/accounts/$id", body + ("trendMode" to "OFF"))["trendMode"].asString())
        assertFalse(put(admin, "/api/v1/accounts/$id", body).has("trendMode"))

        val assetId = get(admin, "/api/v1/positions/$position")["position"]["assetId"].asLong()
        val asset = get(admin, "/api/v1/assets/$assetId")
        assertFalse(asset.has("trendMode"))
        val assetBody = mapOf("name" to "World", "code" to "WLD", "assetClassId" to asset["assetClassId"].asLong(), "trendMode" to "MEDIUM")
        assertEquals("MEDIUM", put(admin, "/api/v1/assets/$assetId", assetBody)["trendMode"].asString())
    }

    @Test
    fun `a user cannot read another workspace`() {
        val a = newWorkspace()
        val b = newWorkspace()
        get(a.copy(workspaceId = b.workspaceId), "/api/v1/workspace", expect = 403)
    }

    @Test
    fun `only admins manage members and the last admin stays`() {
        val admin = newWorkspace()
        val user = memberOf(admin, Role.USER)
        post(user, "/api/v1/workspace/members", mapOf("email" to "x@example.com"), expect = 403)
        post(admin, "/api/v1/workspace/members", mapOf("email" to "invitee@example.com", "role" to "READER"), expect = 201)
        put(admin, "/api/v1/workspace/members/${admin.userId}", mapOf("role" to "USER"), expect = 400)
    }

    @Test
    fun `server admin creates a workspace`() {
        val (id, email) = "root@example.com".let { e -> (users.findByEmail(e) ?: users.create(e, "root", null, "t")).userId to e }
        val root = Caller(id, email, null, tokens.issue(id, email).first)
        val ws = post(root, "/api/v1/admin/server/workspaces", mapOf("name" to "Famille", "adminEmail" to "famille@example.com"), expect = 201)
        assertEquals("Famille", ws["name"].asString())
        val notRoot = newWorkspace().copy(workspaceId = null)
        get(notRoot, "/api/v1/admin/server/workspaces", expect = 403)
    }

    @Test
    fun `requests without a token are refused`() {
        val res = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/v1/me")).andReturn().response
        assertEquals(401, res.status)
    }
}
