package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.config.PersonProfileStorageProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;

/**
 * People's own profile pictures live in "user-profiles", beside the actor picture folder, with
 * the same file format, key and checks, in folders whose names do not say whose they are.
 */
@Component
public class UserAvatarStorage {

    static final String FOLDER = "user-profiles";
    private static final String SLOT = "profile";

    private final PersonProfileStorageProperties actors;
    private final ProfileImageCipher cipher;
    private final Path root;
    private final String marker;
    private final PersonProfileStorageService storage;

    public UserAvatarStorage(PersonProfileStorageProperties actors, ProfileImageCipher cipher) {
        this.actors = actors;
        this.cipher = cipher;
        this.root = rootBeside(actors.getRoot());
        this.marker = actors.getMarkerFileName();

        PersonProfileStorageProperties avatars = new PersonProfileStorageProperties();
        avatars.setRoot(root);
        avatars.setMarkerFileName(marker);
        avatars.setKeyFile(actors.getKeyFile());
        this.storage = new PersonProfileStorageService(avatars, cipher);
    }

    static Path rootBeside(Path actorRoot) {
        return actorRoot.toAbsolutePath().normalize().resolveSibling(FOLDER);
    }

    public void store(String userId, MultipartFile file) {
        prepare();
        storage.store(owner(userId), SLOT, file);
    }

    public ProfileImageCipher.Decrypted read(String userId) {
        if (!storage.exists(storedPath(userId))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Picture not found");
        }
        return storage.read(storedPath(userId));
    }

    /** Changes whenever the picture does; empty when there is none. */
    public Optional<Long> version(String userId) {
        if (!storage.exists(storedPath(userId))) {
            return Optional.empty();
        }
        try {
            return Optional.of(Files.getLastModifiedTime(root.resolve(owner(userId))
                    .resolve(SLOT + "." + ProfileImageCipher.EXTENSION)).toMillis());
        } catch (IOException ex) {
            return Optional.empty();
        }
    }

    public void remove(String userId) {
        if (storage.exists(storedPath(userId))) {
            storage.remove(owner(userId));
        }
    }

    private static String owner(String userId) {
        return UUID.nameUUIDFromBytes(("user:" + userId).getBytes(StandardCharsets.UTF_8)).toString();
    }

    private static String storedPath(String userId) {
        return owner(userId) + "/" + SLOT + "." + ProfileImageCipher.EXTENSION;
    }

    /** Creates the folder on the first upload, only while the actor storage is available. */
    private void prepare() {
        try {
            Path actorRoot = actors.getRoot().toAbsolutePath().normalize();
            if (!Files.isRegularFile(actorRoot.resolve(marker))) {
                throw unavailable();
            }
            // Pictures already encrypted: a missing key must not be replaced.
            if (PersonProfileStorageService.containsEncryptedFiles(actorRoot)) {
                cipher.ensureKey(true);
            }
            if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) {
                Files.createDirectory(root);
                Files.writeString(root.resolve(marker),
                        "CineBox profile picture storage\n", StandardCharsets.UTF_8);
            }
        } catch (IOException ex) {
            throw unavailable();
        }
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(
                HttpStatus.SERVICE_UNAVAILABLE, "Picture storage is unavailable");
    }
}
