package com.openfinance360.it

import com.openfinance360.auth.LoginRefusedException
import com.openfinance360.auth.LoginService
import com.openfinance360.workspace.Role
import jakarta.servlet.http.Cookie
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.TestPropertySource
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val ADMIN = "default-ws@example.com"

@TestPropertySource(
    properties = [
        "of360.server-admins=root@example.com, Default-WS@example.com",
        "of360.dev-login-enabled=true",
        "of360.frontend-url=http://localhost:5173",
    ],
)
class DefaultWorkspaceIT : IntegrationTest() {
    @Autowired lateinit var login: LoginService
    @Autowired lateinit var jdbc: JdbcClient

    /** The database is shared with the other tests: start each test without this admin. */
    @BeforeEach
    fun reset() {
        val user = users.findByEmail(ADMIN) ?: return
        users.memberships(user.userId).forEach { workspaces.delete(it.workspaceId) }
        jdbc.sql("delete from user_identity where user_id = ?").param(user.userId).update()
        jdbc.sql("delete from app_user where user_id = ?").param(user.userId).update()
    }

    private fun signIn(email: String = ADMIN) = login.login("dev", email, email, "Admin", null)

    @Test
    fun `a new server admin gets a workspace of their own even when others exist`() {
        val other = newWorkspace()
        val membersBefore = members.list(other.workspaceId!!)

        val user = signIn()

        val own = users.memberships(user.userId).single()
        assertEquals("Admin", own.workspaceName)
        assertEquals(Role.ADMIN, own.role)
        assertEquals(user.userId, members.holders(own.workspaceId).single().userId)
        assertEquals(membersBefore, members.list(other.workspaceId))
    }

    @Test
    fun `signing in again does not create another workspace`() {
        val user = signIn()
        val first = users.memberships(user.userId)
        signIn()
        assertEquals(first, users.memberships(user.userId))
    }

    @Test
    fun `a known server admin left without a workspace gets one`() {
        val user = signIn()
        workspaces.delete(users.memberships(user.userId).single().workspaceId)
        assertTrue(users.memberships(user.userId).isEmpty())
        signIn()
        assertEquals(Role.ADMIN, users.memberships(user.userId).single().role)
    }

    @Test
    fun `a server admin invited to a workspace keeps only that one`() {
        val host = newWorkspace()
        val invited = members.add(host.workspaceId!!, ADMIN, null, Role.READER, "test")
        signIn()
        val only = users.memberships(invited.userId).single()
        assertEquals(host.workspaceId, only.workspaceId)
        assertEquals(Role.READER, only.role)
    }

    @Test
    fun `two sign-ins at once create a single workspace`() {
        val user = signIn()
        workspaces.delete(users.memberships(user.userId).single().workspaceId)
        Executors.newFixedThreadPool(4).use { pool -> pool.invokeAll(List(4) { Callable { signIn() } }).forEach { it.get() } }
        assertEquals(1, users.memberships(user.userId).size)
    }

    @Test
    fun `other users get no default workspace`() {
        val (id, email) = newUser()
        signIn(email)
        assertTrue(users.memberships(id).isEmpty())
        assertThrows<LoginRefusedException> { signIn("stranger@example.com") }
        assertNull(users.findByEmail("stranger@example.com"))
    }

    private fun devLogin(email: String, origin: String) = mvc.perform(
        MockMvcRequestBuilders.post("/api/v1/auth/dev-login").header("Origin", origin)
            .cookie(Cookie("XSRF-TOKEN", "t")).header("X-XSRF-TOKEN", "t")
            .contentType(MediaType.APPLICATION_JSON).content("""{"email":"$email"}"""),
    ).andReturn().response

    /** The login page turns these answers into messages (frontend/src/pages/Login.tsx). */
    @Test
    fun `a refused sign-in tells why`() {
        val refused = devLogin("stranger@example.com", "http://localhost:5173")
        assertEquals(403, refused.status)
        assertEquals("not_invited", mapper.readTree(refused.contentAsString)["code"].asString())

        val wrongAddress = devLogin(ADMIN, "http://other.example.com")
        assertEquals(403, wrongAddress.status)
        assertEquals("Invalid CORS request", wrongAddress.contentAsString)

        assertEquals(204, devLogin(ADMIN, "http://localhost:5173").status)
    }
}
