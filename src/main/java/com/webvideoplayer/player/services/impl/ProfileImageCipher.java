package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.config.PersonProfileStorageProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.EnumSet;
import java.util.List;

/**
 * Authenticated encryption (AES-256-GCM) for person profile images.
 *
 * <p>File layout: {@code "CBX1" | 12-byte random nonce | ciphertext+tag}.
 * The plaintext is {@code 1 type byte | image bytes}, so the real image type
 * is never visible on disk. The logical image id ({@code personId/profile})
 * is bound in as additional authenticated data, so an encrypted file copied
 * to another actor or image slot fails authentication instead of showing.
 *
 * <p>The master key is never stored next to the images. It comes from the
 * {@code CINEBOX_PROFILE_KEY} environment variable (Base64, 32 bytes) or a
 * key file outside the storage root, created owner-only on first use.
 */
@Component
@RequiredArgsConstructor
public class ProfileImageCipher {

    public static final String EXTENSION = "cbx";

    private static final byte[] MAGIC = "CBX1".getBytes(StandardCharsets.US_ASCII);
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int KEY_BYTES = 32;

    /** Content types, by the byte stored inside the encrypted payload. */
    private static final String[] TYPES = {
            "image/jpeg", "image/png", "image/gif", "image/webp"
    };

    private final PersonProfileStorageProperties properties;
    private final SecureRandom random = new SecureRandom();

    private volatile SecretKey key;

    public record Decrypted(String contentType, byte[] bytes) {
    }

    public byte[] encrypt(String logicalId, String contentType, byte[] image)
            throws IOException {
        int type = Arrays.asList(TYPES).indexOf(contentType);
        if (type < 0) {
            throw new IOException("Unsupported image type");
        }

        byte[] nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);

        byte[] plain = new byte[image.length + 1];
        plain[0] = (byte) type;
        System.arraycopy(image, 0, plain, 1, image.length);

        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, requireKey(),
                    new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(aad(logicalId));
            byte[] sealed = cipher.doFinal(plain);

            return ByteBuffer.allocate(
                            MAGIC.length + NONCE_BYTES + sealed.length)
                    .put(MAGIC).put(nonce).put(sealed).array();
        } catch (GeneralSecurityException ex) {
            throw new IOException("Encryption failed", ex);
        } finally {
            Arrays.fill(plain, (byte) 0);
        }
    }

    public Decrypted decrypt(String logicalId, byte[] file) throws IOException {
        if (file.length < MAGIC.length + NONCE_BYTES + 17
                || !Arrays.equals(Arrays.copyOf(file, MAGIC.length), MAGIC)) {
            throw new IOException("Not an encrypted profile image");
        }

        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, requireKey(),
                    new GCMParameterSpec(TAG_BITS, file, MAGIC.length, NONCE_BYTES));
            cipher.updateAAD(aad(logicalId));
            int offset = MAGIC.length + NONCE_BYTES;
            byte[] plain = cipher.doFinal(file, offset, file.length - offset);

            if (plain.length < 2 || plain[0] < 0 || plain[0] >= TYPES.length) {
                throw new IOException("Corrupt profile image");
            }
            return new Decrypted(
                    TYPES[plain[0]], Arrays.copyOfRange(plain, 1, plain.length));
        } catch (AEADBadTagException ex) {
            throw new IOException(
                    "Profile image failed authentication (wrong key or tampered)", ex);
        } catch (GeneralSecurityException ex) {
            throw new IOException("Decryption failed", ex);
        }
    }

    /**
     * Creates the key only when there is no encrypted data yet. If encrypted
     * images already exist but the key is gone, a fresh key would silently
     * orphan them, so that is reported as an error instead.
     */
    public synchronized void ensureKey(boolean encryptedDataExists)
            throws IOException {
        if (key != null) {
            return;
        }
        String env = System.getenv("CINEBOX_PROFILE_KEY");
        if (env != null && !env.isBlank()) {
            key = fromBytes(Base64.getDecoder().decode(env.trim()));
            return;
        }

        Path file = keyFile();
        if (Files.isRegularFile(file)) {
            key = fromBytes(Base64.getDecoder()
                    .decode(Files.readString(file, StandardCharsets.US_ASCII).trim()));
            return;
        }
        if (encryptedDataExists) {
            throw new IOException(
                    "Profile image key is missing; encrypted images cannot be read");
        }

        byte[] raw = new byte[KEY_BYTES];
        random.nextBytes(raw);
        Files.createDirectories(file.toAbsolutePath().getParent());
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(temp, Base64.getEncoder().encodeToString(raw),
                StandardCharsets.US_ASCII,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE);
        restrictToOwner(temp);
        Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE);
        key = fromBytes(raw);
        Arrays.fill(raw, (byte) 0);
    }

    private SecretKey requireKey() throws IOException {
        SecretKey current = key;
        if (current == null) {
            throw new IOException("Profile image key is not loaded");
        }
        return current;
    }

    private Path keyFile() {
        Path configured = properties.getKeyFile();
        if (configured != null) {
            return configured.toAbsolutePath().normalize();
        }
        return Path.of(System.getProperty("user.home"), ".cinebox",
                "profile-images.key").toAbsolutePath();
    }

    private static SecretKey fromBytes(byte[] raw) throws IOException {
        if (raw.length != KEY_BYTES) {
            throw new IOException("Profile image key must be 32 bytes");
        }
        return new SecretKeySpec(raw, "AES");
    }

    private static byte[] aad(String logicalId) {
        return logicalId.getBytes(StandardCharsets.UTF_8);
    }

    /** Owner-only access, on Windows (ACL) and POSIX file systems. */
    private static void restrictToOwner(Path file) throws IOException {
        AclFileAttributeView acl =
                Files.getFileAttributeView(file, AclFileAttributeView.class);
        if (acl != null) {
            AclEntry ownerOnly = AclEntry.newBuilder()
                    .setType(AclEntryType.ALLOW)
                    .setPrincipal(acl.getOwner())
                    .setPermissions(EnumSet.allOf(AclEntryPermission.class))
                    .build();
            acl.setAcl(List.of(ownerOnly));
            return;
        }
        try {
            Files.setPosixFilePermissions(
                    file, PosixFilePermissions.fromString("rw-------"));
        } catch (UnsupportedOperationException | AccessDeniedException ex) {
            throw new FileSystemException(file.toString(), null,
                    "Could not restrict key file permissions");
        }
    }
}
