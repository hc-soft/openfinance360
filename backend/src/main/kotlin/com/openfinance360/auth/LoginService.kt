package com.openfinance360.auth

import com.openfinance360.admin.ServerParameters
import com.openfinance360.common.ApiException
import com.openfinance360.common.AppProperties
import com.openfinance360.workspace.AppUser
import com.openfinance360.workspace.UserRepository
import com.openfinance360.workspace.WorkspaceService
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** The reason is also the error code of the API; the login page shows a message for each (login.error_<reason>). */
class LoginRefusedException(val reason: String) : ApiException(HttpStatus.FORBIDDEN, reason, "Sign-in refused: $reason")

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
     * - Server admin e-mail: created.
     * - Otherwise only when self-registration is on: created with a personal workspace.
     * A server admin who belongs to no workspace, new or not, gets a default one at sign-in.
     */
    @Transactional
    fun login(provider: String, subject: String, email: String?, name: String?, locale: String?): AppUser {
        users.findByIdentity(provider, subject)?.let { return checkActive(it) }
        if (email.isNullOrBlank()) throw LoginRefusedException("email_missing")
        val displayName = name?.takeIf { it.isNotBlank() } ?: email.substringBefore('@')
        val existing = users.findByEmail(email)
        val user = when {
            existing != null -> existing
            email.lowercase() in props.serverAdminEmails() -> users.create(email, displayName, locale, "system")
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
        ensureDefaultWorkspace(user)
        return user
    }

    /**
     * Gives a server admin without an active workspace one of their own. Existing workspaces are never joined: they hold
     * other people's data. touchLogin has just locked the user's row, so two sign-ins at once create a single workspace.
     */
    private fun ensureDefaultWorkspace(user: AppUser) {
        if (user.email.lowercase() !in props.serverAdminEmails()) return
        if (users.memberships(user.userId).any { it.active }) return
        workspaces.create(user.name, user.userId, "system")
    }
}
