package com.openfinance360.account

import com.openfinance360.common.BadRequestException
import com.openfinance360.common.ForbiddenException
import com.openfinance360.common.NotFoundException
import com.openfinance360.common.args
import com.openfinance360.common.dateOrNull
import com.openfinance360.common.longOrNull
import com.openfinance360.list.ListService
import com.openfinance360.security.Access
import com.openfinance360.security.PermissionService
import com.openfinance360.security.Ws
import com.openfinance360.workspace.MemberService
import com.openfinance360.workspace.TrendMode
import com.openfinance360.workspace.WorkspaceService
import jakarta.validation.constraints.NotBlank
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.sql.ResultSet
import java.time.LocalDate

/** Highest yearly fee rate accepted (management fee of an envelope, ongoing charges of a fund): 20 %. */
val MAX_FEE_RATE: BigDecimal = BigDecimal("0.2")

data class Account(
    val accountId: Long,
    val name: String,
    val holderId: Long,
    val holderName: String,
    val institution: String?,
    val accountTypeId: Long,
    val accountTypeCode: String,
    val currency: String,
    val openingDate: LocalDate?,
    val closed: Boolean,
    val comment: String?,
    val access: Access,
    /** Yearly management fee on units of account (0.0075 = 0.75 %); null = none. */
    val managementFeeRate: BigDecimal? = null,
    /** Trend line of its value chart; null = as the workspace. */
    val trendMode: TrendMode? = null,
    /** Deferred debit cards only: the account that pays the card, and the days of the month (31 = last day). */
    val settlementAccountId: Long? = null,
    val cardCutoffDay: Int? = null,
    val cardDebitDay: Int? = null,
)

data class AccountRequest(
    @field:NotBlank val name: String,
    /** Owner: a holder id, or a user id (then the user's holder is used). Default: the current user. */
    val holderId: Long? = null,
    val ownerUserId: Long? = null,
    val institution: String? = null,
    val accountTypeId: Long,
    val currency: String? = null,
    val openingDate: LocalDate? = null,
    val closed: Boolean = false,
    val comment: String? = null,
    /** Yearly management fee on units of account, 0 to 0.2; null = none. */
    val managementFeeRate: BigDecimal? = null,
    /** Trend line of its value chart; null = as the workspace. */
    val trendMode: TrendMode? = null,
    /** Deferred debit cards only; ignored on other types. Days default to the last day of the month. */
    val settlementAccountId: Long? = null,
    val cardCutoffDay: Int? = null,
    val cardDebitDay: Int? = null,
)

data class AccountPermission(val userId: Long, val email: String, val name: String, val accessLevel: Access)
data class PermissionRequest(val userId: Long, val accessLevel: Access)

@Service
class AccountService(
    private val jdbc: JdbcClient,
    private val permissions: PermissionService,
    private val lists: ListService,
    private val workspaces: WorkspaceService,
    private val members: MemberService,
) {
    private val select = """select a.*, h.name as holder_name, t.code as type_code from account a
        join holder h on h.holder_id = a.holder_id join list_value t on t.list_value_id = a.account_type_id"""

    private fun map(rs: ResultSet, access: Access) = Account(
        rs.getLong("account_id"), rs.getString("name"), rs.getLong("holder_id"), rs.getString("holder_name"),
        rs.getString("institution"), rs.getLong("account_type_id"), rs.getString("type_code"), rs.getString("currency"),
        rs.dateOrNull("opening_date"), rs.getBoolean("closed"), rs.getString("comment"), access,
        rs.getBigDecimal("management_fee_rate"), rs.getString("trend_mode")?.let(TrendMode::valueOf),
        rs.longOrNull("settlement_account_id"), rs.getObject("card_cutoff_day") as Int?, rs.getObject("card_debit_day") as Int?,
    )

    /** Accounts the caller can see. */
    fun list(ws: Ws): List<Account> {
        val access = permissions.accessByAccount(ws)
        return jdbc.sql("$select where a.workspace_id = ? order by t.sort_order, a.name").param(ws.workspaceId)
            .query { rs, _ -> map(rs, access[rs.getLong("account_id")] ?: Access.NONE) }.list()
            .filter { it.access != Access.NONE }
    }

    fun get(ws: Ws, id: Long): Account {
        val access = permissions.accountAccess(ws, id)
        if (access == Access.NONE) throw NotFoundException("Account")
        return jdbc.sql("$select where a.workspace_id = ? and a.account_id = ?").args(ws.workspaceId, id)
            .query { rs, _ -> map(rs, access) }.single()
    }

    private fun resolveHolder(ws: Ws, req: AccountRequest): Long {
        req.holderId?.let { id ->
            if (members.holders(ws.workspaceId).none { it.holderId == id }) throw BadRequestException("invalid_holder", "Unknown holder")
            return id
        }
        val userId = req.ownerUserId ?: ws.userId
        if (members.list(ws.workspaceId).none { it.userId == userId }) throw BadRequestException("invalid_owner", "Unknown user")
        return workspaces.ensureHolderForUser(ws.workspaceId, userId, ws.actor)
    }

    private data class CardSettings(val settlementAccountId: Long?, val cutoffDay: Int?, val debitDay: Int?)

    private fun cardSettings(ws: Ws, req: AccountRequest, currency: String, self: Long?): CardSettings {
        if (lists.requireOf(ws.workspaceId, "ACCOUNT_TYPE", req.accountTypeId) != "DEFERRED_CARD") return CardSettings(null, null, null)
        val days = listOf(req.cardCutoffDay ?: 31, req.cardDebitDay ?: 31)
        if (days.any { it !in 1..31 }) throw BadRequestException("invalid_card_day", "Choose a day between 1 and 31")
        val from = req.settlementAccountId
        if (from != null) {
            // Naming the paying account moves money from it: WRITE on it, unless it was already set.
            val unchanged = self != null && get(ws, self).settlementAccountId == from
            if (!unchanged) permissions.requireWrite(ws, from)
            val paying = jdbc.sql("$select where a.workspace_id = ? and a.account_id = ?").args(ws.workspaceId, from)
                .query { rs, _ -> rs.getString("type_code") to rs.getString("currency") }.optional().orElseThrow { NotFoundException("Account") }
            if (from == self || paying.first == "DEFERRED_CARD" || paying.second != currency) {
                throw BadRequestException("invalid_settlement_account", "Choose a current account in the card's currency")
            }
        }
        return CardSettings(from, days[0], days[1])
    }

    /** Only a workspace ADMIN can create accounts. */
    private fun feeRate(req: AccountRequest): BigDecimal? = req.managementFeeRate?.also {
        if (it.signum() < 0 || it > MAX_FEE_RATE) throw BadRequestException("invalid_management_fee_rate", "The management fee must be between 0 and 20 %")
    }

    @Transactional
    fun create(ws: Ws, req: AccountRequest): Account {
        if (!ws.isAdmin) throw ForbiddenException("Only a workspace administrator can create accounts")
        lists.requireOf(ws.workspaceId, "ACCOUNT_TYPE", req.accountTypeId)
        val currency = req.currency ?: workspaces.get(ws.workspaceId).defaultCurrency
        lists.requireCurrency(ws.workspaceId, currency)
        val holder = resolveHolder(ws, req)
        val card = cardSettings(ws, req, currency, null)
        val id = jdbc.sql(
            """insert into account (workspace_id, name, holder_id, institution, account_type_id, currency, opening_date, closed, comment, management_fee_rate, trend_mode,
               settlement_account_id, card_cutoff_day, card_debit_day, created_by, updated_by)
               values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) returning account_id""",
        ).args(ws.workspaceId, req.name.trim(), holder, req.institution?.ifBlank { null }, req.accountTypeId, currency, req.openingDate, req.closed, req.comment, feeRate(req), req.trendMode?.name,
            card.settlementAccountId, card.cutoffDay, card.debitDay, ws.actor, ws.actor)
            .query(Long::class.java).single()
        return get(ws, id)
    }

    /** The owner (or a user with WRITE) can edit; changing the owner stays with the admin. */
    @Transactional
    fun update(ws: Ws, id: Long, req: AccountRequest): Account {
        permissions.requireWrite(ws, id)
        val current = get(ws, id)
        lists.requireOf(ws.workspaceId, "ACCOUNT_TYPE", req.accountTypeId)
        val currency = req.currency ?: current.currency
        lists.requireCurrency(ws.workspaceId, currency)
        val holder = if (req.holderId == null && req.ownerUserId == null) current.holderId else resolveHolder(ws, req)
        if (holder != current.holderId && !ws.isAdmin) throw ForbiddenException("Only an administrator can change the owner")
        val card = cardSettings(ws, req, currency, id)
        jdbc.sql(
            """update account set name = ?, holder_id = ?, institution = ?, account_type_id = ?, currency = ?, opening_date = ?, closed = ?,
               comment = ?, management_fee_rate = ?, trend_mode = ?, settlement_account_id = ?, card_cutoff_day = ?, card_debit_day = ?, updated_at = now(), updated_by = ? where account_id = ? and workspace_id = ?""",
        ).args(req.name.trim(), holder, req.institution?.ifBlank { null }, req.accountTypeId, currency, req.openingDate, req.closed, req.comment, feeRate(req), req.trendMode?.name,
            card.settlementAccountId, card.cutoffDay, card.debitDay, ws.actor, id, ws.workspaceId).update()
        return get(ws, id)
    }

    @Transactional
    fun delete(ws: Ws, id: Long) {
        if (!ws.isAdmin) throw ForbiddenException("Only a workspace administrator can delete accounts")
        get(ws, id)
        // Transfers with positions of other accounts lose their counterpart: detach them.
        jdbc.sql(
            """update operation set transfer_id = null, comment = coalesce(comment || ' · ', '') || 'counterpart account deleted'
               where workspace_id = ? and transfer_id in (select o.transfer_id from operation o join position p on p.position_id = o.position_id
               where p.account_id = ? and o.transfer_id is not null) and position_id not in (select position_id from position where account_id = ?)""",
        ).args(ws.workspaceId, id, id).update()
        jdbc.sql("delete from account where account_id = ? and workspace_id = ?").args(id, ws.workspaceId).update()
    }

    fun permissions(ws: Ws, id: Long): List<AccountPermission> {
        permissions.requireRead(ws, id)
        return jdbc.sql(
            """select u.user_id, u.email, u.name, p.access_level from account_permission p join app_user u on u.user_id = p.user_id
               where p.account_id = ? and p.workspace_id = ? order by u.name""",
        ).args(id, ws.workspaceId).query { rs, _ -> AccountPermission(rs.getLong(1), rs.getString(2), rs.getString(3), Access.valueOf(rs.getString(4))) }.list()
    }

    private fun requireManage(ws: Ws, id: Long) {
        val owner = jdbc.sql("select h.user_id from account a join holder h on h.holder_id = a.holder_id where a.account_id = ? and a.workspace_id = ?")
            .args(id, ws.workspaceId).query { rs, _ -> rs.getObject(1) as Long? }.optional().orElseThrow { NotFoundException("Account") }
        if (!ws.isAdmin && owner != ws.userId) throw ForbiddenException("Only the administrator or the owner manage permissions")
    }

    fun setPermission(ws: Ws, id: Long, req: PermissionRequest): List<AccountPermission> {
        requireManage(ws, id)
        if (req.accessLevel == Access.NONE) return removePermission(ws, id, req.userId)
        if (members.list(ws.workspaceId).none { it.userId == req.userId }) throw BadRequestException("invalid_user", "Not a member")
        jdbc.sql(
            """insert into account_permission (workspace_id, account_id, user_id, access_level, created_by, updated_by) values (?, ?, ?, ?, ?, ?)
               on conflict (account_id, user_id) do update set access_level = excluded.access_level, updated_at = now(), updated_by = excluded.updated_by""",
        ).args(ws.workspaceId, id, req.userId, req.accessLevel.name, ws.actor, ws.actor).update()
        return permissions(ws, id)
    }

    fun removePermission(ws: Ws, id: Long, userId: Long): List<AccountPermission> {
        requireManage(ws, id)
        jdbc.sql("delete from account_permission where account_id = ? and user_id = ? and workspace_id = ?").args(id, userId, ws.workspaceId).update()
        return permissions(ws, id)
    }
}
