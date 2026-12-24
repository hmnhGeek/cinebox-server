package com.webvideoplayer.player.controllers;

import com.webvideoplayer.player.auth.AuthService;
import com.webvideoplayer.player.auth.CurrentUser;
import com.webvideoplayer.player.auth.Viewer;
import com.webvideoplayer.player.backup.BackupException;
import com.webvideoplayer.player.backup.BackupService;
import com.webvideoplayer.player.backup.Restarter;
import com.webvideoplayer.player.utils.LocalRequest;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.InputStreamResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Backup and restore. A backup holds the keys and the whole library record, so every call is
 * answered only on the computer CineBox runs on.
 */
@RestController
@RequestMapping("/api/v1/backup")
@RequiredArgsConstructor
public class BackupController {

    private final BackupService backups;
    private final Restarter restarter;
    private final CurrentUser currentUser;
    private final AuthService auth;

    private final Map<String, BackupService.Made> waiting = new ConcurrentHashMap<>();

    /** Leaving the password out must be asked for by name, never by an empty box. */
    public record PasswordBody(String password, Boolean unprotected) {
    }

    public record Ready(String token, String fileName, long size) {
    }

    @GetMapping("/status")
    public BackupService.Status status(HttpServletRequest request) throws IOException {
        requireHere(request);
        return backups.status();
    }

    @PostMapping
    public Ready create(@RequestBody PasswordBody body, HttpServletRequest request) throws IOException {
        requireHere(request);
        try {
            boolean unprotected = Boolean.TRUE.equals(body.unprotected());
            if (!unprotected && body.password() == null) {
                throw new BackupException("Enter a backup password.");
            }
            BackupService.Made made = backups.create(unprotected ? null : body.password());
            String token = UUID.randomUUID().toString();
            waiting.clear();
            waiting.put(token, made);
            return new Ready(token, made.fileName(), Files.size(made.file()));
        } catch (BackupException ex) {
            throw refused(ex);
        }
    }

    /* Once only: the file is removed as soon as it has been sent. */
    @GetMapping("/download/{token}")
    public ResponseEntity<Resource> download(@PathVariable String token, HttpServletRequest request)
            throws IOException {
        requireHere(request);
        BackupService.Made made = waiting.remove(token);
        if (made == null || !Files.isRegularFile(made.file())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Make the backup again.");
        }
        long size = Files.size(made.file());
        Resource file = new InputStreamResource(
                Files.newInputStream(made.file(), StandardOpenOption.DELETE_ON_CLOSE));
        backups.downloaded();
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .contentLength(size)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(made.fileName()).build().toString())
                .body(file);
    }

    /* The restore calls are also open before the first account exists: see requireRestore. */
    @GetMapping("/restore")
    public BackupService.Status restoreState(HttpServletRequest request) throws IOException {
        requireRestore(request);
        return backups.status();
    }

    /* The file is the request body; the password travels in a header, as Base64 of its UTF-8. */
    @PostMapping("/restore")
    public BackupService.Summary prepare(
            @RequestHeader(value = "X-Backup-Password", required = false) String password,
            HttpServletRequest request
    ) throws IOException {
        requireRestore(request);
        try {
            return backups.prepare(request.getInputStream(), password == null ? null
                    : new String(Base64.getDecoder().decode(password), StandardCharsets.UTF_8));
        } catch (BackupException ex) {
            throw refused(ex);
        } catch (IllegalArgumentException | java.util.zip.ZipException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "This backup file is damaged.");
        } catch (IOException ex) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "The backup could not be read. Check the free space on this computer.", ex);
        }
    }

    @PostMapping("/restore/confirm")
    public void confirm(HttpServletRequest request) throws IOException {
        requireRestore(request);
        try {
            backups.confirm();
        } catch (BackupException ex) {
            throw refused(ex);
        }
    }

    /* Only with a confirmed restore waiting, so this cannot be used to restart at will. */
    @PostMapping("/restore/restart")
    public void restart(HttpServletRequest request) throws IOException {
        requireRestore(request);
        if (!backups.status().restorePending()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "There is no restore waiting.");
        }
        restarter.restart();
    }

    @DeleteMapping("/restore")
    public void cancel(HttpServletRequest request) throws IOException {
        requireRestore(request);
        backups.cancel();
    }

    private static ResponseStatusException refused(BackupException ex) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
    }

    private void requireHere(HttpServletRequest request) {
        if (!LocalRequest.fromThisComputer(request)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Back up and restore on the computer CineBox runs on.");
        }
    }

    /* A new installation has nobody to sign in; after that only an administrator may restore. */
    private void requireRestore(HttpServletRequest request) {
        requireHere(request);
        if (auth.setupNeeded()) {
            return;
        }
        boolean admin = currentUser.find()
                .filter(viewer -> viewer.isAdmin() && !viewer.mustChangePassword())
                .isPresent();
        if (!admin) {
            throw new ResponseStatusException(currentUser.find().isPresent()
                    ? HttpStatus.FORBIDDEN : HttpStatus.UNAUTHORIZED, "Only an administrator can restore.");
        }
    }
}
