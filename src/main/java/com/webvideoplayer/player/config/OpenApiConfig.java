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

                        The server has no sign-in. Requests made from this page act on the real library, \
                        including deletes, so use it only on a network you trust.""")
                .license(new License().name("MIT").url("https://opensource.org/licenses/MIT")));
    }
}
