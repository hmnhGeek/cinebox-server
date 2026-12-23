package com.webvideoplayer.player.auth;

import jakarta.servlet.http.HttpServletRequest;
import com.webvideoplayer.player.services.impl.UserAvatarStorage;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.http.MediaType;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.Set;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private static final Set<String> LOCAL_NAMES = Set.of("localhost", "127.0.0.1", "[::1]", "::1");

    private final AuthService auth;
    private final CurrentUser currentUser;
    private final UserAvatarStorage avatars;

    public AuthController(AuthService auth, CurrentUser currentUser, UserAvatarStorage avatars) {
        this.auth = auth;
        this.currentUser = currentUser;
        this.avatars = avatars;
    }

    public record Me(String id, String username, String displayName, Role role, boolean mustChangePassword,
                     String avatar, boolean recoveryCodeNeeded, String bio) {
    }

    /** {@code user} is null when nobody is signed in. */
    public record Status(boolean setupNeeded, boolean canSetUpHere, boolean thisComputer, Me user) {
    }

    public record SetupRequest(String username, String displayName, String password) {
    }

    public record AvatarAddress(String avatar) {
    }

    public record LoginRequest(String username, String password, Boolean remember) {
    }

    public record PasswordRequest(String currentPassword, String newPassword) {
    }

    public record RecoverRequest(String username, String code, String newPassword) {
    }

    public record CodeRequest(String currentPassword) {
    }

    public record RecoveryCode(String code) {
    }

    @GetMapping("/status")
    public Status status(HttpServletRequest request) {
        boolean setupNeeded = auth.setupNeeded();
        Me me = currentUser.find()
                .map(v -> new Me(v.userId(), v.username(), v.displayName(), v.role(), v.mustChangePassword(),
                        avatarUrl(v.userId()), auth.needsRecoveryCode(v.userId()), auth.bio(v.userId())))
                .orElse(null);
        boolean here = isThisComputer(request);
        return new Status(setupNeeded, setupNeeded && here, here, me);
    }

    @PostMapping("/setup")
    public ResponseEntity<Me> setUp(@RequestBody SetupRequest body, HttpServletRequest request) {
        if (!isThisComputer(request)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Finish setting up CineBox on the computer it runs on.");
        }
        return signedIn(auth.setUp(body.username(), body.displayName(), body.password()));
    }

    @PostMapping("/login")
    public ResponseEntity<Me> login(@RequestBody LoginRequest body, HttpServletRequest request) {
        boolean remember = Boolean.TRUE.equals(body.remember());
        return signedIn(auth.signIn(body.username(), body.password(), remember, request.getRemoteAddr()));
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest request) {
        auth.signOut(SessionFilter.token(request));
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, cookie("").maxAge(Duration.ZERO).build().toString())
                .build();
    }

    @PutMapping("/password")
    public ResponseEntity<Me> password(@RequestBody PasswordRequest body, HttpServletRequest request) {
        return signedIn(auth.changePassword(currentUser.id(), body.currentPassword(), body.newPassword(),
                SessionFilter.token(request), request.getRemoteAddr()));
    }

    public record BioRequest(String bio) {
    }

    @PutMapping("/bio")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void changeBio(@RequestBody BioRequest body) {
        auth.changeBio(currentUser.id(), body.bio());
    }

    @PostMapping("/recover")
    public ResponseEntity<Me> recover(@RequestBody RecoverRequest body, HttpServletRequest request) {
        if (!isThisComputer(request)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Use the recovery code on the computer CineBox runs on.");
        }
        return signedIn(auth.recover(body.username(), body.code(), body.newPassword(), request.getRemoteAddr()));
    }

    @PostMapping("/recovery-code")
    public RecoveryCode newRecoveryCode(@RequestBody CodeRequest body, HttpServletRequest request) {
        return new RecoveryCode(auth.newRecoveryCode(currentUser.id(), body.currentPassword(),
                request.getRemoteAddr()));
    }

    @PostMapping("/recovery-code/saved")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void recoveryCodeSaved() {
        auth.recoveryCodeSaved(currentUser.id());
    }

    @GetMapping("/avatar")
    public ResponseEntity<byte[]> avatar() {
        return Avatars.send(avatars.read(currentUser.id()));
    }

    @PutMapping(value = "/avatar", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public AvatarAddress setAvatar(@RequestParam("file") MultipartFile file) {
        avatars.store(currentUser.id(), file);
        return new AvatarAddress(avatarUrl(currentUser.id()));
    }

    @DeleteMapping("/avatar")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeAvatar() {
        avatars.remove(currentUser.id());
    }

    private String avatarUrl(String userId) {
        return Avatars.url(avatars, userId, "/api/v1/auth/avatar");
    }

    private ResponseEntity<Me> signedIn(AuthService.SignIn signIn) {
        User user = signIn.user();
        ResponseCookie.ResponseCookieBuilder cookie = cookie(signIn.token());
        // Without "remember me" the cookie goes when the browser closes.
        if (signIn.remembered()) {
            cookie.maxAge(AuthService.REMEMBERED);
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie.build().toString())
                .body(new Me(user.getId(), user.getUsername(), user.getDisplayName(), user.roleValue(),
                        user.isMustChangePassword(), avatarUrl(user.getId()),
                        auth.needsRecoveryCode(user.getId()), user.getBio()));
    }

    private static ResponseCookie.ResponseCookieBuilder cookie(String value) {
        // Not "Secure": CineBox is plain HTTP on the home network.
        return ResponseCookie.from(SessionFilter.COOKIE, value).httpOnly(true).sameSite("Lax").path("/");
    }

    /** The connection and the name it was reached by must both be this computer's own. */
    private static boolean isThisComputer(HttpServletRequest request) {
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
