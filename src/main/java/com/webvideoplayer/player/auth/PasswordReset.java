package com.webvideoplayer.player.auth;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Optional;

/**
 * The last resort for an administrator who has lost both the password and the recovery code:
 * create an empty file named {@value #FILE} beside the database and start CineBox again. It
 * writes a temporary password into that file. No web request reaches this.
 */
@Slf4j
@Component
public class PasswordReset {

    static final String FILE = "reset-admin-password.txt";
    private static final String ANSWERED = "CineBox temporary password";
    private static final String LETTERS = "abcdefghjkmnpqrstuvwxyz23456789";

    private final UserRepository users;
    private final UserSessionRepository sessions;
    private final Accounts accounts;
    private final Path request;
    private final SecureRandom random = new SecureRandom();

    public PasswordReset(UserRepository users, UserSessionRepository sessions, Accounts accounts,
                         @Value("${cinebox.database.path}") String database) {
        this.users = users;
        this.sessions = sessions;
        this.accounts = accounts;
        this.request = Path.of(database).toAbsolutePath().resolveSibling(FILE);
    }

    public record Temporary(String username, String password) {
    }

    /** Gives the first administrator a temporary password; empty before CineBox is set up. */
    public synchronized Optional<Temporary> resetAdmin() {
        return users.findById(CurrentUser.FIRST_ADMIN_ID).map(admin -> {
            StringBuilder password = new StringBuilder();
            for (int i = 0; i < 14; i++) {
                password.append(LETTERS.charAt(random.nextInt(LETTERS.length())));
            }
            admin.setPasswordHash(accounts.hash(password.toString()));
            admin.setMustChangePassword(true);
            admin.setEnabled(true);
            admin.setRole(Role.ADMIN.name());
            admin.clearRecovery();
            users.save(admin);
            sessions.deleteByUserId(admin.getId());
            return new Temporary(admin.getUsername(), password.toString());
        });
    }

    @EventListener(ApplicationReadyEvent.class)
    void resetIfAsked() {
        try {
            // A file that already holds an answer is left alone, so one request resets once.
            if (!Files.isRegularFile(request) || Files.size(request) > 4096
                    || new String(Files.readAllBytes(request), StandardCharsets.UTF_8).contains(ANSWERED)) {
                return;
            }
            Optional<Temporary> reset = resetAdmin();
            if (reset.isPresent()) {
                Files.writeString(request, ANSWERED + System.lineSeparator()
                        + "User name: " + reset.get().username() + System.lineSeparator()
                        + "Password:  " + reset.get().password() + System.lineSeparator()
                        + "Sign in, choose your own password, then delete this file." + System.lineSeparator());
                log.warn("The administrator password was reset because {} was there", request);
            }
        } catch (IOException ex) {
            log.error("Could not use {}", request, ex);
        }
    }
}
