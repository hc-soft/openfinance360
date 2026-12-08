package com.openfinance360.security

import com.nimbusds.jose.jwk.source.ImmutableSecret
import com.openfinance360.common.AppProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.security.oauth2.jose.jws.MacAlgorithm
import org.springframework.security.oauth2.jwt.JwsHeader
import org.springframework.security.oauth2.jwt.JwtClaimsSet
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.oauth2.jwt.JwtEncoder
import org.springframework.security.oauth2.jwt.JwtEncoderParameters
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder
import org.springframework.stereotype.Service
import java.security.SecureRandom
import java.time.Instant
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

@Configuration
class JwtConfig(private val props: AppProperties) {
    private val key: SecretKey by lazy {
        val secret = props.jwt.secret
        val bytes = if (secret.length >= 32) secret.toByteArray() else {
            // Development fallback: random per start (tokens do not survive restarts).
            org.slf4j.LoggerFactory.getLogger(JwtConfig::class.java)
                .warn("JWT_SECRET is missing or shorter than 32 characters: using a random key")
            ByteArray(32).also { SecureRandom().nextBytes(it) }
        }
        SecretKeySpec(bytes, "HmacSHA256")
    }

    @Bean
    fun jwtEncoder(): JwtEncoder = NimbusJwtEncoder(ImmutableSecret(key))

    @Bean
    fun jwtDecoder(): JwtDecoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build()
}

@Service
class AccessTokenService(private val encoder: JwtEncoder, private val props: AppProperties) {
    fun issue(userId: Long, email: String): Pair<String, Instant> {
        val now = Instant.now()
        val exp = now.plus(props.jwt.accessTokenTtl)
        val claims = JwtClaimsSet.builder()
            .issuer("openfinance360").subject(userId.toString()).claim("email", email)
            .issuedAt(now).expiresAt(exp).build()
        val token = encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).tokenValue
        return token to exp
    }
}
