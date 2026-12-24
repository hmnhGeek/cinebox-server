package com.webvideoplayer.player.auth;

import com.webvideoplayer.player.controllers.BackupController;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

/**
 * Says why a sign-in, account or backup request was refused. Only these controllers: their
 * messages are written to be shown to people.
 */
@RestControllerAdvice(assignableTypes = {AuthController.class, UserController.class, BackupController.class})
class AuthErrors {

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<Map<String, String>> explain(ResponseStatusException error) {
        String reason = error.getReason() == null ? "The request was refused." : error.getReason();
        return ResponseEntity.status(error.getStatusCode()).body(Map.of("message", reason));
    }
}
