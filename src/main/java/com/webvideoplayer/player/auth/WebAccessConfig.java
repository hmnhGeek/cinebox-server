package com.webvideoplayer.player.auth;

import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebAccessConfig implements WebMvcConfigurer {

    private final CurrentUser currentUser;
    private final AccessGuard guard;

    public WebAccessConfig(CurrentUser currentUser, @Lazy AccessGuard guard) {
        this.currentUser = currentUser;
        this.guard = guard;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new AccessInterceptor(currentUser, guard));
    }
}
