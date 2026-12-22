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

    public record SignIn(User user, String token) {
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
        return new SignIn(admin, newSession(admin.getId(), REMEMBERED));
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
        if (throttle.isBlocked(name, address)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "Too many wrong passwords. Wait 10 minutes, then try again.");
        }
        User user = users.findByUsername(name).orElse(null);
        if (!accounts.matches(password, user) || !user.isEnabled()) {
            throttle.failed(name, address);
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Wrong user name or password.");
        }
        throttle.succeeded(name, address);
        user.setLastLoginAt(Instant.now());
        users.save(user);
        sessions.deleteByExpiresAtBefore(Instant.now());
        return new SignIn(user, newSession(user.getId(), remember ? REMEMBERED : NOT_REMEMBERED));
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
    public SignIn changePassword(String userId, String current, String next) {
        User user = users.findById(userId).orElseThrow();
        if (!accounts.matches(current, user)) {
            throw Accounts.bad("The current password is wrong.");
        }
        if (next != null && next.equals(current)) {
            throw Accounts.bad("Choose a password different from the current one.");
        }
        user.setPasswordHash(accounts.hash(next));
        user.setMustChangePassword(false);
        users.save(user);
        sessions.deleteByUserId(userId);
        return new SignIn(user, newSession(userId, REMEMBERED));
    }

    private String newSession(String userId, Duration lifetime) {
        byte[] raw = new byte[32];
        random.nextBytes(raw);
        String token = HexFormat.of().formatHex(raw);
        sessions.save(new UserSession(hash(token), userId, Instant.now().plus(lifetime)));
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
