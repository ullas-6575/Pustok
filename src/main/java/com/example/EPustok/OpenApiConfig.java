package com.example.EPustok;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Declares the Bearer token in the API description, so Swagger UI offers "Authorize" and sends it with "Try it out".
 * A Bearer call to /api/** needs no CSRF token, which is what lets writes be tried. It changes no access rule.
 */
@Configuration
class OpenApiConfig {
    private static final String BEARER = "bearer";

    @Bean
    OpenAPI apiDescription() {
        return new OpenAPI()
                .components(new Components().addSecuritySchemes(BEARER, new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme(BEARER)
                        .bearerFormat("JWT")
                        .description("The accessToken returned by POST /api/auth/login.")))
                .addSecurityItem(new SecurityRequirement().addList(BEARER));
    }
}
