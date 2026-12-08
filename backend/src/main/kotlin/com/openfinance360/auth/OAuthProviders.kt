package com.openfinance360.auth

import com.openfinance360.common.AppProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.security.config.oauth2.client.CommonOAuth2Provider
import org.springframework.security.oauth2.client.registration.ClientRegistration
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository
import org.springframework.security.oauth2.client.registration.ClientRegistrations
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository
import org.springframework.security.oauth2.core.AuthorizationGrantType
import org.springframework.security.oauth2.core.ClientAuthenticationMethod

/** Display names of the supported providers, in login page order. */
val PROVIDER_IDS = listOf("google", "microsoft", "facebook", "linkedin", "oidc")

/**
 * Builds the OAuth client registrations from environment variables: a provider without a client id
 * is not registered. Whether it is shown is then decided by the server parameter auth.providers.enabled.
 */
@Configuration
class OAuthProviders(private val props: AppProperties) {
    private val redirect = "{baseUrl}/login/oauth2/code/{registrationId}"

    fun configured(): List<ClientRegistration> = PROVIDER_IDS.mapNotNull { id ->
        val p = props.auth.providers[id] ?: return@mapNotNull null
        if (p.clientId.isBlank()) return@mapNotNull null
        when (id) {
            "google" -> CommonOAuth2Provider.GOOGLE.getBuilder(id).clientId(p.clientId).clientSecret(p.clientSecret).build()
            "facebook" -> CommonOAuth2Provider.FACEBOOK.getBuilder(id).clientId(p.clientId).clientSecret(p.clientSecret)
                .userInfoUri("https://graph.facebook.com/me?fields=id,name,email").build()
            "microsoft" -> {
                val base = "https://login.microsoftonline.com/${p.tenant}"
                ClientRegistration.withRegistrationId(id).clientName("Microsoft")
                    .clientId(p.clientId).clientSecret(p.clientSecret)
                    .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_POST)
                    .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE).redirectUri(redirect)
                    .scope("openid", "profile", "email")
                    .authorizationUri("$base/oauth2/v2.0/authorize").tokenUri("$base/oauth2/v2.0/token")
                    .jwkSetUri("$base/discovery/v2.0/keys").userInfoUri("https://graph.microsoft.com/oidc/userinfo")
                    .userNameAttributeName("sub").build()
            }
            "linkedin" -> ClientRegistration.withRegistrationId(id).clientName("LinkedIn")
                .clientId(p.clientId).clientSecret(p.clientSecret)
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_POST)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE).redirectUri(redirect)
                .scope("openid", "profile", "email")
                .authorizationUri("https://www.linkedin.com/oauth/v2/authorization")
                .tokenUri("https://www.linkedin.com/oauth/v2/accessToken")
                .jwkSetUri("https://www.linkedin.com/oauth/openid/jwks")
                .userInfoUri("https://api.linkedin.com/v2/userinfo").userNameAttributeName("sub").build()
            "oidc" -> if (p.issuerUri.isBlank()) null else ClientRegistrations.fromIssuerLocation(p.issuerUri)
                .registrationId(id).clientName(p.name.ifBlank { "OpenID Connect" })
                .clientId(p.clientId).clientSecret(p.clientSecret).redirectUri(redirect)
                .scope("openid", "profile", "email").build()
            else -> null
        }
    }

    @Bean
    fun clientRegistrationRepository(): ClientRegistrationRepository {
        val regs = configured()
        // The in-memory repository refuses an empty list: register a disabled placeholder.
        return if (regs.isEmpty()) ClientRegistrationRepository { null }
        else InMemoryClientRegistrationRepository(regs)
    }
}
