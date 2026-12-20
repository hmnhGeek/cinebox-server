package com.webvideoplayer.player.lan;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;

/**
 * Stands in front of every request. The computer CineBox runs on is always let through. Any other
 * device gets nothing but the code page until it has been verified, whatever address it asks for,
 * so a new endpoint is covered without being listed here.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class DeviceGateFilter implements Filter {

    static final String COOKIE = "CINEBOX_DEVICE";
    private static final int MAX_VERIFY_BODY = 200;

    private final DeviceAccess access;
    private final byte[] page;

    public DeviceGateFilter(DeviceAccess access) throws IOException {
        this.access = access;
        this.page = new ClassPathResource("lan/verify.html").getContentAsByteArray();
    }

    @Override
    public void doFilter(ServletRequest servletRequest, ServletResponse servletResponse, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest request = (HttpServletRequest) servletRequest;
        HttpServletResponse response = (HttpServletResponse) servletResponse;

        if (isThisComputer(request.getRemoteAddr())) {
            chain.doFilter(request, response);
            return;
        }
        DeviceAccess.Device device = access.find(token(request), request.getRemoteAddr());
        if (device != null) {
            DeviceResponse guarded = new DeviceResponse(response, device);
            chain.doFilter(request, guarded);
            guarded.closeIfCutOff();
            return;
        }

        response.setHeader("Cache-Control", "no-store");
        if (!access.isOpen()) {
            sendMessage(response, HttpServletResponse.SC_FORBIDDEN, "LAN mode is off.");
        } else if (isVerifyCall(request)) {
            chain.doFilter(request, response);
        } else if (wantsPage(request)) {
            // The page is fixed text, so its own inline style and script are the only ones possible.
            response.setHeader("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; "
                    + "script-src 'unsafe-inline'; connect-src 'self'; base-uri 'none'; "
                    + "form-action 'none'; frame-ancestors 'none'");
            send(response, HttpServletResponse.SC_UNAUTHORIZED, "text/html", page);
        } else {
            sendMessage(response, HttpServletResponse.SC_UNAUTHORIZED, "This device has not been verified.");
        }
    }

    private static boolean isThisComputer(String address) {
        try {
            return InetAddress.getByName(address).isLoopbackAddress();
        } catch (UnknownHostException ex) {
            return false;
        }
    }

    /** Exact match on the raw path; the size limit keeps unverified devices from sending large bodies. */
    private static boolean isVerifyCall(HttpServletRequest request) {
        return "POST".equals(request.getMethod())
                && DeviceVerificationController.PATH.equals(request.getRequestURI())
                && request.getContentLengthLong() > 0
                && request.getContentLengthLong() <= MAX_VERIFY_BODY;
    }

    private static boolean wantsPage(HttpServletRequest request) {
        String accept = request.getHeader("Accept");
        return "GET".equals(request.getMethod()) && accept != null && accept.contains("text/html");
    }

    private static String token(HttpServletRequest request) {
        if (request.getCookies() != null) {
            for (Cookie cookie : request.getCookies()) {
                if (COOKIE.equals(cookie.getName())) {
                    return cookie.getValue();
                }
            }
        }
        return null;
    }

    private static void sendMessage(HttpServletResponse response, int status, String message)
            throws IOException {
        send(response, status, "application/json",
                ("{\"message\":\"" + message + "\"}").getBytes(StandardCharsets.UTF_8));
    }

    private static void send(HttpServletResponse response, int status, String type, byte[] body)
            throws IOException {
        response.setStatus(status);
        response.setContentType(type);
        response.setCharacterEncoding("UTF-8");
        response.setContentLength(body.length);
        response.getOutputStream().write(body);
    }
}
