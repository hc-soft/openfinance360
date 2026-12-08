package com.openfinance360.email

import com.openfinance360.common.BadRequestException
import com.openfinance360.common.Crypto
import com.openfinance360.common.args
import com.openfinance360.common.dateOrNull
import com.openfinance360.common.intOrNull
import com.openfinance360.common.longArray
import com.openfinance360.security.Ws
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate

data class EmailSettings(
    val enabled: Boolean,
    val frequency: String,
    val dayOfWeek: Int,
    val dayOfMonth: Int,
    val recipientUserIds: List<Long>,
    val smtpHost: String?,
    val smtpPort: Int?,
    val smtpUsername: String?,
    /** Never returned: true when a password is stored. */
    val smtpPasswordSet: Boolean,
    val smtpFrom: String?,
    val smtpStarttls: Boolean,
    val lastSentOn: LocalDate?,
)

data class EmailSettingsRequest(
    val enabled: Boolean = false,
    val frequency: String = "WEEKLY",
    val dayOfWeek: Int = 5,
    val dayOfMonth: Int = 1,
    val recipientUserIds: List<Long> = emptyList(),
    val smtpHost: String? = null,
    val smtpPort: Int? = null,
    val smtpUsername: String? = null,
    /** null = keep the stored password; empty = remove it. */
    val smtpPassword: String? = null,
    val smtpFrom: String? = null,
    val smtpStarttls: Boolean = true,
)

@Service
class EmailSettingsService(private val jdbc: JdbcClient, private val crypto: Crypto) {
    fun get(workspaceId: Long): EmailSettings = jdbc.sql("select * from email_settings where workspace_id = ?").param(workspaceId).query { rs, _ ->
        EmailSettings(
            rs.getBoolean("enabled"), rs.getString("frequency"), rs.getInt("day_of_week"), rs.getInt("day_of_month"),
            rs.longArray("recipient_user_ids"), rs.getString("smtp_host"), rs.intOrNull("smtp_port"), rs.getString("smtp_username"),
            rs.getString("smtp_password_enc") != null, rs.getString("smtp_from"), rs.getBoolean("smtp_starttls"), rs.dateOrNull("last_sent_on"),
        )
    }.single()

    fun password(workspaceId: Long): String? =
        jdbc.sql("select smtp_password_enc from email_settings where workspace_id = ?").param(workspaceId)
            .query { rs, _ -> rs.getString(1) }.single()?.let { crypto.decrypt(it) }

    fun update(ws: Ws, r: EmailSettingsRequest): EmailSettings {
        ws.requireAdmin()
        if (r.frequency !in setOf("WEEKLY", "MONTHLY")) throw BadRequestException("invalid_frequency", "Invalid frequency")
        if (r.dayOfWeek !in 1..7 || r.dayOfMonth !in 1..28) throw BadRequestException("invalid_day", "Invalid day")
        jdbc.sql(
            """update email_settings set enabled = ?, frequency = ?, day_of_week = ?, day_of_month = ?, recipient_user_ids = ?,
               smtp_host = ?, smtp_port = ?, smtp_username = ?, smtp_from = ?, smtp_starttls = ?, updated_at = now(), updated_by = ?
               where workspace_id = ?""",
        ).args(
            r.enabled, r.frequency, r.dayOfWeek, r.dayOfMonth, r.recipientUserIds.toTypedArray(), r.smtpHost?.ifBlank { null },
            r.smtpPort, r.smtpUsername?.ifBlank { null }, r.smtpFrom?.ifBlank { null }, r.smtpStarttls, ws.actor, ws.workspaceId,
        ).update()
        if (r.smtpPassword != null) {
            jdbc.sql("update email_settings set smtp_password_enc = ? where workspace_id = ?")
                .args(r.smtpPassword.ifBlank { null }?.let { crypto.encrypt(it) }, ws.workspaceId).update()
        }
        return get(ws.workspaceId)
    }

    fun markSent(workspaceId: Long, date: LocalDate) {
        jdbc.sql("update email_settings set last_sent_on = ? where workspace_id = ?").args(date, workspaceId).update()
    }
}

@RestController
@RequestMapping("/api/v1/workspace/email")
class EmailSettingsController(private val settings: EmailSettingsService) {
    @GetMapping
    fun get(ws: Ws): EmailSettings { ws.requireAdmin(); return settings.get(ws.workspaceId) }

    @PutMapping
    fun update(ws: Ws, @RequestBody r: EmailSettingsRequest) = settings.update(ws, r)
}
