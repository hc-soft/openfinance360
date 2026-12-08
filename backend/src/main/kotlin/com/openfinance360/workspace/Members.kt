package com.openfinance360.workspace

import com.openfinance360.common.args
import com.openfinance360.common.BadRequestException
import com.openfinance360.common.NotFoundException
import com.openfinance360.common.timestamp
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

data class Member(
    val userId: Long, val email: String, val name: String, val role: Role, val active: Boolean, val lastLoginAt: OffsetDateTime?,
)
data class Holder(val holderId: Long, val name: String, val userId: Long?)

@Service
class MemberService(private val jdbc: JdbcClient, private val users: UserRepository, private val workspaces: WorkspaceService) {
    fun list(workspaceId: Long): List<Member> = jdbc.sql(
        """select u.user_id, u.email, u.name, m.role, m.active, u.last_login_at from workspace_member m
           join app_user u on u.user_id = m.user_id where m.workspace_id = ? order by u.name""",
    ).param(workspaceId).query { rs, _ ->
        Member(rs.getLong(1), rs.getString(2), rs.getString(3), Role.valueOf(rs.getString(4)), rs.getBoolean(5), rs.timestamp("last_login_at"))
    }.list()

    /** Adds a user by e-mail (invitation): they can log in with any provider using that e-mail. */
    @Transactional
    fun add(workspaceId: Long, email: String, name: String?, role: Role, actor: String): Member {
        if (!email.contains('@')) throw BadRequestException("invalid_email", "Invalid e-mail")
        val user = users.findByEmail(email) ?: users.create(email, name?.takeIf { it.isNotBlank() } ?: email.substringBefore('@'), null, actor)
        workspaces.addMember(workspaceId, user.userId, role, actor)
        return list(workspaceId).first { it.userId == user.userId }
    }

    @Transactional
    fun update(workspaceId: Long, userId: Long, role: Role, active: Boolean, actor: String): Member {
        val current = list(workspaceId).firstOrNull { it.userId == userId } ?: throw NotFoundException("Member")
        val otherAdmins = list(workspaceId).count { it.userId != userId && it.role == Role.ADMIN && it.active }
        if (current.role == Role.ADMIN && (role != Role.ADMIN || !active) && otherAdmins == 0) {
            throw BadRequestException("last_admin", "A workspace needs at least one active administrator")
        }
        jdbc.sql("update workspace_member set role = ?, active = ?, updated_at = now(), updated_by = ? where workspace_id = ? and user_id = ?")
            .args(role.name, active, actor, workspaceId, userId).update()
        return list(workspaceId).first { it.userId == userId }
    }

    fun holders(workspaceId: Long): List<Holder> =
        jdbc.sql("select holder_id, name, user_id from holder where workspace_id = ? order by name").param(workspaceId)
            .query { rs, _ -> Holder(rs.getLong(1), rs.getString(2), rs.getObject(3) as Long?) }.list()

    fun createHolder(workspaceId: Long, name: String, userId: Long?, actor: String): Holder {
        val id = jdbc.sql("insert into holder (workspace_id, name, user_id, created_by, updated_by) values (?, ?, ?, ?, ?) returning holder_id")
            .args(workspaceId, name, userId, actor, actor).query(Long::class.java).single()
        return holders(workspaceId).first { it.holderId == id }
    }

    fun updateHolder(workspaceId: Long, holderId: Long, name: String, userId: Long?, actor: String): Holder {
        val n = jdbc.sql("update holder set name = ?, user_id = ?, updated_at = now(), updated_by = ? where holder_id = ? and workspace_id = ?")
            .args(name, userId, actor, holderId, workspaceId).update()
        if (n == 0) throw NotFoundException("Holder")
        return holders(workspaceId).first { it.holderId == holderId }
    }

    fun deleteHolder(workspaceId: Long, holderId: Long) {
        val used = jdbc.sql("select count(*) from account where holder_id = ? and workspace_id = ?").args(holderId, workspaceId)
            .query(Int::class.java).single()
        if (used > 0) throw BadRequestException("holder_in_use", "This holder owns accounts")
        if (jdbc.sql("delete from holder where holder_id = ? and workspace_id = ?").args(holderId, workspaceId).update() == 0) {
            throw NotFoundException("Holder")
        }
    }
}
