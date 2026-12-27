package com.openfinance360.common

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties("of360")
data class AppProperties(
    val frontendUrl: String = "http://localhost:5173",
    val serverAdmins: String = "",
    val devLoginEnabled: Boolean = false,
    val encryptionKey: String = "",
    val cookieSecure: Boolean = true,
    val jwt: Jwt = Jwt(),
    val auth: Auth = Auth(),
    val prices: Prices = Prices(),
    val jobs: Jobs = Jobs(),
    val bankSync: BankSync = BankSync(),
) {
    data class Jwt(
        val secret: String = "",
        val accessTokenTtl: Duration = Duration.ofMinutes(15),
        val refreshTokenTtl: Duration = Duration.ofDays(30),
    )

    data class Provider(
        val clientId: String = "",
        val clientSecret: String = "",
        val tenant: String = "common",
        val issuerUri: String = "",
        val name: String = "",
    )

    data class Auth(val providers: Map<String, Provider> = emptyMap())
    data class Prices(val enabled: Boolean = true, val yahooBaseUrl: String = "https://query1.finance.yahoo.com")
    data class Jobs(val enabled: Boolean = true)
    data class BankSync(
        val woob: Woob = Woob(),
        /** Folder of the server holding the Microsoft Money files (.mny), only ever read; empty = off. */
        val moneyPath: String = "",
    )

    /** The Woob bridge container (woob-bridge/), reachable on the Compose network only; empty url = off. */
    data class Woob(val url: String = "", val token: String = "") {
        val configured get() = url.isNotBlank()
    }

    fun serverAdminEmails(): Set<String> =
        serverAdmins.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
}
