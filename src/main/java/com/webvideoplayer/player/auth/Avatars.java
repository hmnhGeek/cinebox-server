package com.webvideoplayer.player.auth;

import com.webvideoplayer.player.services.impl.ProfileImageCipher;
import com.webvideoplayer.player.services.impl.UserAvatarStorage;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** How a profile picture is addressed and sent. */
final class Avatars {

    private Avatars() {
    }

    /** The address of the picture, different after every change; null when there is none. */
    static String url(UserAvatarStorage storage, String userId, String path) {
        return storage.version(userId).map(version -> path + "?v=" + version).orElse(null);
    }

    static ResponseEntity<byte[]> send(ProfileImageCipher.Decrypted image) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(image.contentType()))
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline")
                .body(image.bytes());
    }
}
