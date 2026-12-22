package com.webvideoplayer.player.auth;

import com.webvideoplayer.player.entities.PlaybackProgress;
import com.webvideoplayer.player.entities.WatchProgress;
import com.webvideoplayer.player.repositories.PlaybackProgressRepository;
import com.webvideoplayer.player.repositories.WatchProgressRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Set;

/** First-time setup, signing in and out, and finding the person behind a session. */
@Service
@RequiredArgsConstructor
public class AuthService {

    public static final Duration REMEMBERED = Duration.ofDays(30);
    public static final Duration NOT_REMEMBERED = Duration.ofHours(12);

    private final UserRepository users;
    private final UserSessionRepository sessions;
    private final CollectionGrantRepository grants;
    private final PlaybackProgressRepository oldProgress;
    private final WatchProgressRepository progress;
    private final Accounts accounts;
    private final LoginThrottle throttle;
    private final TransactionTemplate transaction;

    private final SecureRandom random = new SecureRandom();

    public record SignIn(User user, String token, boolean remembered) {
    }

    public boolean setupNeeded() {
        return users.count() == 0;
    }

    /**
     * Creates the first administrator. Resume positions saved before there were accounts become
     * theirs; favourites already are, because they were stored under the same id.
     */
    public synchronized SignIn setUp(String username, String displayName, String password) {
        if (!setupNeeded()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "CineBox is already set up.");
        }
        String name = accounts.username(username);
        User admin = new User();
        admin.setId(CurrentUser.FIRST_ADMIN_ID);
        admin.setUsername(name);
        admin.setDisplayName(accounts.displayName(displayName, name));
        admin.setPasswordHash(accounts.hash(password));
        admin.setRole(Role.ADMIN.name());
        admin.setCreatedAt(Instant.now());
        admin.setLastLoginAt(Instant.now());

        transaction.executeWithoutResult(status -> {
            oldProgress.findAll().forEach(this::carryOver);
            users.save(admin);
        });
        return new SignIn(admin, newSession(admin.getId(), true), true);
    }

    private void carryOver(PlaybackProgress old) {
        WatchProgress copy = new WatchProgress();
        copy.setOwnerId(CurrentUser.FIRST_ADMIN_ID);
        copy.setMediaItem(old.getMediaItem());
        copy.setPositionSeconds(old.getPositionSeconds());
        copy.setDurationSeconds(old.getDurationSeconds());
        copy.setProgressPercent(old.getProgressPercent());
        copy.setCompleted(old.isCompleted());
        copy.setLastPlayedAt(old.getLastPlayedAt());
        copy.setCreatedAt(old.getCreatedAt());
        copy.setUpdatedAt(old.getUpdatedAt());
        progress.save(copy);
    }

    public SignIn signIn(String username, String password, boolean remember, String address) {
        String name = username == null ? "" : username.trim().toLowerCase(java.util.Locale.ROOT);
        countTry(name, address);
        User user = users.findByUsername(name).orElse(null);
        if (!accounts.matches(password, user) || !user.isEnabled()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Wrong user name or password.");
        }
        throttle.succeeded(name, address);
        user.setLastLoginAt(Instant.now());
        users.save(user);
        sessions.deleteByExpiresAtBefore(Instant.now());
        return new SignIn(user, newSession(user.getId(), remember), remember);
    }

    public void signOut(String token) {
        if (token != null) {
            String hash = hash(token);
            if (sessions.existsById(hash)) {
                sessions.deleteById(hash);
            }
        }
    }

    /** The person this token belongs to, or null when it is unknown, expired or disabled. */
    public Viewer viewer(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        UserSession session = sessions.findById(hash(token)).orElse(null);
        if (session == null || !Instant.now().isBefore(session.getExpiresAt())) {
            return null;
        }
        User user = users.findById(session.getUserId()).orElse(null);
        if (user == null || !user.isEnabled()) {
            return null;
        }
        Set<String> movies = new HashSet<>();
        Set<String> photos = new HashSet<>();
        if (user.roleValue() == Role.MEMBER) {
            for (CollectionGrant grant : grants.findByUserId(user.getId())) {
                (CollectionGrant.PHOTO.equals(grant.getKind()) ? photos : movies).add(grant.getCollectionId());
            }
        }
        return new Viewer(user.getId(), user.getUsername(), user.getDisplayName(), user.roleValue(),
                user.isMustChangePassword(), Set.copyOf(movies), Set.copyOf(photos));
    }

    /** Signs every other browser of this account out, and gives this one a new session. */
    public SignIn changePassword(String userId, String current, String next, String token, String address) {
        User user = users.findById(userId).orElseThrow();
        countTry(user.getUsername(), address);
        if (!accounts.matches(current, user)) {
            throw Accounts.bad("The current password is wrong.");
        }
        throttle.succeeded(user.getUsername(), address);
        if (next != null && next.equals(current)) {
            throw Accounts.bad("Choose a password different from the current one.");
        }
        user.setPasswordHash(accounts.hash(next));
        user.setMustChangePassword(false);
        users.save(user);
        boolean remember = token != null && sessions.findById(hash(token))
                .map(session -> Boolean.TRUE.equals(session.getRemembered()))
                .orElse(false);
        sessions.deleteByUserId(userId);
        return new SignIn(user, newSession(userId, remember), remember);
    }

    public String bio(String userId) {
        return users.findById(userId).map(User::getBio).orElse(null);
    }

    public void changeBio(String userId, String entered) {
        User user = users.findById(userId).orElseThrow();
        user.setBio(accounts.bio(entered));
        users.save(user);
    }

    /** An administrator who has not yet written down a recovery code. */
    public boolean needsRecoveryCode(String userId) {
        return users.findById(userId)
                .map(user -> user.roleValue() == Role.ADMIN && !user.isMustChangePassword()
                        && !Boolean.TRUE.equals(user.getRecoverySaved()))
                .orElse(false);
    }

    /**
     * A new code, replacing any earlier one. The password is asked for again once a code has been
     * saved, so someone at an unlocked browser cannot swap it for their own.
     */
    public String newRecoveryCode(String userId, String password, String address) {
        User user = users.findById(userId).orElseThrow();
        if (Boolean.TRUE.equals(user.getRecoverySaved())) {
            countTry(user.getUsername(), address);
            if (!accounts.matches(password, user)) {
                throw Accounts.bad("The current password is wrong.");
            }
            throttle.succeeded(user.getUsername(), address);
        }
        String code = accounts.newRecoveryCode();
        user.setRecoveryHash(accounts.hashCode(code));
        user.setRecoverySaved(false);
        users.save(user);
        return code;
    }

    public void recoveryCodeSaved(String userId) {
        User user = users.findById(userId).orElseThrow();
        if (user.getRecoveryHash() != null) {
            user.setRecoverySaved(true);
            users.save(user);
        }
    }

    /** A forgotten password, replaced with the help of the recovery code. The code works once. */
    public SignIn recover(String username, String code, String password, String address) {
        String name = username == null ? "" : username.trim().toLowerCase(java.util.Locale.ROOT);
        countTry("recovery:" + name, address);
        User user = users.findByUsername(name).orElse(null);
        if (!accounts.matchesCode(code, user) || user.roleValue() != Role.ADMIN || !user.isEnabled()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Wrong user name or recovery code.");
        }
        throttle.succeeded("recovery:" + name, address);
        user.setPasswordHash(accounts.hash(password));
        user.setMustChangePassword(false);
        user.clearRecovery();
        users.save(user);
        sessions.deleteByUserId(user.getId());
        throttle.succeeded(name, address);
        return new SignIn(user, newSession(user.getId(), false), false);
    }

    private void countTry(String username, String address) {
        if (!throttle.tryNow(username, address)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "Too many wrong passwords. Wait 10 minutes, then try again.");
        }
    }

    private String newSession(String userId, boolean remember) {
        Duration lifetime = remember ? REMEMBERED : NOT_REMEMBERED;
        byte[] raw = new byte[32];
        random.nextBytes(raw);
        String token = HexFormat.of().formatHex(raw);
        sessions.save(new UserSession(hash(token), userId, Instant.now().plus(lifetime), remember));
        return token;
    }

    private static String hash(String token) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
