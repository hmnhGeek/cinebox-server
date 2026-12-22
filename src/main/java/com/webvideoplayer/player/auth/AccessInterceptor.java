package com.webvideoplayer.player.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.HttpStatus;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

import java.util.Map;

/** Applies {@link AccessRules} to whichever controller method is about to run. */
public class AccessInterceptor implements HandlerInterceptor {

    private static final AccessRules.Rule UNLISTED =
            new AccessRules.Rule(AccessRules.Level.ADMIN, java.util.List.of());

    private final CurrentUser currentUser;
    private final AccessGuard guard;

    public AccessInterceptor(CurrentUser currentUser, AccessGuard guard) {
        this.currentUser = currentUser;
        this.guard = guard;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        // Static files (the web page itself) and the error page hold nothing from the library.
        if (!(handler instanceof HandlerMethod method) || method.getBean() instanceof ErrorController) {
            return true;
        }
        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        AccessRules.Rule rule = AccessRules.find(request.getMethod(), String.valueOf(pattern));
        if (rule == null) {
            rule = UNLISTED;
        }
        if (rule.level() == AccessRules.Level.PUBLIC) {
            return true;
        }
        Viewer viewer = currentUser.find().orElseThrow(() ->
                new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sign in to continue."));
        if (rule.level() == AccessRules.Level.OWN_ACCOUNT) {
            return true;
        }
        if (viewer.mustChangePassword()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Choose your own password first.");
        }
        if (rule.level() == AccessRules.Level.ADMIN && !viewer.isAdmin()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only an administrator can do that.");
        }
        if (!viewer.isAdmin()) {
            Map<?, ?> path = (Map<?, ?>) request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
            for (AccessRules.Guard check : rule.guards()) {
                Object fromPath = path == null ? null : path.get(check.parameter());
                String value = fromPath != null ? fromPath.toString() : request.getParameter(check.parameter());
                guard.require(check.target(), value);
            }
        }
        return true;
    }
}
