package com.openfinance360.workspace

import com.openfinance360.common.args
import com.openfinance360.common.timestamp
import org.springframework.jdbc.core.RowMapper
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

data class AppUser(
    val userId: Long,
    val email: String,
    val name: String,
    val locale: String?,
    val theme: String,
    val active: Boolean,
    val lastLoginAt: OffsetDateTime?,
)

enum class Role { ADMIN, USER, READER }

data class Membership(val workspaceId: Long, val workspaceName: String, val role: Role, val active: Boolean)

@Repository
class UserRepository(private val jdbc: JdbcClient) {
    private val mapper = RowMapper { rs, _ ->
        AppUser(
            rs.getLong("user_id"), rs.getString("email"), rs.getString("name"), rs.getString("locale"),
            rs.getString("theme"), rs.getBoolean("active"), rs.timestamp("last_login_at"),
        )
    }

    fun findById(id: Long): AppUser? =
        jdbc.sql("select * from app_user where user_id = ?").param(id).query(mapper).optional().orElse(null)

    fun findByEmail(email: String): AppUser? =
        jdbc.sql("select * from app_user where lower(email) = lower(?)").param(email).query(mapper).optional().orElse(null)

    fun findByIdentity(provider: String, subject: String): AppUser? =
        jdbc.sql("select u.* from app_user u join user_identity i on i.user_id = u.user_id where i.provider = ? and i.subject = ?")
            .args(provider, subject).query(mapper).optional().orElse(null)

    fun create(email: String, name: String, locale: String?, actor: String): AppUser {
        val id = jdbc.sql("insert into app_user (email, name, locale, created_by, updated_by) values (?, ?, ?, ?, ?) returning user_id")
            .args(email.trim(), name, locale, actor, actor).query(Long::class.java).single()
        return findById(id)!!
    }

    fun linkIdentity(userId: Long, provider: String, subject: String) {
        jdbc.sql("insert into user_identity (user_id, provider, subject) values (?, ?, ?) on conflict (provider, subject) do nothing")
            .args(userId, provider, subject).update()
    }

    fun touchLogin(userId: Long) {
        jdbc.sql("update app_user set last_login_at = now() where user_id = ?").param(userId).update()
    }

    fun updateProfile(userId: Long, name: String, locale: String?, theme: String, actor: String) {
        jdbc.sql("update app_user set name = ?, locale = ?, theme = ?, updated_at = now(), updated_by = ? where user_id = ?")
            .args(name, locale, theme, actor, userId).update()
    }

    fun memberships(userId: Long): List<Membership> =
        jdbc.sql(
            """select m.workspace_id, w.name, m.role, m.active from workspace_member m
               join workspace w on w.workspace_id = m.workspace_id where m.user_id = ? order by w.name""",
        ).param(userId).query { rs, _ ->
            Membership(rs.getLong(1), rs.getString(2), Role.valueOf(rs.getString(3)), rs.getBoolean(4))
        }.list()

    fun membership(userId: Long, workspaceId: Long): Membership? = memberships(userId).firstOrNull { it.workspaceId == workspaceId }
}
