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

import com.webvideoplayer.player.db.WriteTurns;
import java.io.IOException;
import java.util.regex.Pattern;
import java.net.URI;
import java.nio.charset.StandardCharsets;

/**
 * Works out who is asking, for the length of one request. It refuses nothing on grounds of who
 * that is: {@link AccessInterceptor} does that, from the handler Spring chose, so no unusual
 * spelling of an address can get past it. Runs after the LAN device gate.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class SessionFilter extends OncePerRequestFilter {

    public static final String COOKIE = "CINEBOX_SESSION";

    /** Adding or removing a collection, but not the long jobs under it. */
    private static final Pattern COLLECTION = Pattern.compile("/api/v1/collections(/[0-9a-fA-F-]{36})?");

    /** Saving, renaming or removing a bookmark. */
    private static final Pattern BOOKMARK =
            Pattern.compile("/api/v1/(media-items/[^/]+/bookmarks|bookmarks/[^/]+)");

    private final AuthService auth;
    private final WriteTurns turns;

    public SessionFilter(AuthService auth, WriteTurns turns) {
        this.auth = auth;
        this.turns = turns;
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
                locked = turns.tryTake();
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
                turns.release();
            }
        }
    }

    /**
     * Short database writes. Requests that can run long (imports, uploads, the assistant) stay
     * out, or everyone else would wait for them.
     */
    private static boolean isSmallWrite(String uri) {
        return uri.startsWith("/api/v1/playback") || uri.startsWith("/api/v1/favorites")
                || uri.startsWith("/api/v1/photos/favorites") || uri.startsWith("/api/v1/auth/")
                || uri.startsWith("/api/v1/users") || uri.startsWith("/api/v1/settings")
                || COLLECTION.matcher(uri).matches() || BOOKMARK.matcher(uri).matches();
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
