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

/**
 * Studio banners live in "studio-profiles", beside the actor picture folder,
 * with the same file format, key and checks.
 */
@Component
public class StudioBannerStorage {

    static final String FOLDER = "studio-profiles";
    private static final String SLOT = "hero";

    private final PersonProfileStorageProperties actors;
    private final ProfileImageCipher cipher;
    private final Path root;
    private final String marker;
    private final PersonProfileStorageService storage;

    public StudioBannerStorage(PersonProfileStorageProperties actors, ProfileImageCipher cipher) {
        this.actors = actors;
        this.cipher = cipher;
        this.root = rootBeside(actors.getRoot());
        this.marker = actors.getMarkerFileName();

        PersonProfileStorageProperties studios = new PersonProfileStorageProperties();
        studios.setRoot(root);
        studios.setMarkerFileName(marker);
        studios.setKeyFile(actors.getKeyFile());
        this.storage = new PersonProfileStorageService(studios, cipher);
    }

    static Path rootBeside(Path actorRoot) {
        return actorRoot.toAbsolutePath().normalize().resolveSibling(FOLDER);
    }

    void store(String owner, MultipartFile file) {
        prepare();
        storage.store(owner, SLOT, file);
    }

    ProfileImageCipher.Decrypted read(String owner) {
        if (!exists(owner)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Banner not found");
        }
        return storage.read(storedPath(owner));
    }

    boolean exists(String owner) {
        return storage.exists(storedPath(owner));
    }

    void remove(String owner) {
        if (exists(owner)) {
            storage.remove(owner);
        }
    }

    private static String storedPath(String owner) {
        return owner + "/" + SLOT + "." + ProfileImageCipher.EXTENSION;
    }

    /**
     * Creates the folder on the first upload, only while the actor storage is
     * available. A folder that exists without its marker is left alone.
     */
    private void prepare() {
        try {
            Path actorRoot = actors.getRoot().toAbsolutePath().normalize();
            if (!Files.isRegularFile(actorRoot.resolve(marker))) {
                throw unavailable();
            }
            // Actor pictures already encrypted: a missing key must not be replaced.
            if (PersonProfileStorageService.containsEncryptedFiles(actorRoot)) {
                cipher.ensureKey(true);
            }
            if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) {
                Files.createDirectory(root);
                Files.writeString(root.resolve(marker),
                        "CineBox studio banner storage\n", StandardCharsets.UTF_8);
            }
        } catch (IOException ex) {
            throw unavailable();
        }
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(
                HttpStatus.SERVICE_UNAVAILABLE, "Banner storage is unavailable");
    }
}
