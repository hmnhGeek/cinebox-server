package com.webvideoplayer.player.auth;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.util.Optional;

/**
 * The way back in for a locked-out administrator. Only something on the computer can use it: the
 * tray menu, or a start-up setting for a backend run from source. No web request reaches it.
 */
@Slf4j
@Component
public class PasswordReset {

    private static final String LETTERS = "abcdefghjkmnpqrstuvwxyz23456789";

    private final UserRepository users;
    private final UserSessionRepository sessions;
    private final Accounts accounts;
    private final boolean atStartUp;
    private final SecureRandom random = new SecureRandom();

    public PasswordReset(UserRepository users, UserSessionRepository sessions, Accounts accounts,
                         @Value("${cinebox.reset-admin-password:false}") boolean atStartUp) {
        this.users = users;
        this.sessions = sessions;
        this.accounts = accounts;
        this.atStartUp = atStartUp;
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
            users.save(admin);
            sessions.deleteByUserId(admin.getId());
            return new Temporary(admin.getUsername(), password.toString());
        });
    }

    @EventListener(ApplicationReadyEvent.class)
    void resetIfAsked() {
        if (atStartUp) {
            resetAdmin().ifPresent(temporary -> System.out.println("CineBox: temporary password for '"
                    + temporary.username() + "' is " + temporary.password()
                    + " (remove cinebox.reset-admin-password now)"));
        }
    }
}
