package com.openfinance360.auth

import com.openfinance360.admin.ServerParameters
import com.openfinance360.common.AppProperties
import com.openfinance360.common.ForbiddenException
import com.openfinance360.security.AccessTokenService
import com.openfinance360.workspace.UserRepository
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.CookieValue
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Instant

data class ProviderInfo(val id: String, val name: String, val url: String)
data class TokenResponse(val accessToken: String, val expiresAt: Instant)
data class DevLoginRequest(val email: String, val name: String? = null)
data class ProvidersResponse(val providers: List<ProviderInfo>, val devLogin: Boolean)

@RestController
@RequestMapping("/api/v1/auth")
class AuthController(
    private val providers: OAuthProviders,
    private val params: ServerParameters,
    private val refresh: RefreshTokens,
    private val tokens: AccessTokenService,
    private val users: UserRepository,
    private val login: LoginService,
    private val props: AppProperties,
) {
    /** Login page: only providers that are configured and enabled in the server parameters. */
    @GetMapping("/providers")
    fun providers(): ProvidersResponse {
        val enabled = params.list("auth.providers.enabled").toSet()
        val list = providers.configured().filter { it.registrationId in enabled }
            .map { ProviderInfo(it.registrationId, it.clientName, "/oauth2/authorization/${it.registrationId}") }
        return ProvidersResponse(list, props.devLoginEnabled)
    }

    /** Exchanges the refresh cookie for a short-lived access token (and rotates the cookie). */
    @PostMapping("/token")
    fun token(@CookieValue(REFRESH_COOKIE, required = false) cookie: String?, res: HttpServletResponse): ResponseEntity<TokenResponse> {
        val userId = refresh.consume(cookie) ?: return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build()
        val user = users.findById(userId)?.takeIf { it.active } ?: return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build()
        refresh.issue(userId, res)
        val (token, exp) = tokens.issue(user.userId, user.email)
        return ResponseEntity.ok(TokenResponse(token, exp))
    }

    @PostMapping("/logout")
    fun logout(@CookieValue(REFRESH_COOKIE, required = false) cookie: String?, res: HttpServletResponse): ResponseEntity<Unit> {
        refresh.consume(cookie)?.let { refresh.revokeAll(it) }
        refresh.clear(res)
        return ResponseEntity.noContent().build()
    }

    /** Development and end-to-end tests only (DEV_LOGIN_ENABLED=true). Never enable in production. */
    @PostMapping("/dev-login")
    fun devLogin(@RequestBody body: DevLoginRequest, res: HttpServletResponse): ResponseEntity<Unit> {
        if (!props.devLoginEnabled) throw ForbiddenException("Dev login is disabled")
        val user = login.login("dev", body.email.lowercase(), body.email, body.name, null)
        refresh.issue(user.userId, res)
        return ResponseEntity.noContent().build()
    }
}
