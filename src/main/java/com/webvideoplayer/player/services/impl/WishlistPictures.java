package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.config.PersonProfileStorageProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

/**
 * Posters and backdrops of wishlist films, encrypted in "wishlist-profiles" beside the actor
 * picture folder. These are CineBox's own copies: nothing in a media folder is read or written.
 */
@Component
public class WishlistPictures {

    static final String FOLDER = "wishlist-profiles";
    public static final String POSTER = "profile";
    public static final String BACKDROP = "hero";

    private final PersonProfileStorageProperties actors;
    private final ProfileImageCipher cipher;
    private final Path root;
    private final PersonProfileStorageService storage;

    public WishlistPictures(PersonProfileStorageProperties actors, ProfileImageCipher cipher) {
        this.actors = actors;
        this.cipher = cipher;
        this.root = rootBeside(actors.getRoot());

        PersonProfileStorageProperties own = new PersonProfileStorageProperties();
        own.setRoot(root);
        own.setMarkerFileName(actors.getMarkerFileName());
        own.setKeyFile(actors.getKeyFile());
        this.storage = new PersonProfileStorageService(own, cipher);
    }

    static Path rootBeside(Path actorRoot) {
        return actorRoot.toAbsolutePath().normalize().resolveSibling(FOLDER);
    }

    public void store(String entryId, String slot, byte[] picture) {
        prepare();
        storage.store(entryId, slot, picture);
    }

    public boolean has(String entryId, String slot) {
        return storage.exists(path(entryId, slot));
    }

    public ProfileImageCipher.Decrypted read(String entryId, String slot) {
        if (!has(entryId, slot)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Picture not found");
        }
        return storage.read(path(entryId, slot));
    }

    /** Removes this entry's two pictures. An unavailable folder leaves them where they are. */
    public void remove(String entryId) {
        if (has(entryId, POSTER) || has(entryId, BACKDROP)) {
            storage.remove(entryId);
        }
    }

    private static String path(String entryId, String slot) {
        return entryId + "/" + slot + "." + ProfileImageCipher.EXTENSION;
    }

    /** Creates the folder on the first picture, only while the actor storage is available. */
    private void prepare() {
        try {
            Path actorRoot = actors.getRoot().toAbsolutePath().normalize();
            if (!Files.isRegularFile(actorRoot.resolve(actors.getMarkerFileName()))) {
                throw unavailable();
            }
            // Pictures already encrypted: a missing key must not be replaced.
            if (PersonProfileStorageService.containsEncryptedFiles(actorRoot)) {
                cipher.ensureKey(true);
            }
            if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) {
                Files.createDirectory(root);
                Files.writeString(root.resolve(actors.getMarkerFileName()),
                        "CineBox wishlist picture storage\n", StandardCharsets.UTF_8);
            }
        } catch (IOException ex) {
            throw unavailable();
        }
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Picture storage is unavailable");
    }
}
