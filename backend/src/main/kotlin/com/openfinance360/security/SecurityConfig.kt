package com.openfinance360.security

import com.openfinance360.auth.LoginRefusedException
import com.openfinance360.auth.LoginService
import com.openfinance360.auth.RefreshTokens
import com.openfinance360.common.AppProperties
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.annotation.Order
import org.springframework.http.HttpStatus
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestCustomizers
import org.springframework.security.oauth2.core.oidc.user.OidcUser
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.csrf.CookieCsrfTokenRepository
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler
import org.springframework.web.cors.CorsConfiguration
import org.springframework.web.cors.UrlBasedCorsConfigurationSource
import org.springframework.web.filter.OncePerRequestFilter
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

@Configuration
class SecurityConfig(private val props: AppProperties) {

    private fun cors() = UrlBasedCorsConfigurationSource().apply {
        registerCorsConfiguration("/**", CorsConfiguration().apply {
            allowedOrigins = listOf(props.frontendUrl)
            allowedMethods = listOf("GET", "POST", "PUT", "PATCH", "DELETE")
            allowedHeaders = listOf("Authorization", "Content-Type", WORKSPACE_HEADER, "X-XSRF-TOKEN")
            allowCredentials = true
        })
    }

    /** OAuth 2.0 / OIDC login (Authorization Code + PKCE). Ends by setting the refresh cookie. */
    @Bean
    @Order(1)
    fun oauthChain(
        http: HttpSecurity, registrations: ClientRegistrationRepository, login: LoginService, refresh: RefreshTokens,
    ): SecurityFilterChain {
        val resolver = DefaultOAuth2AuthorizationRequestResolver(registrations, "/oauth2/authorization")
        resolver.setAuthorizationRequestCustomizer(OAuth2AuthorizationRequestCustomizers.withPkce())
        http.securityMatcher("/oauth2/**", "/login/oauth2/**")
            .cors { it.configurationSource(cors()) }
            .authorizeHttpRequests { it.anyRequest().permitAll() }
            .addFilterBefore(RateLimitFilter(30), org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestRedirectFilter::class.java)
            .oauth2Login { o ->
                o.authorizationEndpoint { it.authorizationRequestResolver(resolver) }
                o.successHandler { req, res, auth ->
                    val token = auth as OAuth2AuthenticationToken
                    val principal = token.principal
                    val attrs = principal.attributes
                    val oidc = principal as? OidcUser
                    try {
                        val user = login.login(
                            provider = token.authorizedClientRegistrationId,
                            subject = oidc?.subject ?: principal.name,
                            email = oidc?.email ?: attrs["email"] as? String,
                            name = oidc?.fullName ?: attrs["name"] as? String,
                            locale = oidc?.locale,
                        )
                        refresh.issue(user.userId, res)
                        req.getSession(false)?.invalidate()
                        res.sendRedirect(props.frontendUrl + "/")
                    } catch (e: LoginRefusedException) {
                        req.getSession(false)?.invalidate()
                        res.sendRedirect(props.frontendUrl + "/login?error=" + URLEncoder.encode(e.reason, Charsets.UTF_8))
                    }
                }
                o.failureHandler { _, res, _ -> res.sendRedirect(props.frontendUrl + "/login?error=oauth_failed") }
            }
        return http.build()
    }

    /** Cookie-based endpoints (refresh, logout, dev login): CSRF double-submit + rate limiting. */
    @Bean
    @Order(2)
    fun authChain(http: HttpSecurity): SecurityFilterChain {
        val csrfRepo = CookieCsrfTokenRepository.withHttpOnlyFalse().apply {
            setCookiePath("/")
            setCookieCustomizer { it.sameSite("Strict").secure(props.cookieSecure) }
        }
        http.securityMatcher("/api/v1/auth/**")
            .cors { it.configurationSource(cors()) }
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .csrf { it.csrfTokenRepository(csrfRepo).csrfTokenRequestHandler(CsrfTokenRequestAttributeHandler()) }
            .addFilterBefore(RateLimitFilter(60), org.springframework.security.web.csrf.CsrfFilter::class.java)
            .addFilterAfter(CsrfCookieFilter(), org.springframework.security.web.csrf.CsrfFilter::class.java)
            .authorizeHttpRequests { it.anyRequest().permitAll() }
        return http.build()
    }

    /** The API: bearer JWT only, stateless. */
    @Bean
    @Order(3)
    fun apiChain(http: HttpSecurity): SecurityFilterChain {
        http.cors { it.configurationSource(cors()) }
            .csrf { it.disable() }
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .authorizeHttpRequests {
                // The OpenAPI endpoints exist only with the "debug" profile.
                it.requestMatchers("/actuator/health/**", "/swagger-ui/**", "/swagger-ui.html", "/v3/api-docs/**").permitAll()
                    // The bank redirects the browser here; a one-time state identifies the connection.
                    .requestMatchers("/api/v1/bank-sync/enable-banking/callback").permitAll()
                    .anyRequest().authenticated()
            }
            .oauth2ResourceServer { it.jwt { } }
        return http.build()
    }
}

/** Makes the deferred CSRF token load so the XSRF-TOKEN cookie is always set. */
class CsrfCookieFilter : OncePerRequestFilter() {
    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        (request.getAttribute(org.springframework.security.web.csrf.CsrfToken::class.java.name) as? org.springframework.security.web.csrf.CsrfToken)?.token
        chain.doFilter(request, response)
    }
}

/** Fixed-window rate limit per client IP. */
class RateLimitFilter(private val perMinute: Int) : OncePerRequestFilter() {
    private val windows = ConcurrentHashMap<String, Pair<Long, Int>>()

    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        val minute = System.currentTimeMillis() / 60_000
        val key = request.remoteAddr
        val (w, count) = windows.compute(key) { _, old -> if (old == null || old.first != minute) minute to 1 else old.first to old.second + 1 }!!
        if (windows.size > 10_000) windows.entries.removeIf { it.value.first != minute }
        if (w == minute && count > perMinute) {
            response.status = HttpStatus.TOO_MANY_REQUESTS.value()
            return
        }
        chain.doFilter(request, response)
    }
}
