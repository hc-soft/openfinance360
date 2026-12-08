package com.openfinance360.it

import com.openfinance360.security.AccessTokenService
import com.openfinance360.security.WORKSPACE_HEADER
import com.openfinance360.workspace.MemberService
import com.openfinance360.workspace.Role
import com.openfinance360.workspace.UserRepository
import com.openfinance360.workspace.WorkspaceService
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders
import org.testcontainers.postgresql.PostgreSQLContainer
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.util.UUID

@TestConfiguration(proxyBeanMethods = false)
class TestcontainersConfig {
    @Bean
    @ServiceConnection
    fun postgres(): PostgreSQLContainer = PostgreSQLContainer("postgres:18").withReuse(true)
}

/** Base class: real PostgreSQL (Testcontainers), full Spring context, helpers to call the API as a user. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfig::class)
abstract class IntegrationTest {
    @Autowired lateinit var mvc: MockMvc
    @Autowired lateinit var mapper: ObjectMapper
    @Autowired lateinit var tokens: AccessTokenService
    @Autowired lateinit var users: UserRepository
    @Autowired lateinit var workspaces: WorkspaceService
    @Autowired lateinit var members: MemberService

    data class Caller(val userId: Long, val email: String, val workspaceId: Long?, val token: String)

    fun newUser(prefix: String = "user"): Pair<Long, String> {
        val email = "$prefix-${UUID.randomUUID().toString().take(8)}@example.com"
        return users.create(email, prefix, "en", "test").userId to email
    }

    /** A new workspace with a new admin. */
    fun newWorkspace(): Caller {
        val (id, email) = newUser("admin")
        val ws = workspaces.create("WS ${UUID.randomUUID().toString().take(6)}", id, "test")
        return Caller(id, email, ws.workspaceId, tokens.issue(id, email).first)
    }

    fun memberOf(admin: Caller, role: Role): Caller {
        val (id, email) = newUser(role.name.lowercase())
        members.add(admin.workspaceId!!, email, null, role, "test")
        return Caller(id, email, admin.workspaceId, tokens.issue(id, email).first)
    }

    private fun MockHttpServletRequestBuilder.auth(c: Caller) = apply {
        header("Authorization", "Bearer ${c.token}")
        c.workspaceId?.let { header(WORKSPACE_HEADER, it.toString()) }
    }

    fun call(c: Caller, method: String, path: String, body: Any? = null, expect: Int = 200): JsonNode {
        val req = MockMvcRequestBuilders.request(org.springframework.http.HttpMethod.valueOf(method), path).auth(c)
        if (body != null) req.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body))
        val res = mvc.perform(req).andReturn().response
        check(res.status == expect) { "$method $path: expected $expect, got ${res.status}: ${res.contentAsString}" }
        return if (res.contentAsString.isBlank()) mapper.nullNode() else mapper.readTree(res.contentAsString)
    }

    fun get(c: Caller, path: String, expect: Int = 200) = call(c, "GET", path, null, expect)
    fun post(c: Caller, path: String, body: Any?, expect: Int = 200) = call(c, "POST", path, body, expect)
    fun put(c: Caller, path: String, body: Any?, expect: Int = 200) = call(c, "PUT", path, body, expect)
    fun delete(c: Caller, path: String, expect: Int = 204) = call(c, "DELETE", path, null, expect)
}
