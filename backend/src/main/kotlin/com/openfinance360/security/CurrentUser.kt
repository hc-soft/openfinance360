package com.openfinance360.security

import com.openfinance360.common.AppProperties
import com.openfinance360.common.ForbiddenException
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.stereotype.Component

data class CurrentUser(val userId: Long, val email: String, val serverAdmin: Boolean)

@Component
class CurrentUserProvider(private val props: AppProperties) {
    fun get(): CurrentUser {
        val jwt = SecurityContextHolder.getContext().authentication?.principal as? Jwt
            ?: throw ForbiddenException("Not authenticated")
        val email = jwt.getClaimAsString("email") ?: ""
        return CurrentUser(jwt.subject!!.toLong(), email, email.lowercase() in props.serverAdminEmails())
    }

    fun actor(): String = runCatching { get().email }.getOrDefault("system")
}
