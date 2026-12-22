package com.webvideoplayer.player.auth;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Works out who is asking, for the length of one request. It refuses nothing on grounds of who
 * that is: {@link AccessInterceptor} does that, from the handler Spring chose, so no unusual
 * spelling of an address can get past it. Runs after the LAN device gate.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class SessionFilter extends OncePerRequestFilter {

    public static final String COOKIE = "CINEBOX_SESSION";

    private final AuthService auth;
    /** SQLite takes one writer; the frequent small writes of several people take turns. */
    private final ReentrantLock smallWrites = new ReentrantLock(true);

    public SessionFilter(AuthService auth) {
        this.auth = auth;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain chain) throws IOException, ServletException {
        if (changes(request) && !fromOwnPage(request)) {
            refuse(response, HttpServletResponse.SC_FORBIDDEN, "This request did not come from CineBox.");
            return;
        }
        boolean locked = false;
        try {
            if (changes(request) && isSmallWrite(request.getRequestURI())) {
                locked = lock();
            }
            Viewer viewer = auth.viewer(token(request));
            if (viewer != null) {
                CurrentUser.set(viewer);
            } else if (isUpload(request)) {
                // Spring would read the whole file before anything asked who is sending it.
                refuse(response, HttpServletResponse.SC_UNAUTHORIZED, "Sign in to continue.");
                return;
            }
            // A browser must ask again each time, so nothing is shown from its cache after sign-out.
            // A controller that sets its own caching replaces this.
            response.setHeader("Cache-Control", "private, no-cache");
            chain.doFilter(request, response);
        } finally {
            CurrentUser.clear();
            if (locked) {
                smallWrites.unlock();
            }
        }
    }

    private boolean lock() {
        try {
            return smallWrites.tryLock(5, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static boolean isSmallWrite(String uri) {
        return uri.startsWith("/api/v1/playback") || uri.startsWith("/api/v1/favorites")
                || uri.startsWith("/api/v1/photos/favorites");
    }

    private static boolean changes(HttpServletRequest request) {
        String method = request.getMethod();
        return !("GET".equals(method) || "HEAD".equals(method) || "OPTIONS".equals(method));
    }

    private static boolean isUpload(HttpServletRequest request) {
        String type = request.getContentType();
        return type != null && type.regionMatches(true, 0, "multipart/", 0, "multipart/".length());
    }

    /** Refuses a change asked for by a page that did not come from this CineBox. */
    private static boolean fromOwnPage(HttpServletRequest request) {
        String origin = request.getHeader("Origin");
        if (origin == null) {
            return true;
        }
        try {
            String authority = URI.create(origin).getAuthority();
            return authority != null && authority.equalsIgnoreCase(request.getHeader("Host"));
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private static void refuse(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.getOutputStream().write(
                ("{\"message\":\"" + message + "\"}").getBytes(StandardCharsets.UTF_8));
    }

    static String token(HttpServletRequest request) {
        if (request.getCookies() != null) {
            for (Cookie cookie : request.getCookies()) {
                if (COOKIE.equals(cookie.getName())) {
                    return cookie.getValue();
                }
            }
        }
        return null;
    }
}
