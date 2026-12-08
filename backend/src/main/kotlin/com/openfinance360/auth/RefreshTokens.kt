package com.openfinance360.auth

import com.openfinance360.common.args
import com.openfinance360.common.AppProperties
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.ResponseCookie
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Base64

const val REFRESH_COOKIE = "of360_refresh"

/** Opaque refresh tokens, stored hashed, rotated on every use. */
@Service
class RefreshTokens(private val jdbc: JdbcClient, private val props: AppProperties) {
    private val random = SecureRandom()

    private fun hash(token: String) =
        MessageDigest.getInstance("SHA-256").digest(token.toByteArray()).joinToString("") { "%02x".format(it) }

    fun issue(userId: Long, response: HttpServletResponse) {
        val bytes = ByteArray(32).also { random.nextBytes(it) }
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        val expires = Instant.now().plus(props.jwt.refreshTokenTtl)
        jdbc.sql("insert into refresh_token (user_id, token_hash, expires_at) values (?, ?, ?)")
            .args(userId, hash(token), OffsetDateTime.ofInstant(expires, ZoneOffset.UTC)).update()
        response.addHeader("Set-Cookie", cookie(token, props.jwt.refreshTokenTtl.seconds).toString())
    }

    /** Returns the user id and revokes the token (rotation), or null if invalid. */
    fun consume(token: String?): Long? {
        if (token.isNullOrBlank()) return null
        return jdbc.sql(
            """update refresh_token set revoked = true, updated_at = now()
               where token_hash = ? and not revoked and expires_at > now() returning user_id""",
        ).param(hash(token)).query(Long::class.java).optional().orElse(null)
    }

    fun revokeAll(userId: Long) {
        jdbc.sql("update refresh_token set revoked = true where user_id = ? and not revoked").param(userId).update()
    }

    fun purgeExpired() {
        jdbc.sql("delete from refresh_token where expires_at < now() - interval '7 days' or (revoked and updated_at < now() - interval '7 days')").update()
    }

    fun clear(response: HttpServletResponse) {
        response.addHeader("Set-Cookie", cookie("", 0).toString())
    }

    private fun cookie(value: String, maxAge: Long) = ResponseCookie.from(REFRESH_COOKIE, value)
        .httpOnly(true).secure(props.cookieSecure).sameSite("Strict").path("/api/v1/auth").maxAge(maxAge).build()
}
