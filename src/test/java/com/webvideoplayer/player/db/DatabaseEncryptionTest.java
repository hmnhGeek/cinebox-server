package com.webvideoplayer.player.db;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Arrays;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class DatabaseEncryptionTest {

    private static final String KEY =
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    @TempDir
    Path temp;

    private Path makePlainDb(Path file) throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + file.toString().replace('\\', '/'));
             Statement s = c.createStatement()) {
            s.execute("create table person(id text primary key, name text, photo blob, n real)");
            s.execute("create index idx_name on person(name)");
            s.execute("insert into person values('a','Ünï cødé ✓', x'00ff10', 1.5),('b',null,null,2)");
            s.execute("PRAGMA user_version=7");
        }
        return file;
    }

    private String snapshot(String url) throws Exception {
        try (Connection c = DriverManager.getConnection(url)) {
            return DatabaseEncryption.fingerprint(c);
        }
    }

    @Test
    void convertsKeepsDataIdenticalAndHidesContent() throws Exception {
        Path db = makePlainDb(temp.resolve("cinebox.db"));
        String before = snapshot("jdbc:sqlite:" + db.toString().replace('\\', '/'));
        byte[] originalBytes = Files.readAllBytes(db);

        Path backup = DatabaseEncryption.convertPlainToEncrypted(db, KEY);

        // Original is preserved byte for byte, only renamed.
        assertArrayEquals(originalBytes, Files.readAllBytes(backup));

        // New file is not a plain SQLite file and leaks nothing.
        assertEquals(DatabaseEncryption.State.ENCRYPTED, DatabaseEncryption.detect(db));
        String raw = new String(Files.readAllBytes(db), StandardCharsets.ISO_8859_1);
        assertFalse(raw.contains("SQLite format"));
        assertFalse(raw.contains("person"));

        // Same schema and rows once opened with the key.
        assertEquals(before, snapshot(DatabaseEncryption.encryptedUrl(db, KEY)));
        DatabaseEncryption.verifyKey(db, KEY);

        // No temp folders left behind.
        try (Stream<Path> files = Files.list(temp)) {
            assertTrue(files.noneMatch(p -> p.getFileName().toString().startsWith(".encrypt-")));
        }
    }

    @Test
    void wrongKeyAndNoKeyCannotOpen() throws Exception {
        Path db = makePlainDb(temp.resolve("cinebox.db"));
        DatabaseEncryption.convertPlainToEncrypted(db, KEY);

        String wrong = "f".repeat(64);
        assertThrows(IOException.class, () -> DatabaseEncryption.verifyKey(db, wrong));
        assertThrows(Exception.class, () -> {
            try (Connection c = DriverManager.getConnection(
                    "jdbc:sqlite:" + db.toString().replace('\\', '/'));
                 Statement s = c.createStatement();
                 ResultSet r = s.executeQuery("select count(*) from person")) {
                r.next();
            }
        });
    }

    @Test
    void newDatabaseIsCreatedEncrypted() throws Exception {
        Path db = temp.resolve("fresh.db");
        try (Connection c = DriverManager.getConnection(DatabaseEncryption.encryptedUrl(db, KEY));
             Statement s = c.createStatement()) {
            s.execute("create table t(x text)");
            s.execute("insert into t values('secret-value')");
        }
        assertEquals(DatabaseEncryption.State.ENCRYPTED, DatabaseEncryption.detect(db));
        assertFalse(new String(Files.readAllBytes(db), StandardCharsets.ISO_8859_1)
                .contains("secret-value"));
    }

    @Test
    void exportGivesPlainCopyAndLeavesLiveDbEncrypted() throws Exception {
        Path db = makePlainDb(temp.resolve("cinebox.db"));
        DatabaseEncryption.convertPlainToEncrypted(db, KEY);
        byte[] liveBefore = Files.readAllBytes(db);

        Path out = temp.resolve("inspect.db");
        DatabaseEncryption.exportPlainCopy(db, KEY, out);

        assertEquals(DatabaseEncryption.State.PLAIN, DatabaseEncryption.detect(out));
        assertEquals(snapshot(DatabaseEncryption.encryptedUrl(db, KEY)),
                snapshot("jdbc:sqlite:" + out.toString().replace('\\', '/')));
        assertArrayEquals(liveBefore, Files.readAllBytes(db));
        assertThrows(IOException.class,
                () -> DatabaseEncryption.exportPlainCopy(db, KEY, out));
    }

    @Test
    void keyStoreCreatesOnlyWhenAllowedAndRejectsBadKeys() throws Exception {
        Path file = temp.resolve("keys").resolve("db.key");
        assertThrows(IOException.class, () -> DatabaseKeyStore.load(file, false));
        assertFalse(Files.exists(file));

        String created = DatabaseKeyStore.load(file, true);
        assertEquals(64, created.length());
        assertEquals(created, DatabaseKeyStore.load(file, false));

        Files.writeString(file, "not-a-key");
        assertThrows(IOException.class, () -> DatabaseKeyStore.load(file, false));
    }

    @Test
    void pendingWalDataIsNotLostInConversion() throws Exception {
        Path db = temp.resolve("wal.db");
        String url = "jdbc:sqlite:" + db.toString().replace('\\', '/');
        Connection keepOpen = DriverManager.getConnection(url);
        try (Statement s = keepOpen.createStatement()) {
            s.execute("PRAGMA journal_mode=WAL");
            s.execute("create table t(x text)");
            s.execute("insert into t values('in-wal')");
            // Keep the connection open so the -wal file is not checkpointed.
            Path copyDir = Files.createDirectory(temp.resolve("snap"));
            Path snapDb = copyDir.resolve("wal.db");
            Files.copy(db, snapDb);
            if (Files.exists(temp.resolve("wal.db-wal"))) {
                Files.copy(temp.resolve("wal.db-wal"), copyDir.resolve("wal.db-wal"));
            }
            DatabaseEncryption.convertPlainToEncrypted(snapDb, KEY);
            try (Connection c = DriverManager.getConnection(
                    DatabaseEncryption.encryptedUrl(snapDb, KEY));
                 Statement q = c.createStatement();
                 ResultSet r = q.executeQuery("select x from t")) {
                assertTrue(r.next());
                assertEquals("in-wal", r.getString(1));
            }
        } finally {
            keepOpen.close();
        }
    }

    @Test
    void detectsStates() throws Exception {
        assertEquals(DatabaseEncryption.State.MISSING, DatabaseEncryption.detect(temp.resolve("none.db")));
        Path empty = Files.createFile(temp.resolve("empty.db"));
        assertEquals(DatabaseEncryption.State.MISSING, DatabaseEncryption.detect(empty));
        Path plain = makePlainDb(temp.resolve("p.db"));
        assertEquals(DatabaseEncryption.State.PLAIN, DatabaseEncryption.detect(plain));
        assertTrue(Arrays.equals("SQLite format 3\0".getBytes(),
                Arrays.copyOf(Files.readAllBytes(plain), 16)));
    }
}
