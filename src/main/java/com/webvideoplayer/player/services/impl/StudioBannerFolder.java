package com.webvideoplayer.player.services.impl;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Reads the pictures of a banner folder. Nothing is written, copied or cached.
 * A folder that cannot be read simply has no pictures.
 */
@Component
public class StudioBannerFolder {

    private static final int MAX_BYTES = 15 * 1024 * 1024;
    private static final int MAX_PICTURES = 500;
    private static final Pattern NAME =
            Pattern.compile("(?i)^[^.].*\\.(jpe?g|png|webp|gif)$");

    /** Fingerprints already worked out, so left-out pictures are not read again. */
    private final ConcurrentHashMap<String, String> hashes = new ConcurrentHashMap<>();

    /** The fingerprint of a picture, or empty when it cannot be shown. */
    Optional<String> hashOf(Path file) {
        String key;
        try {
            key = file + "|" + Files.size(file) + "|" + Files.getLastModifiedTime(file).toMillis();
        } catch (IOException ex) {
            return Optional.empty();
        }
        String known = hashes.get(key);
        if (known != null) {
            return Optional.of(known);
        }
        Optional<String> hash = read(file).map(Picture::hash);
        hash.ifPresent(value -> hashes.put(key, value));
        return hash;
    }

    /** A picture's bytes, what kind they are, and a fingerprint of them. */
    public record Picture(byte[] bytes, String contentType, String hash) {
    }

    /** Plain picture files directly inside the folder, by name. No links. */
    List<Path> list(String folder) {
        List<Path> found = new ArrayList<>();
        if (folder == null) {
            return found;
        }
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(Path.of(folder))) {
            for (Path entry : entries) {
                if (usable(entry)) {
                    found.add(entry);
                }
            }
        } catch (IOException | DirectoryIteratorException | InvalidPathException ex) {
            return new ArrayList<>();
        }
        found.sort(Comparator.comparing(
                (Path p) -> p.getFileName().toString().toLowerCase(Locale.ROOT)));
        return found.size() > MAX_PICTURES
                ? new ArrayList<>(found.subList(0, MAX_PICTURES))
                : found;
    }

    /** Empty when the file is gone, too large, or not really a picture. */
    Optional<Picture> read(Path file) {
        if (!usable(file)) {
            return Optional.empty();
        }
        try (InputStream in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = in.readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) {
                return Optional.empty();
            }
            return PersonProfileStorageService.pictureType(bytes)
                    .map(type -> new Picture(bytes, type, sha256(bytes)));
        } catch (IOException ex) {
            return Optional.empty();
        }
    }

    private static boolean usable(Path file) {
        if (!NAME.matcher(file.getFileName().toString()).matches()) {
            return false;
        }
        try {
            BasicFileAttributes attributes = Files.readAttributes(
                    file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            return attributes.isRegularFile()
                    && attributes.size() > 0 && attributes.size() <= MAX_BYTES;
        } catch (IOException ex) {
            return false;
        }
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
