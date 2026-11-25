package com.ldpst.queueforge.account.controller;

import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import io.swagger.v3.oas.models.security.SecurityRequirement;

@Configuration
public class LogoutOpenApiConfig {
    @Bean
    OpenApiCustomizer logoutOperation() {
        return document -> document.path("/api/v1/auth/logout", new PathItem().post(new Operation()
                .summary("Log out")
                .description("Invalidates the cookie session. Send X-CSRF-TOKEN from /api/v1/auth/csrf.")
                .addSecurityItem(new SecurityRequirement().addList("sessionCookie"))
                .responses(new ApiResponses().addApiResponse("204",
                        new ApiResponse().description("Session invalidated")))));
    }
}
