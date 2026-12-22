package com.webvideoplayer.player.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Describes the CineBox API in the generated OpenAPI document. The document and the interactive
 * page are switched on with CINEBOX_API_DOCS=true; see application.properties.
 */
@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI cineBoxOpenApi() {
        return new OpenAPI().info(new Info()
                .title("CineBox Server API")
                .description("""
                        REST API of the CineBox personal movie library.

                        Every request needs a signed-in account, and this page needs an administrator: \
                        sign in to CineBox first. Requests made here act on the real library, including \
                        deletes.""")
                .license(new License().name("MIT").url("https://opensource.org/licenses/MIT")));
    }
}
