package com.openfinance360.workspace

import com.openfinance360.admin.ServerParameters
import com.openfinance360.security.Access
import com.openfinance360.security.CurrentUserProvider
import com.openfinance360.security.PermissionService
import com.openfinance360.security.Ws
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

data class MeResponse(
    val userId: Long, val email: String, val name: String, val locale: String?, val theme: String,
    val serverAdmin: Boolean, val workspaces: List<Membership>, val languages: List<String>,
)
data class ProfileUpdate(@field:NotBlank val name: String, val locale: String?, val theme: String = "system")
data class Permissions(
    val workspaceId: Long, val role: Role, val canManageWorkspace: Boolean, val canCreateAccounts: Boolean,
    val accounts: Map<Long, Access>,
)
data class MemberRequest(@field:NotBlank val email: String, val name: String? = null, val role: Role = Role.USER)
data class MemberUpdate(val role: Role, val active: Boolean = true)
data class HolderRequest(@field:NotBlank val name: String, val userId: Long? = null)

@RestController
@RequestMapping("/api/v1/me")
class MeController(
    private val current: CurrentUserProvider,
    private val users: UserRepository,
    private val permissions: PermissionService,
    private val params: ServerParameters,
) {
    @GetMapping
    fun me(): MeResponse {
        val cu = current.get()
        val u = users.findById(cu.userId) ?: throw com.openfinance360.common.NotFoundException("User")
        return MeResponse(
            u.userId, u.email, u.name, u.locale, u.theme, cu.serverAdmin,
            users.memberships(u.userId).filter { it.active }, params.list("i18n.languages").ifEmpty { listOf("en") },
        )
    }

    @PutMapping
    fun update(@Valid @RequestBody body: ProfileUpdate): MeResponse {
        val cu = current.get()
        users.updateProfile(cu.userId, body.name, body.locale?.takeIf { it.isNotBlank() }, body.theme, cu.email)
        return me()
    }

    /** Effective permissions in the current workspace, so the UI can hide or disable actions. */
    @GetMapping("/permissions")
    fun permissions(ws: Ws) = Permissions(ws.workspaceId, ws.role, ws.isAdmin, ws.isAdmin, permissions.accessByAccount(ws))
}

@RestController
@RequestMapping("/api/v1/workspace")
class WorkspaceController(private val workspaces: WorkspaceService, private val members: MemberService) {
    @GetMapping
    fun get(ws: Ws) = workspaces.get(ws.workspaceId)

    @PutMapping
    fun update(ws: Ws, @RequestBody body: WorkspaceSettings): Workspace {
        ws.requireAdmin()
        return workspaces.update(ws.workspaceId, body, ws.actor)
    }

    @GetMapping("/members")
    fun members(ws: Ws) = members.list(ws.workspaceId)

    @PostMapping("/members")
    @ResponseStatus(HttpStatus.CREATED)
    fun addMember(ws: Ws, @Valid @RequestBody body: MemberRequest): Member {
        ws.requireAdmin()
        return members.add(ws.workspaceId, body.email, body.name, body.role, ws.actor)
    }

    @PutMapping("/members/{userId}")
    fun updateMember(ws: Ws, @PathVariable userId: Long, @RequestBody body: MemberUpdate): Member {
        ws.requireAdmin()
        return members.update(ws.workspaceId, userId, body.role, body.active, ws.actor)
    }

    @GetMapping("/holders")
    fun holders(ws: Ws) = members.holders(ws.workspaceId)

    @PostMapping("/holders")
    @ResponseStatus(HttpStatus.CREATED)
    fun createHolder(ws: Ws, @Valid @RequestBody body: HolderRequest): Holder {
        ws.requireAdmin()
        return members.createHolder(ws.workspaceId, body.name, body.userId, ws.actor)
    }

    @PutMapping("/holders/{id}")
    fun updateHolder(ws: Ws, @PathVariable id: Long, @Valid @RequestBody body: HolderRequest): Holder {
        ws.requireAdmin()
        return members.updateHolder(ws.workspaceId, id, body.name, body.userId, ws.actor)
    }

    @DeleteMapping("/holders/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteHolder(ws: Ws, @PathVariable id: Long) {
        ws.requireAdmin()
        members.deleteHolder(ws.workspaceId, id)
    }
}
