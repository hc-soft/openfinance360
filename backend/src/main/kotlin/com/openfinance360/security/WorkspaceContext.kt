package com.openfinance360.security

import com.openfinance360.common.BadRequestException
import com.openfinance360.common.ForbiddenException
import com.openfinance360.workspace.Role
import com.openfinance360.workspace.UserRepository
import org.springframework.context.annotation.Configuration
import org.springframework.core.MethodParameter
import org.springframework.stereotype.Component
import org.springframework.web.bind.support.WebDataBinderFactory
import org.springframework.web.context.request.NativeWebRequest
import org.springframework.web.method.support.HandlerMethodArgumentResolver
import org.springframework.web.method.support.ModelAndViewContainer
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer

const val WORKSPACE_HEADER = "X-Workspace-Id"

/** The workspace a request works in, checked against the caller's membership. */
data class Ws(val workspaceId: Long, val user: CurrentUser, val role: Role) {
    val userId get() = user.userId
    val actor get() = user.email
    val isAdmin get() = role == Role.ADMIN

    fun requireAdmin() {
        if (!isAdmin) throw ForbiddenException("Workspace administrator only")
    }

    fun requireNotReader() {
        if (role == Role.READER) throw ForbiddenException("Read-only access")
    }
}

@Component
class WsResolver(private val users: UserRepository, private val current: CurrentUserProvider) : HandlerMethodArgumentResolver {
    override fun supportsParameter(parameter: MethodParameter) = parameter.parameterType == Ws::class.java

    override fun resolveArgument(
        parameter: MethodParameter, mavContainer: ModelAndViewContainer?, webRequest: NativeWebRequest, binderFactory: WebDataBinderFactory?,
    ): Ws {
        val user = current.get()
        val id = webRequest.getHeader(WORKSPACE_HEADER)?.toLongOrNull()
            ?: throw BadRequestException("workspace_required", "Header $WORKSPACE_HEADER is required")
        val m = users.membership(user.userId, id)
        if (m == null || !m.active) throw ForbiddenException("Not a member of this workspace")
        return Ws(id, user, m.role)
    }
}

@Configuration
class WebConfig(private val resolver: WsResolver) : WebMvcConfigurer {
    override fun addArgumentResolvers(resolvers: MutableList<HandlerMethodArgumentResolver>) {
        resolvers += resolver
    }
}
