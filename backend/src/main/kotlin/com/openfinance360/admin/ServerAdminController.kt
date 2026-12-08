package com.openfinance360.admin

import com.openfinance360.security.CurrentUserProvider
import com.openfinance360.security.PermissionService
import com.openfinance360.workspace.MemberService
import com.openfinance360.workspace.Role
import com.openfinance360.workspace.Workspace
import com.openfinance360.workspace.WorkspaceService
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

data class CreateWorkspaceRequest(
    @field:NotBlank val name: String, @field:NotBlank val adminEmail: String,
    val currency: String = "EUR", val locale: String = "en",
)
data class AdminRequest(@field:NotBlank val email: String)

/** Server administrator: workspaces and server-level parameters only (no access to workspace data). */
@RestController
@RequestMapping("/api/v1/admin/server")
class ServerAdminController(
    private val current: CurrentUserProvider,
    private val permissions: PermissionService,
    private val workspaces: WorkspaceService,
    private val members: MemberService,
    private val params: ServerParameters,
    private val crypto: com.openfinance360.common.Crypto,
) {
    private fun check() = permissions.requireServerAdmin(current.get())

    @GetMapping("/workspaces")
    fun list(): List<Workspace> { check(); return workspaces.all() }

    @PostMapping("/workspaces")
    @ResponseStatus(HttpStatus.CREATED)
    fun create(@Valid @RequestBody body: CreateWorkspaceRequest): Workspace {
        check()
        val actor = current.get().email
        val ws = workspaces.create(body.name, null, actor, body.currency, body.locale)
        members.add(ws.workspaceId, body.adminEmail, null, Role.ADMIN, actor)
        return ws
    }

    @PostMapping("/workspaces/{id}/admins")
    fun addAdmin(@PathVariable id: Long, @Valid @RequestBody body: AdminRequest) {
        check()
        workspaces.get(id)
        members.add(id, body.email, null, Role.ADMIN, current.get().email)
    }

    @DeleteMapping("/workspaces/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(@PathVariable id: Long) { check(); workspaces.delete(id) }

    @GetMapping("/parameters")
    fun parameters(): Map<String, String?> {
        check()
        val all = params.all()
        return ServerParameters.KNOWN.associateWith { k -> if (k in ServerParameters.SECRET) all[k]?.let { "********" } else all[k] }
    }

    @PutMapping("/parameters")
    fun update(@RequestBody body: Map<String, String?>): Map<String, String?> {
        check()
        val actor = current.get().email
        body.filterKeys { it in ServerParameters.KNOWN }.forEach { (k, v) ->
            if (k in ServerParameters.SECRET && v == "********") return@forEach
            params.set(k, if (k in ServerParameters.SECRET && !v.isNullOrBlank()) crypto.encrypt(v) else v, actor)
        }
        return parameters()
    }
}
