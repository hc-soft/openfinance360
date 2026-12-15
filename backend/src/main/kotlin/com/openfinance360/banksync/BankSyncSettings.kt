package com.openfinance360.banksync

import com.openfinance360.common.AppProperties
import com.openfinance360.common.BadRequestException
import com.openfinance360.common.Crypto
import com.openfinance360.common.args
import com.openfinance360.security.Ws
import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import java.nio.file.Path

/** Where the Enable Banking application in use comes from. */
enum class CredentialSource { WORKSPACE, SERVER, NONE }

data class BankSyncSettings(
    val appId: String?,
    /** Never returned: true when the workspace stores a private key. */
    val keySet: Boolean,
    val country: String?,
    /** The application actually used: the workspace's when both its id and key are set, else the server's. */
    val source: CredentialSource,
    val serverConfigured: Boolean,
)

data class BankSyncSettingsRequest(
    val appId: String? = null,
    /** PEM text. null = keep the stored key; empty = remove it. */
    val privateKey: String? = null,
    val country: String? = null,
)

/**
 * The Enable Banking application of a workspace, set in the app by its administrators. The key is
 * stored encrypted. Without one, the server's ENABLE_BANKING_APP_ID and key file are used.
 */
@Service
class BankSyncSettingsService(private val jdbc: JdbcClient, private val crypto: Crypto, private val props: AppProperties) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val server get() = props.bankSync.enableBanking

    private data class Row(val appId: String?, val keyEnc: String?, val country: String?)

    private fun row(workspaceId: Long): Row? =
        jdbc.sql("select enable_banking_app_id, enable_banking_key_enc, country from bank_sync_settings where workspace_id = ?")
            .param(workspaceId).query { rs, _ -> Row(rs.getString(1), rs.getString(2), rs.getString(3)) }.optional().orElse(null)

    private fun serverCredentials(): EbCredentials? {
        if (!server.configured) return null
        return runCatching { EbCredentials(server.appId, HttpEnableBankingApi.readKey(Path.of(server.keyFile))) }
            .onFailure { log.warn("Cannot read the Enable Banking key file {}: {}", server.keyFile, it.message) }.getOrNull()
    }

    /** The application to call Enable Banking with for [workspaceId], or null when none is set up. */
    fun credentials(workspaceId: Long): EbCredentials? {
        val r = row(workspaceId)
        if (r?.appId != null && r.keyEnc != null) return EbCredentials(r.appId, crypto.decrypt(r.keyEnc))
        return serverCredentials()
    }

    fun country(workspaceId: Long): String = row(workspaceId)?.country ?: server.country

    fun get(ws: Ws): BankSyncSettings {
        ws.requireAdmin()
        val r = row(ws.workspaceId)
        val source = when {
            r?.appId != null && r.keyEnc != null -> CredentialSource.WORKSPACE
            server.configured -> CredentialSource.SERVER
            else -> CredentialSource.NONE
        }
        return BankSyncSettings(r?.appId, r?.keyEnc != null, r?.country, source, server.configured)
    }

    fun update(ws: Ws, req: BankSyncSettingsRequest): BankSyncSettings {
        ws.requireAdmin()
        val appId = req.appId?.trim()?.ifEmpty { null }
        if (appId != null && !APP_ID.matches(appId)) throw BadRequestException("invalid_app_id", "Invalid Enable Banking application id")
        val country = req.country?.trim()?.uppercase()?.ifEmpty { null }
        if (country != null && !Regex("[A-Z]{2}").matches(country)) throw BadRequestException("invalid_country", "Invalid country code")
        val key = req.privateKey?.trim()
        if (!key.isNullOrEmpty()) {
            try {
                HttpEnableBankingApi.parseKey(key)
            } catch (e: Exception) {
                throw BadRequestException("invalid_key", e.message ?: "Invalid private key")
            }
        }
        jdbc.sql(
            """insert into bank_sync_settings (workspace_id, enable_banking_app_id, country, created_by, updated_by) values (?, ?, ?, ?, ?)
               on conflict (workspace_id) do update set enable_banking_app_id = excluded.enable_banking_app_id, country = excluded.country,
               updated_at = now(), updated_by = excluded.updated_by""",
        ).args(ws.workspaceId, appId, country, ws.actor, ws.actor).update()
        if (key != null) {
            jdbc.sql("update bank_sync_settings set enable_banking_key_enc = ? where workspace_id = ?")
                .args(key.ifEmpty { null }?.let { crypto.encrypt(it) }, ws.workspaceId).update()
        }
        return get(ws)
    }

    companion object {
        /** Enable Banking application ids are UUIDs; kept loose to accept any id the control panel shows. */
        private val APP_ID = Regex("[A-Za-z0-9-]{8,100}")
    }
}
