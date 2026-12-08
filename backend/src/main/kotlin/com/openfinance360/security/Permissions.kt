package com.openfinance360.security

import com.openfinance360.common.args
import com.openfinance360.common.ForbiddenException
import com.openfinance360.common.NotFoundException
import com.openfinance360.workspace.Role
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service

enum class Access { NONE, READ, WRITE }

/**
 * Account permission rules (INITIAL-PROMPT.md §3):
 * ADMIN: everything in the workspace. USER: write where owner or WRITE, read where READ.
 * READER: read-only, only on accounts granted to them.
 */
object PermissionRules {
    fun effective(role: Role, isOwner: Boolean, granted: Access?): Access = when (role) {
        Role.ADMIN -> Access.WRITE
        Role.USER -> when {
            isOwner -> Access.WRITE
            else -> granted ?: Access.NONE
        }
        Role.READER -> if (isOwner || granted != null) Access.READ else Access.NONE
    }
}

@Service
class PermissionService(private val jdbc: JdbcClient) {
    /** Effective access of the caller on every account of the workspace. */
    fun accessByAccount(ws: Ws): Map<Long, Access> =
        jdbc.sql(
            """select a.account_id, (h.user_id = :user) as owner, p.access_level
               from account a join holder h on h.holder_id = a.holder_id
               left join account_permission p on p.account_id = a.account_id and p.user_id = :user
               where a.workspace_id = :ws""",
        ).param("user", ws.userId).param("ws", ws.workspaceId).query { rs, _ ->
            rs.getLong(1) to PermissionRules.effective(ws.role, rs.getBoolean(2), rs.getString(3)?.let { Access.valueOf(it) })
        }.list().toMap()

    fun visibleAccountIds(ws: Ws): Set<Long> = accessByAccount(ws).filterValues { it != Access.NONE }.keys

    fun accountAccess(ws: Ws, accountId: Long): Access {
        val row = jdbc.sql(
            """select (h.user_id = :user) as owner, p.access_level
               from account a join holder h on h.holder_id = a.holder_id
               left join account_permission p on p.account_id = a.account_id and p.user_id = :user
               where a.workspace_id = :ws and a.account_id = :acc""",
        ).param("user", ws.userId).param("ws", ws.workspaceId).param("acc", accountId).query { rs, _ ->
            PermissionRules.effective(ws.role, rs.getBoolean(1), rs.getString(2)?.let { Access.valueOf(it) })
        }.optional().orElse(null) ?: throw NotFoundException("Account")
        return row
    }

    fun requireRead(ws: Ws, accountId: Long) {
        if (accountAccess(ws, accountId) == Access.NONE) throw NotFoundException("Account")
    }

    fun requireWrite(ws: Ws, accountId: Long) {
        when (accountAccess(ws, accountId)) {
            Access.WRITE -> Unit
            Access.READ -> throw ForbiddenException("Read-only access to this account")
            Access.NONE -> throw NotFoundException("Account")
        }
    }

    fun accountOfPosition(ws: Ws, positionId: Long): Long =
        jdbc.sql("select account_id from position where position_id = ? and workspace_id = ?")
            .args(positionId, ws.workspaceId).query(Long::class.java).optional().orElseThrow { NotFoundException("Position") }

    fun requireReadPosition(ws: Ws, positionId: Long) = requireRead(ws, accountOfPosition(ws, positionId))
    fun requireWritePosition(ws: Ws, positionId: Long) = requireWrite(ws, accountOfPosition(ws, positionId))

    fun requireServerAdmin(user: CurrentUser) {
        if (!user.serverAdmin) throw ForbiddenException("Server administrator only")
    }
}
