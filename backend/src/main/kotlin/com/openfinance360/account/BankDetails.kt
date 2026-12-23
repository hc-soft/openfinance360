package com.openfinance360.account

import com.openfinance360.common.BadRequestException
import com.openfinance360.common.args
import com.openfinance360.security.PermissionService
import com.openfinance360.security.Ws
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

object Iban {
    fun clean(s: String?): String? = s?.filterNot { it.isWhitespace() }?.uppercase()?.ifEmpty { null }

    /** Country, check digits, up to 30 characters, and the ISO 7064 remainder (mod 97 = 1). */
    fun isValid(iban: String): Boolean {
        if (!FORMAT.matches(iban)) return false
        val rest = (iban.drop(4) + iban.take(4)).fold(0) { r, c -> if (c.isDigit()) (r * 10 + (c - '0')) % 97 else (r * 100 + (c - 'A' + 10)) % 97 }
        return rest == 1
    }

    fun isValidBic(bic: String) = BIC_FORMAT.matches(bic)

    private val FORMAT = Regex("[A-Z]{2}[0-9]{2}[A-Z0-9]{11,30}")
    private val BIC_FORMAT = Regex("[A-Z0-9]{4}[A-Z]{2}[A-Z0-9]{2}([A-Z0-9]{3})?")
}

enum class BankDetailsSource { MANUAL, BANK }

/** One set of bank details to give to someone who pays into the account. The IBAN is complete, unlike the identity shown on the account. */
data class BankDetails(val source: BankDetailsSource, val iban: String, val bic: String?, val holder: String, val label: String?)

data class AccountBankDetails(
    /** Typed by hand; null = none. */
    val iban: String?, val bic: String?,
    /** What to show: the IBAN typed by hand, otherwise those of the linked bank accounts; empty if there is none. */
    val details: List<BankDetails>,
)

data class BankDetailsRequest(val iban: String? = null, val bic: String? = null)

@Service
class BankDetailsService(private val jdbc: JdbcClient, private val accounts: AccountService, private val permissions: PermissionService) {
    /** The complete IBAN is for those who can edit the account; the others only see it masked. */
    fun get(ws: Ws, accountId: Long): AccountBankDetails {
        permissions.requireWrite(ws, accountId)
        val account = accounts.get(ws, accountId)
        val (iban, bic) = jdbc.sql("select iban, bic from account where account_id = ? and workspace_id = ?").args(accountId, ws.workspaceId)
            .query { rs, _ -> rs.getString(1) to rs.getString(2) }.single()
        if (iban != null) return AccountBankDetails(iban, bic, listOf(BankDetails(BankDetailsSource.MANUAL, iban, bic, account.holderName, null)))
        val fromBank = jdbc.sql(
            """select e.iban, e.owner_name, e.label from external_account e left join position p on p.position_id = e.position_id
               where e.workspace_id = ? and coalesce(e.account_id, p.account_id) = ? and not e.ignored and e.iban is not null order by e.label, e.external_account_id""",
        ).args(ws.workspaceId, accountId).query { rs, _ -> Triple(rs.getString(1), rs.getString(2), rs.getString(3)) }.list()
            // A bank may send a masked or partial number: not something to give to anyone.
            .mapNotNull { (raw, owner, label) ->
                Iban.clean(raw)?.takeIf(Iban::isValid)?.let { BankDetails(BankDetailsSource.BANK, it, bic, owner ?: account.holderName, label) }
            }.distinctBy { it.iban }
        return AccountBankDetails(null, bic, fromBank)
    }

    @Transactional
    fun set(ws: Ws, accountId: Long, req: BankDetailsRequest): AccountBankDetails {
        permissions.requireWrite(ws, accountId)
        val iban = Iban.clean(req.iban)
        val bic = Iban.clean(req.bic)
        if (iban != null && !Iban.isValid(iban)) throw BadRequestException("invalid_iban", "This IBAN is not valid: check its characters")
        if (bic != null && !Iban.isValidBic(bic)) throw BadRequestException("invalid_bic", "A BIC has 8 or 11 characters")
        jdbc.sql("update account set iban = ?, bic = ?, updated_at = now(), updated_by = ? where account_id = ? and workspace_id = ?")
            .args(iban, bic, ws.actor, accountId, ws.workspaceId).update()
        return get(ws, accountId)
    }
}

@RestController
@RequestMapping("/api/v1/accounts/{id}/bank-details")
class BankDetailsController(private val service: BankDetailsService) {
    @GetMapping
    fun get(ws: Ws, @PathVariable id: Long) = service.get(ws, id)

    @PutMapping
    fun set(ws: Ws, @PathVariable id: Long, @RequestBody req: BankDetailsRequest) = service.set(ws, id, req)
}
