package com.webvideoplayer.player.lan;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** The one call an unverified device may make. */
@RestController
public class DeviceVerificationController {

    static final String PATH = "/api/v1/device/verify";

    public record VerifyRequest(String code) {
    }

    private final DeviceAccess access;

    public DeviceVerificationController(DeviceAccess access) {
        this.access = access;
    }

    @PostMapping(path = PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, String>> verify(
            @RequestBody VerifyRequest body, HttpServletRequest request) {
        DeviceAccess.Verification result = access.verify(
                body.code(), request.getRemoteAddr(), request.getHeader(HttpHeaders.USER_AGENT));
        return switch (result.outcome()) {
            case VERIFIED -> ResponseEntity.ok()
                    // Not "Secure": CineBox is plain HTTP on the home network.
                    .header(HttpHeaders.SET_COOKIE, ResponseCookie
                            .from(DeviceGateFilter.COOKIE, result.token())
                            .httpOnly(true).sameSite("Lax").path("/")
                            .maxAge(DeviceAccess.DEVICE_LIFETIME).build().toString())
                    .body(Map.of("message", "This device is verified."));
            case WRONG_CODE -> ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message",
                    "That code is wrong or has expired. Check the code on the computer."));
            case TOO_MANY_ATTEMPTS -> ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(Map.of("message",
                    "Too many wrong codes. Wait 10 minutes, then try again."));
        };
    }
}
