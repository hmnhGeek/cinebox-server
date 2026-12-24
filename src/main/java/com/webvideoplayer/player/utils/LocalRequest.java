package com.webvideoplayer.player.utils;

import jakarta.servlet.http.HttpServletRequest;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Set;

/** Whether a request was made on the computer CineBox runs on. */
public final class LocalRequest {

    private static final Set<String> LOCAL_NAMES = Set.of("localhost", "127.0.0.1", "[::1]", "::1");

    private LocalRequest() {
    }

    /** The connection and the name it was reached by must both be this computer's own. */
    public static boolean fromThisComputer(HttpServletRequest request) {
        try {
            if (!InetAddress.getByName(request.getRemoteAddr()).isLoopbackAddress()
                    || !LOCAL_NAMES.contains(request.getServerName())) {
                return false;
            }
            String origin = request.getHeader("Origin");
            if (origin == null) {
                return true;
            }
            String host = URI.create(origin).getHost();
            return host != null && LOCAL_NAMES.contains(host);
        } catch (UnknownHostException | IllegalArgumentException ex) {
            return false;
        }
    }
}
