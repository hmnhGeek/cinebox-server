package com.webvideoplayer.player.db;

import com.webvideoplayer.player.utils.OwnerOnlyFiles;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.regex.Pattern;

/**
 * Holds the database encryption key: 64 hex characters (256 random bits),
 * used as the SQLCipher passphrase so that standard SQLCipher tools can open
 * the database when given the same text.
 *
 * <p>The key comes from {@code CINEBOX_DB_KEY} or a key file outside the
 * data folder, created owner-only on first use. It is never stored inside
 * the database or next to it.
 */
public final class DatabaseKeyStore {

    private static final Pattern KEY_FORMAT = Pattern.compile("[0-9a-f]{64}");

    private DatabaseKeyStore() {
    }

    public static Path defaultKeyFile() {
        return Path.of(System.getProperty("user.home"), ".cinebox", "db.key")
                .toAbsolutePath();
    }

    /**
     * @param createIfMissing only true when no encrypted database exists, so a
     *                        lost key can never be silently replaced.
     */
    public static String load(Path keyFile, boolean createIfMissing)
            throws IOException {

        String env = System.getenv("CINEBOX_DB_KEY");
        if (env != null && !env.isBlank()) {
            return validate(env.trim());
        }

        if (Files.isRegularFile(keyFile)) {
            return validate(Files.readString(keyFile, StandardCharsets.US_ASCII).trim());
        }
        if (!createIfMissing) {
            throw new IOException("The database key file is missing (" + keyFile
                    + "). The encrypted database cannot be opened without it.");
        }

        byte[] raw = new byte[32];
        new SecureRandom().nextBytes(raw);
        String key = HexFormat.of().formatHex(raw);

        Files.createDirectories(keyFile.getParent());
        Path temp = keyFile.resolveSibling(keyFile.getFileName() + ".tmp");
        Files.writeString(temp, key, StandardCharsets.US_ASCII,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE);
        OwnerOnlyFiles.restrict(temp);
        Files.move(temp, keyFile, StandardCopyOption.ATOMIC_MOVE);
        return key;
    }

    private static String validate(String key) throws IOException {
        if (!KEY_FORMAT.matcher(key).matches()) {
            throw new IOException(
                    "The database key must be 64 lowercase hex characters.");
        }
        return key;
    }
}
