package com.webvideoplayer.player.auth;

import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.regex.Pattern;

/** The rules for user names and passwords, and password hashing. */
@Component
public class Accounts {

    static final int MIN_PASSWORD = 10;
    /** BCrypt reads no further than this, so anything longer is refused rather than cut. */
    static final int MAX_PASSWORD_BYTES = 72;

    /** No look-alikes (0 and O, 1, I and L), as the code is copied by hand. */
    private static final String CODE_LETTERS = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";

    private final SecureRandom random = new SecureRandom();

    private static final Pattern USERNAME = Pattern.compile("[a-z0-9._-]{3,32}");

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    private final String unknownUserHash = encoder.encode("no such user");

    public String username(String entered) {
        String name = entered == null ? "" : entered.trim().toLowerCase(Locale.ROOT);
        if (!USERNAME.matcher(name).matches()) {
            throw bad("A user name is 3 to 32 letters, numbers, dots, dashes or underscores.");
        }
        return name;
    }

    public String displayName(String entered, String fallback) {
        String name = entered == null || entered.isBlank() ? fallback : entered.trim();
        if (name.length() > 64) {
            throw bad("A display name is at most 64 characters.");
        }
        return name;
    }

    /** Trimmed; null when nothing is left. */
    public String bio(String entered) {
        String text = entered == null ? "" : entered.replace("\r\n", "\n").strip();
        // The length limit stops one endless "word" getting through.
        if (text.length() > 600 || text.split("\\s+").length > 60) {
            throw bad("A bio is at most 60 words.");
        }
        return text.isEmpty() ? null : text;
    }

    public String hash(String password) {
        if (password == null || password.length() < MIN_PASSWORD) {
            throw bad("A password needs at least " + MIN_PASSWORD + " characters.");
        }
        if (password.getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES) {
            throw bad("That password is too long.");
        }
        return encoder.encode(password);
    }

    /** {@code user} may be null; the work done, and so the time taken, is the same. */
    public boolean matches(String password, User user) {
        String entered = password == null || password.getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES
                ? "" : password;
        boolean matches = encoder.matches(entered, user == null ? unknownUserHash : user.getPasswordHash());
        return user != null && matches;
    }

    /** Twenty characters in four groups, about 99 bits. */
    public String newRecoveryCode() {
        StringBuilder code = new StringBuilder();
        for (int i = 0; i < 20; i++) {
            if (i > 0 && i % 5 == 0) {
                code.append('-');
            }
            code.append(CODE_LETTERS.charAt(random.nextInt(CODE_LETTERS.length())));
        }
        return code.toString();
    }

    public String hashCode(String code) {
        return encoder.encode(plain(code));
    }

    /** Spaces, dashes and small letters do not matter. {@code user} may be null. */
    public boolean matchesCode(String code, User user) {
        String stored = user == null ? null : user.getRecoveryHash();
        String entered = plain(code);
        boolean matches = encoder.matches(entered.length() > 40 ? "" : entered,
                stored == null ? unknownUserHash : stored);
        return stored != null && matches;
    }

    private static String plain(String code) {
        return code == null ? "" : code.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
    }

    static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
