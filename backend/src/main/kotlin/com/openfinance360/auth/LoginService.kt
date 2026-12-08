package com.openfinance360.auth

import com.openfinance360.admin.ServerParameters
import com.openfinance360.common.AppProperties
import com.openfinance360.workspace.AppUser
import com.openfinance360.workspace.UserRepository
import com.openfinance360.workspace.WorkspaceService
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

class LoginRefusedException(val reason: String) : RuntimeException(reason)

@Service
class LoginService(
    private val users: UserRepository,
    private val workspaces: WorkspaceService,
    private val params: ServerParameters,
    private val props: AppProperties,
) {
    /**
     * Finds or creates the user for an external identity.
     * - Known identity: that user.
     * - Known e-mail (invited by a workspace admin): links the identity.
     * - Server admin e-mail: created; the very first one also gets a first workspace.
     * - Otherwise only when self-registration is on: created with a personal workspace.
     */
    @Transactional
    fun login(provider: String, subject: String, email: String?, name: String?, locale: String?): AppUser {
        users.findByIdentity(provider, subject)?.let { return checkActive(it) }
        if (email.isNullOrBlank()) throw LoginRefusedException("email_missing")
        val displayName = name?.takeIf { it.isNotBlank() } ?: email.substringBefore('@')
        val existing = users.findByEmail(email)
        val user = when {
            existing != null -> existing
            email.lowercase() in props.serverAdminEmails() -> users.create(email, displayName, locale, "system").also {
                if (workspaces.count() == 0) workspaces.create("$displayName", it.userId, "system")
            }
            params.flag("auth.self_registration") -> users.create(email, displayName, locale, "system").also {
                workspaces.create(displayName, it.userId, "system")
            }
            else -> throw LoginRefusedException("not_invited")
        }
        users.linkIdentity(user.userId, provider, subject)
        return checkActive(user)
    }

    private fun checkActive(user: AppUser): AppUser {
        if (!user.active) throw LoginRefusedException("inactive")
        users.touchLogin(user.userId)
        return user
    }
}
