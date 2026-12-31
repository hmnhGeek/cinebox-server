
package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.config.PersonProfileStorageProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class PersonProfileStorageService {

    private static final long MAX_IMAGE_BYTES = 15L * 1024 * 1024;
    private static final int MAX_IMAGE_DIMENSION = 20_000;

    private static final Pattern PERSON_ID_PATTERN =
            Pattern.compile("[a-zA-Z0-9-]{1,100}");

    private static final String[] LEGACY_EXTENSIONS = {"jpg", "png", "gif", "webp"};
    private static final Pattern STORED_NAME =
            Pattern.compile("(profile|hero)\\.(?:jpg|png|gif|webp|cbx)");

    private final PersonProfileStorageProperties properties;
    private final ProfileImageCipher cipher;

    public String store(
            String personId,
            String imageType,
            MultipartFile file) {

        validatePersonId(personId);
        validateImageType(imageType);

        if (file == null || file.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "An image file is required");
        }

        if (file.getSize() > MAX_IMAGE_BYTES) {
            throw new ResponseStatusException(
                    HttpStatus.PAYLOAD_TOO_LARGE,
                    "Images must be 15 MB or smaller");
        }

        try {
            return store(personId, imageType, file.getBytes());
        } catch (IOException ex) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Profile image storage is unavailable");
        }
    }

    /** The same, for a picture CineBox already holds. */
    String store(String personId, String imageType, byte[] bytes) {
        validatePersonId(personId);
        validateImageType(imageType);
        try {
            if (bytes == null || bytes.length == 0 || bytes.length > MAX_IMAGE_BYTES) {
                throw new ResponseStatusException(
                        HttpStatus.PAYLOAD_TOO_LARGE,
                        "Images must be between 1 byte and 15 MB");
            }

            String extension = detectImageExtension(bytes);
            Path root = getValidatedRoot();
            cipher.ensureKey(hasEncryptedImages(root));

            Path realActorDirectory = prepareActorDirectory(root, personId);

            String filename = imageType + "." + ProfileImageCipher.EXTENSION;
            Path destination =
                    realActorDirectory.resolve(filename).normalize();

            if (!destination.startsWith(realActorDirectory)) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Invalid image destination");
            }

            byte[] sealed = cipher.encrypt(
                    personId + "/" + imageType,
                    contentTypeFor(extension),
                    bytes);

            writeAtomically(destination, sealed);

            // Plaintext copies from before encryption must not survive.
            for (String legacy : LEGACY_EXTENSIONS) {
                shredQuietly(realActorDirectory.resolve(imageType + "." + legacy));
            }

            // Example: actor-uuid-1/profile.cbx
            return personId + "/" + filename;

        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (IOException | InvalidPathException ex) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Profile image storage is unavailable");
        }
    }

    /**
     * Returns the decrypted image for a stored path. Legacy plaintext files
     * are encrypted on first access and the plaintext is removed.
     */
    public ProfileImageCipher.Decrypted read(String storedPath) {
        if (storedPath == null || storedPath.isBlank()) {
            throw notFound();
        }

        try {
            Path relative = Path.of(storedPath);

            if (relative.isAbsolute() || relative.getNameCount() != 2) {
                throw notFound();
            }

            String personId = relative.getName(0).toString();
            String filename = relative.getName(1).toString();
            Matcher name = STORED_NAME.matcher(filename);

            validatePersonId(personId);
            if (!name.matches()) {
                throw notFound();
            }
            String slot = name.group(1);

            Path root = getValidatedRoot();
            Path actorDirectory = findActorDirectory(root, personId);
            if (actorDirectory == null) {
                throw notFound();
            }

            Path sealed = actorDirectory.resolve(
                    slot + "." + ProfileImageCipher.EXTENSION);

            if (!isPlainRegularFile(sealed)) {
                migrateLegacy(root, actorDirectory, personId, slot);
            }
            if (!isPlainRegularFile(sealed)) {
                throw notFound();
            }

            cipher.ensureKey(true);
            return cipher.decrypt(personId + "/" + slot, Files.readAllBytes(sealed));

        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (IOException | InvalidPathException ex) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Profile image storage is unavailable");
        }
    }

    /**
     * Deletes the pictures CineBox keeps for one actor, and the actor's folder
     * if nothing else is in it. No other file is touched.
     */
    public void remove(String personId) {
        validatePersonId(personId);
        try {
            Path dir = findActorDirectory(getValidatedRoot(), personId);
            if (dir == null) {
                return;
            }
            for (String slot : new String[]{"profile", "hero"}) {
                for (String legacy : LEGACY_EXTENSIONS) {
                    shredQuietly(dir.resolve(slot + "." + legacy));
                }
                Path sealed = dir.resolve(slot + "." + ProfileImageCipher.EXTENSION);
                if (isPlainRegularFile(sealed)) {
                    Files.delete(sealed);
                }
            }
            try (var rest = Files.newDirectoryStream(dir)) {
                if (rest.iterator().hasNext()) {
                    return;
                }
            }
            Files.delete(dir);
        } catch (IOException | InvalidPathException ex) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Profile image storage is unavailable");
        }
    }

    /** True when an image (encrypted, or legacy awaiting migration) exists. */
    public boolean exists(String storedPath) {
        try {
            Path relative = Path.of(storedPath);
            if (relative.isAbsolute() || relative.getNameCount() != 2) {
                return false;
            }
            Matcher name = STORED_NAME.matcher(relative.getName(1).toString());
            String personId = relative.getName(0).toString();
            if (!name.matches() || !PERSON_ID_PATTERN.matcher(personId).matches()) {
                return false;
            }
            Path dir = findActorDirectory(getValidatedRoot(), personId);
            if (dir == null) {
                return false;
            }
            String slot = name.group(1);
            if (isPlainRegularFile(dir.resolve(slot + "." + ProfileImageCipher.EXTENSION))) {
                return true;
            }
            for (String legacy : LEGACY_EXTENSIONS) {
                if (isPlainRegularFile(dir.resolve(slot + "." + legacy))) {
                    return true;
                }
            }
            return false;
        } catch (RuntimeException | IOException ex) {
            return false;
        }
    }

    /** Encrypts every legacy plaintext image under the root. Idempotent. */
    public int migrateAllLegacy() {
        int migrated = 0;
        try {
            Path root = getValidatedRoot();
            try (var actors = Files.newDirectoryStream(root)) {
                for (Path actor : actors) {
                    String personId = actor.getFileName().toString();
                    if (!PERSON_ID_PATTERN.matcher(personId).matches()) {
                        continue;
                    }
                    Path dir = findActorDirectory(root, personId);
                    if (dir == null) {
                        continue;
                    }
                    for (String slot : new String[]{"profile", "hero"}) {
                        if (migrateLegacy(root, dir, personId, slot)) {
                            migrated++;
                        }
                    }
                }
            }
        } catch (RuntimeException | IOException ex) {
            throw new IllegalStateException(
                    "Profile image encryption migration did not complete", ex);
        }
        return migrated;
    }

    private boolean migrateLegacy(
            Path root, Path actorDirectory, String personId, String slot)
            throws IOException {

        for (String extension : LEGACY_EXTENSIONS) {
            Path plain = actorDirectory.resolve(slot + "." + extension);
            if (!isPlainRegularFile(plain)) {
                continue;
            }
            byte[] bytes = Files.readAllBytes(plain);
            String detected;
            try {
                detected = detectImageExtension(bytes);
            } catch (ResponseStatusException ex) {
                continue; // leave unrecognised files alone
            }

            cipher.ensureKey(hasEncryptedImages(root));
            String logicalId = personId + "/" + slot;
            byte[] sealed = cipher.encrypt(logicalId, contentTypeFor(detected), bytes);

            // Only remove the plaintext once the ciphertext verifiably decrypts.
            Path destination = actorDirectory.resolve(
                    slot + "." + ProfileImageCipher.EXTENSION);
            writeAtomically(destination, sealed);
            byte[] check = cipher.decrypt(logicalId, Files.readAllBytes(destination)).bytes();
            if (!Arrays.equals(check, bytes)) {
                Files.deleteIfExists(destination);
                throw new IOException("Encrypted copy did not verify");
            }

            for (String old : LEGACY_EXTENSIONS) {
                shredQuietly(actorDirectory.resolve(slot + "." + old));
            }
            return true;
        }
        return false;
    }

    private Path prepareActorDirectory(Path root, String personId)
            throws IOException {

        Path actorDirectory = root.resolve(personId).normalize();

        if (!actorDirectory.startsWith(root)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Invalid actor directory");
        }

        // Never follow a pre-existing symbolic link for an actor folder.
        if (Files.exists(actorDirectory, LinkOption.NOFOLLOW_LINKS)) {
            if (Files.isSymbolicLink(actorDirectory)
                    || !Files.isDirectory(actorDirectory, LinkOption.NOFOLLOW_LINKS)) {
                throw new ResponseStatusException(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "Actor profile directory is invalid");
            }
        } else {
            Files.createDirectory(actorDirectory);
        }

        Path real = actorDirectory.toRealPath();
        if (!real.startsWith(root) || !real.getParent().equals(root)) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Actor profile directory is outside the storage root");
        }
        return real;
    }

    /** The actor's real directory, or null if absent or not a plain folder. */
    private Path findActorDirectory(Path root, String personId)
            throws IOException {

        Path actorDirectory = root.resolve(personId).normalize();

        if (!actorDirectory.startsWith(root)
                || !actorDirectory.getParent().equals(root)
                || Files.isSymbolicLink(actorDirectory)
                || !Files.isDirectory(actorDirectory, LinkOption.NOFOLLOW_LINKS)) {
            return null;
        }
        Path real = actorDirectory.toRealPath();
        return real.startsWith(root) && real.getParent().equals(root) ? real : null;
    }

    /** Whether anything here, or in the folders beside it, needs the current key. */
    private boolean hasEncryptedImages(Path root) throws IOException {
        Path studios = StudioBannerStorage.rootBeside(root);
        Path users = UserAvatarStorage.rootBeside(root);
        Path wishlist = WishlistPictures.rootBeside(root);
        return containsEncryptedFiles(root)
                || Files.isDirectory(wishlist) && containsEncryptedFiles(wishlist)
                || Files.isDirectory(studios) && containsEncryptedFiles(studios)
                || Files.isDirectory(users) && containsEncryptedFiles(users);
    }

    static boolean containsEncryptedFiles(Path root) throws IOException {
        try (var walk = Files.walk(root, 2)) {
            return walk.anyMatch(p -> p.getFileName().toString()
                    .endsWith("." + ProfileImageCipher.EXTENSION));
        }
    }

    private static boolean isPlainRegularFile(Path path) {
        return Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS);
    }

    private void writeAtomically(Path destination, byte[] bytes)
            throws IOException {
        Path temp = destination.resolveSibling(
                destination.getFileName() + "." + UUID.randomUUID() + ".part");
        try {
            Files.write(temp, bytes,
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            Files.move(temp, destination,
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /** Best-effort overwrite then delete, so plaintext is not left behind. */
    private void shredQuietly(Path file) {
        try {
            if (!isPlainRegularFile(file)) {
                return;
            }
            long size = Files.size(file);
            try (var channel = java.nio.channels.FileChannel.open(
                    file, StandardOpenOption.WRITE)) {
                var zeros = java.nio.ByteBuffer.allocate(8192);
                for (long done = 0; done < size; ) {
                    zeros.clear();
                    done += channel.write(zeros, done);
                }
                channel.force(true);
            }
            Files.deleteIfExists(file);
        } catch (IOException ex) {
            try {
                Files.deleteIfExists(file);
            } catch (IOException ignored) {
                // Nothing more can be done here.
            }
        }
    }

    private static String contentTypeFor(String extension) {
        return switch (extension) {
            case "png" -> "image/png";
            case "gif" -> "image/gif";
            case "webp" -> "image/webp";
            default -> "image/jpeg";
        };
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(
                HttpStatus.NOT_FOUND, "Profile image not found");
    }

    private Path getValidatedRoot() throws IOException {
        Path configuredRoot = properties.getRoot();

        if (configuredRoot == null) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Profile image storage is not configured");
        }

        Path root = configuredRoot.toAbsolutePath().normalize();

        if (!Files.isDirectory(root) || !Files.isReadable(root)) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Profile image storage is unavailable");
        }

        Path realRoot = root.toRealPath();

        String markerName = properties.getMarkerFileName();

        if (markerName == null || markerName.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Profile storage marker is not configured");
        }

        Path markerRelative = Path.of(markerName);

        if (markerRelative.isAbsolute()
                || markerRelative.getNameCount() != 1) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Profile storage marker configuration is invalid");
        }

        Path marker = realRoot.resolve(markerRelative).normalize();

        if (!marker.startsWith(realRoot)
                || Files.isSymbolicLink(marker)
                || !Files.isRegularFile(marker)
                || !Files.isReadable(marker)) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Profile storage marker is missing or unavailable");
        }

        Path realMarker = marker.toRealPath();

        if (!realMarker.startsWith(realRoot)) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Profile storage marker is outside the storage root");
        }

        return realRoot;
    }

    private void validatePersonId(String personId) {
        if (personId == null
                || !PERSON_ID_PATTERN.matcher(personId).matches()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid person ID");
        }
    }

    private void validateImageType(String imageType) {
        if (!"profile".equals(imageType) && !"hero".equals(imageType)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Unsupported profile image type");
        }
    }

    /** The content type of a picture CineBox accepts, judged by its contents. */
    static Optional<String> pictureType(byte[] bytes) {
        try {
            return Optional.of(contentTypeFor(detectImageExtension(bytes)));
        } catch (ResponseStatusException ex) {
            return Optional.empty();
        }
    }

    private static String detectImageExtension(byte[] bytes) {
        try {
            BufferedImage image = ImageIO.read(
                    new ByteArrayInputStream(bytes));

            if (image == null
                    || image.getWidth() <= 0
                    || image.getHeight() <= 0
                    || image.getWidth() > MAX_IMAGE_DIMENSION
                    || image.getHeight() > MAX_IMAGE_DIMENSION) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Upload a valid JPEG, PNG, GIF, or WebP image");
            }

            // JPEG
            if (matches(bytes, new byte[]{
                    (byte) 0xFF, (byte) 0xD8, (byte) 0xFF
            })) {
                return "jpg";
            }

            // PNG
            if (matches(bytes, new byte[]{
                    (byte) 0x89, 0x50, 0x4E, 0x47,
                    0x0D, 0x0A, 0x1A, 0x0A
            })) {
                return "png";
            }

            // GIF
            if (bytes.length >= 6) {
                String signature = new String(
                        bytes,
                        0,
                        6,
                        StandardCharsets.US_ASCII);

                if ("GIF87a".equals(signature)
                        || "GIF89a".equals(signature)) {
                    return "gif";
                }
            }

            // WebP: RIFF container followed by WEBP signature
            if (bytes.length >= 12
                    && bytes[0] == 'R'
                    && bytes[1] == 'I'
                    && bytes[2] == 'F'
                    && bytes[3] == 'F'
                    && bytes[8] == 'W'
                    && bytes[9] == 'E'
                    && bytes[10] == 'B'
                    && bytes[11] == 'P') {
                return "webp";
            }

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Only JPEG, PNG, GIF, and WebP images are supported");

        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Unable to read uploaded image");
        }
    }

    private static boolean matches(byte[] bytes, byte[] signature) {
        if (bytes.length < signature.length) {
            return false;
        }

        for (int i = 0; i < signature.length; i++) {
            if (bytes[i] != signature[i]) {
                return false;
            }
        }

        return true;
    }
}
