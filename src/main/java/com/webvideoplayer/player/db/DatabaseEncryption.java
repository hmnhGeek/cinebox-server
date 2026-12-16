package com.webvideoplayer.player.db;

import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * SQLCipher (AES-256) support for the CineBox database.
 *
 * <p>An existing plain database is converted once, on a copy. The original
 * file is never edited: the copy is encrypted and checked to hold exactly
 * the same schema and rows, and only then is the original renamed aside and
 * the encrypted copy put in its place.
 */
@Slf4j
public final class DatabaseEncryption {

    public static final String CIPHER_PARAMS = "cipher=sqlcipher&legacy=4";

    private static final byte[] PLAIN_HEADER =
            "SQLite format 3\0".getBytes(StandardCharsets.US_ASCII);

    private DatabaseEncryption() {
    }

    public enum State { MISSING, PLAIN, ENCRYPTED }

    public static State detect(Path db) throws IOException {
        if (!Files.exists(db) || Files.size(db) == 0) {
            return State.MISSING;
        }
        byte[] head = new byte[PLAIN_HEADER.length];
        try (var in = Files.newInputStream(db)) {
            int read = in.readNBytes(head, 0, head.length);
            if (read == head.length && java.util.Arrays.equals(head, PLAIN_HEADER)) {
                return State.PLAIN;
            }
        }
        return State.ENCRYPTED;
    }

    public static String encryptedUrl(Path db, String key) {
        return "jdbc:sqlite:" + db.toAbsolutePath().toString().replace('\\', '/')
                + "?" + CIPHER_PARAMS + "&key=" + key;
    }

    /** URL with the cipher settings but no key (the key is passed separately). */
    public static String keylessEncryptedUrl(Path db) {
        return plainUrl(db) + "?" + CIPHER_PARAMS;
    }

    private static String plainUrl(Path db) {
        return "jdbc:sqlite:" + db.toAbsolutePath().toString().replace('\\', '/');
    }

    /** Throws if the encrypted database cannot be opened with the key. */
    public static void verifyKey(Path db, String key) throws IOException {
        try (Connection c = DriverManager.getConnection(encryptedUrl(db, key));
             Statement s = c.createStatement();
             ResultSet r = s.executeQuery("SELECT count(*) FROM sqlite_master")) {
            r.next();
        } catch (SQLException ex) {
            throw new IOException("The database key does not open the encrypted "
                    + "database (wrong or lost key).", ex);
        }
    }

    /**
     * Creates a new, empty encrypted database file.
     *
     * <p>SQLCipher picks a random salt for a file that does not exist yet, and
     * stores it with the first write. Connections opened before that write each
     * hold a salt of their own and never see the tables created afterwards
     * ("no such table" until the app is restarted). So the first write has to
     * happen here, before a connection pool is opened on the file.
     */
    public static void createEmpty(Path db, String key) throws IOException {
        try (Connection c = DriverManager.getConnection(encryptedUrl(db, key));
             Statement s = c.createStatement()) {
            s.execute("CREATE TABLE cinebox_init(x)");
            s.execute("DROP TABLE cinebox_init");
        } catch (SQLException ex) {
            throw new IOException("Could not create the encrypted database", ex);
        }
    }

    /**
     * Converts a plain database to an encrypted one. Returns the path the
     * original plain file was renamed to.
     */
    public static Path convertPlainToEncrypted(Path db, String key)
            throws IOException {

        Path dir = db.toAbsolutePath().getParent();
        Path work = Files.createDirectory(
                dir.resolve(".encrypt-" + UUID.randomUUID()));
        Path copy = work.resolve("data.db");

        try {
            // Work on a copy; a write-ahead log, if present, travels with it.
            Files.copy(db, copy);
            Path wal = sibling(db, "-wal");
            if (Files.isRegularFile(wal) && Files.size(wal) > 0) {
                Files.copy(wal, sibling(copy, "-wal"));
            }

            String before;
            try (Connection c = DriverManager.getConnection(plainUrl(copy));
                 Statement s = c.createStatement()) {
                s.execute("PRAGMA wal_checkpoint(TRUNCATE)");
                s.execute("PRAGMA journal_mode=DELETE");
                before = fingerprint(c);
            }

            try (Connection c = DriverManager.getConnection(
                    plainUrl(copy) + "?" + CIPHER_PARAMS);
                 Statement s = c.createStatement()) {
                s.execute("PRAGMA rekey='" + key + "'");
            }

            String after;
            try (Connection c = DriverManager.getConnection(
                    encryptedUrl(copy, key));
                 Statement s = c.createStatement()) {
                try (ResultSet r = s.executeQuery("PRAGMA integrity_check")) {
                    if (!r.next() || !"ok".equals(r.getString(1))) {
                        throw new IOException(
                                "Encrypted copy failed its integrity check");
                    }
                }
                after = fingerprint(c);
            }

            if (!before.equals(after)) {
                throw new IOException(
                        "Encrypted copy does not match the original; nothing was changed");
            }

            // Verified. Rename the original aside (never edited or deleted).
            String stamp = LocalDateTime.now()
                    .format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
            Path backup = db.resolveSibling(
                    db.getFileName() + ".plaintext-backup-" + stamp);

            Files.move(db, backup);
            try {
                Files.move(copy, db, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException ex) {
                Files.move(backup, db); // restore the original
                throw ex;
            }
            for (String suffix : new String[]{"-wal", "-shm"}) {
                Path extra = sibling(backup.resolveSibling(db.getFileName()), suffix);
                if (Files.exists(extra)) {
                    Files.move(extra, sibling(backup, suffix));
                }
            }
            return backup;
        } catch (SQLException ex) {
            throw new IOException("Database encryption failed; the original "
                    + "database was not changed.", ex);
        } finally {
            deleteQuietly(work);
        }
    }

    /**
     * Writes a plain, unencrypted snapshot of an encrypted database, for
     * developers. The live database is not modified.
     */
    public static void exportPlainCopy(Path db, String key, Path target)
            throws IOException {

        if (Files.exists(target)) {
            throw new IOException("Export target already exists: " + target);
        }
        try (Connection c = DriverManager.getConnection(encryptedUrl(db, key));
             Statement s = c.createStatement()) {
            s.execute("VACUUM INTO '" + target.toAbsolutePath().toString()
                    .replace('\\', '/').replace("'", "''") + "'");
        } catch (SQLException ex) {
            throw new IOException("Could not snapshot the database", ex);
        }
        try (Connection c = DriverManager.getConnection(
                plainUrl(target) + "?" + CIPHER_PARAMS + "&key=" + key);
             Statement s = c.createStatement()) {
            s.execute("PRAGMA rekey=''");
        } catch (SQLException ex) {
            Files.deleteIfExists(target);
            throw new IOException("Could not write the plain copy", ex);
        }
    }

    /** SHA-256 over the schema and every row of every table. */
    static String fingerprint(Connection c) throws SQLException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            try (Statement s = c.createStatement()) {
                try (ResultSet r = s.executeQuery("PRAGMA user_version")) {
                    r.next();
                    md.update(("uv=" + r.getInt(1) + "\n").getBytes(StandardCharsets.UTF_8));
                }

                List<String> tables = new ArrayList<>();
                try (ResultSet r = s.executeQuery(
                        "SELECT type, name, sql FROM sqlite_master "
                                + "WHERE name NOT LIKE 'sqlite_%' ORDER BY type, name")) {
                    while (r.next()) {
                        md.update((r.getString(1) + "|" + r.getString(2) + "|"
                                + r.getString(3) + "\n").getBytes(StandardCharsets.UTF_8));
                        if ("table".equals(r.getString(1))) {
                            tables.add(r.getString(2));
                        }
                    }
                }

                for (String table : tables) {
                    String quoted = "\"" + table.replace("\"", "\"\"") + "\"";
                    long count = 0;
                    try (ResultSet rows = openRows(s, quoted)) {
                        ResultSetMetaData meta = rows.getMetaData();
                        int columns = meta.getColumnCount();
                        while (rows.next()) {
                            count++;
                            for (int i = 1; i <= columns; i++) {
                                Object value = rows.getObject(i);
                                if (value == null) {
                                    md.update((byte) 0);
                                } else if (value instanceof byte[] bytes) {
                                    md.update((byte) 1);
                                    md.update(bytes);
                                } else {
                                    md.update((byte) 2);
                                    md.update(value.getClass().getSimpleName()
                                            .getBytes(StandardCharsets.UTF_8));
                                    md.update(String.valueOf(value)
                                            .getBytes(StandardCharsets.UTF_8));
                                }
                                md.update((byte) 0x1f);
                            }
                            md.update((byte) 0x1e);
                        }
                    }
                    md.update((table + "#" + count + "\n").getBytes(StandardCharsets.UTF_8));
                }
            }
            return java.util.HexFormat.of().formatHex(md.digest());
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static ResultSet openRows(Statement s, String quotedTable)
            throws SQLException {
        try {
            return s.executeQuery("SELECT * FROM " + quotedTable + " ORDER BY rowid");
        } catch (SQLException withoutRowid) {
            return s.executeQuery("SELECT * FROM " + quotedTable);
        }
    }

    private static Path sibling(Path file, String suffix) {
        return file.resolveSibling(file.getFileName() + suffix);
    }

    private static void deleteQuietly(Path folder) {
        try (var walk = Files.walk(folder)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // Temporary file; nothing more to do.
                }
            });
        } catch (IOException ignored) {
            // Temporary folder; nothing more to do.
        }
    }
}
