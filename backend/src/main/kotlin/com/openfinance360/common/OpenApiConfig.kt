package com.openfinance360.common

import io.swagger.v3.oas.models.Components
import io.swagger.v3.oas.models.OpenAPI
import io.swagger.v3.oas.models.info.Info
import io.swagger.v3.oas.models.parameters.HeaderParameter
import io.swagger.v3.oas.models.security.SecurityRequirement
import io.swagger.v3.oas.models.security.SecurityScheme
import com.openfinance360.security.CurrentUser
import com.openfinance360.security.Ws
import org.springdoc.core.customizers.OpenApiCustomizer
import org.springdoc.core.utils.SpringDocUtils
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile

/**
 * Swagger UI for the "debug" profile only. Paste an access token (POST /api/v1/auth/token, or the
 * browser's network tab) in "Authorize", and the workspace id in each call's X-Workspace-Id header.
 */
@Configuration
@Profile("debug")
class OpenApiConfig {
    init {
        // Resolved from the token and the X-Workspace-Id header, not request parameters.
        SpringDocUtils.getConfig().addRequestWrapperToIgnore(Ws::class.java, CurrentUser::class.java)
    }

    @Bean
    fun openApi(): OpenAPI = OpenAPI()
        .info(Info().title("OpenFinance360 API").version("0.0.1"))
        .components(Components().addSecuritySchemes("bearer", SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")))
        .addSecurityItem(SecurityRequirement().addList("bearer"))

    @Bean
    fun workspaceHeader() = OpenApiCustomizer { api ->
        api.paths.orEmpty().filterKeys { !it.startsWith("/api/v1/auth") && it != "/api/v1/me" }.values
            .flatMap { it.readOperations() }
            .forEach { op ->
                if (op.parameters.orEmpty().none { it.name == "X-Workspace-Id" }) {
                    op.addParametersItem(HeaderParameter().name("X-Workspace-Id").required(false).description("Workspace id (from GET /api/v1/me)").schema(io.swagger.v3.oas.models.media.IntegerSchema()))
                }
            }
    }
}
