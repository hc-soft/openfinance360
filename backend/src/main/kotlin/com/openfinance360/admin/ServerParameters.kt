package com.openfinance360.admin

import com.openfinance360.common.args
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service

@Service
class ServerParameters(private val jdbc: JdbcClient) {
    companion object {
        val KNOWN = listOf(
            "auth.providers.enabled", "auth.self_registration", "i18n.languages",
            "prices.schedule", "prices.yahoo.throttle_ms",
            "smtp.host", "smtp.port", "smtp.username", "smtp.password", "smtp.from", "smtp.starttls",
        )
        val SECRET = setOf("smtp.password")
    }

    fun all(): Map<String, String?> =
        jdbc.sql("select param_key, param_value from server_parameter order by param_key")
            .query { rs, _ -> rs.getString(1) to rs.getString(2) }.list().toMap()

    fun get(key: String): String? =
        jdbc.sql("select param_value from server_parameter where param_key = ?").param(key)
            .query(String::class.java).optional().orElse(null)

    fun set(key: String, value: String?, actor: String) {
        jdbc.sql(
            """insert into server_parameter (param_key, param_value, created_by, updated_by) values (?, ?, ?, ?)
               on conflict (param_key) do update set param_value = excluded.param_value, updated_at = now(), updated_by = excluded.updated_by""",
        ).args(key, value, actor, actor).update()
    }

    fun list(key: String): List<String> = get(key)?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList()
    fun flag(key: String): Boolean = get(key)?.toBoolean() ?: false
}
