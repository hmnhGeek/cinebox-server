package com.webvideoplayer.player.backup;

import com.webvideoplayer.player.db.DatabaseEncryption;
import com.webvideoplayer.player.db.WriteTurns;
import com.webvideoplayer.player.entities.Collection;
import com.webvideoplayer.player.repositories.CollectionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import javax.sql.DataSource;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.util.Arrays;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** A backup made from one installation opens in another, and a damaged one changes nothing. */
@SpringBootTest
class BackupRoundTripTest {

    /** Stands for a CineBox that may restore the backup, whatever version wrote it. */
    private static final String AT_LEAST_AS_NEW = "999.0.0";

    private static final Path DIR;
    private static final String PASSWORD = "a long backup password";

    static {
        try {
            DIR = Files.createTempDirectory("cinebox-backup-test");
            Files.createDirectories(DIR.resolve("source"));
        } catch (IOException ex) {
            throw new ExceptionInInitializerError(ex);
        }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("cinebox.database.path", () -> DIR.resolve("source/test.db").toString());
        r.add("cinebox.database.key-file", () -> DIR.resolve("source-keys/db.key").toString());
        r.add("cinebox.person-profiles.storage.root", () -> DIR.resolve("source/person-profiles").toString());
        r.add("cinebox.person-profiles.storage.key-file", () -> DIR.resolve("source-keys/img.key").toString());
        r.add("cinebox.providers.root", () -> DIR.resolve("source/providers").toString());
    }

    @Autowired BackupService backups;
    @Autowired CollectionRepository collections;
    @Autowired DataSource dataSource;

    @Test
    void theLockRefusesWrongPasswordsChangesAndCuts() throws Exception {
        byte[] data = new byte[200_000];
        new Random(1).nextBytes(data);
        ByteArrayOutputStream sealed = new ByteArrayOutputStream();
        try (OutputStream out = BackupCipher.encrypt(sealed, PASSWORD.toCharArray())) {
            out.write(data);
        }
        byte[] file = sealed.toByteArray();

        assertArrayEquals(data, open(file, PASSWORD));
        assertThrows(BackupException.class, () -> open(file, "not the password"));
        assertThrows(BackupException.class, () -> open(Arrays.copyOf(file, file.length - 10), PASSWORD));
        assertThrows(BackupException.class, () -> open(Arrays.copyOf(file, 70_000), PASSWORD));
        byte[] changed = file.clone();
        changed[file.length / 2] ^= 1;
        assertThrows(BackupException.class, () -> open(changed, PASSWORD));
    }

    @Test
    void aBackupWithoutAPasswordOpensWithoutOneAndStillNoticesDamage() throws Exception {
        BackupService.Made made = backups.create(null);
        assertTrue(made.fileName().endsWith("-unprotected.cineboxbackup"));
        byte[] file = Files.readAllBytes(made.file());

        assertDoesNotThrow(() -> open(file, ""));
        assertThrows(BackupException.class, () -> open(Arrays.copyOf(file, file.length - 10), ""));
        byte[] changed = file.clone();
        changed[file.length / 2] ^= 1;
        assertThrows(BackupException.class, () -> open(changed, ""));

        // A protected file still needs its password.
        byte[] locked = Files.readAllBytes(backups.create(PASSWORD).file());
        assertThrows(BackupException.class, () -> open(locked, ""));
        assertThrows(BackupException.class, () -> backups.create(""));

        assertDoesNotThrow(() -> backups.prepare(new ByteArrayInputStream(file), null));
        backups.cancel();
    }

    @Test
    void comparesVersionsByNumber() {
        assertTrue(BackupService.newer("2.10.0", "2.9.0"));
        assertFalse(BackupService.newer("2.0.0", "2.0.0"));
        assertFalse(BackupService.newer("1.9.9", "2.0.0"));
    }

    @Test
    void restoresIntoAnotherInstallationAndKeepsWhatItReplaces() throws Exception {
        collections.save(new Collection(null, "Films", DIR.toString(), "x"));
        Path pictures = DIR.resolve("source/person-profiles/someone");
        Files.createDirectories(pictures);
        Files.writeString(pictures.resolve("profile.cbx"), "a sealed picture");

        Path provider = Files.createDirectories(DIR.resolve("source/providers/sample"));
        Files.writeString(provider.resolve("main.py"), "the program");

        BackupService.Made made = backups.create(PASSWORD);
        byte[] file = Files.readAllBytes(made.file());

        BackupLayout other = new BackupLayout(
                DIR.resolve("target/test.db"), true,
                DIR.resolve("target-keys/db.key"), DIR.resolve("target-keys/img.key"),
                Map.of("person-profiles", DIR.resolve("target/person-profiles")));
        Files.createDirectories(other.database().getParent());
        Files.writeString(other.database(), "what was there before");
        BackupService there = new BackupService(layoutWithAll(other), dataSource, new WriteTurns(), AT_LEAST_AS_NEW);

        // An older CineBox refuses it, and a wrong password leaves nothing behind.
        BackupService older = new BackupService(layoutWithAll(other), dataSource, new WriteTurns(), "1.0.0");
        assertThrows(BackupException.class, () -> older.prepare(new ByteArrayInputStream(file), PASSWORD));
        assertThrows(BackupException.class,
                () -> there.prepare(new ByteArrayInputStream(file), "not the password"));
        assertTrue(Files.notExists(other.database().resolveSibling(".restore-staging")));

        BackupService.Summary summary = there.prepare(new ByteArrayInputStream(file), PASSWORD);
        assertEquals(1, summary.movieAndVideoCollections());

        // Unconfirmed, a start changes nothing.
        RestoreApplier.apply(layoutWithAll(other));
        assertEquals("what was there before", Files.readString(other.database()));

        there.confirm();
        RestoreApplier.apply(layoutWithAll(other));

        String key = Files.readString(other.databaseKeyFile()).trim();
        try (Connection c = DriverManager.getConnection(DatabaseEncryption.encryptedUrl(other.database(), key));
             ResultSet r = c.createStatement().executeQuery("SELECT title FROM collections")) {
            assertTrue(r.next());
            assertEquals("Films", r.getString(1));
        }
        assertEquals("the program", Files.readString(
                other.database().resolveSibling("providers").resolve("sample/main.py")));
        assertEquals("a sealed picture",
                Files.readString(other.folders().get("person-profiles").resolve("someone/profile.cbx")));
        try (var kept = Files.list(other.dataFolder())) {
            Path before = kept.filter(p -> p.getFileName().toString().startsWith("before-restore-"))
                    .findFirst().orElseThrow();
            assertEquals("what was there before", Files.readString(before.resolve("database/test.db")));
        }
    }

    @Test
    void aRestoreThatCannotFinishPutsEverythingBack() throws Exception {
        Path studio = DIR.resolve("source/studio-profiles");
        Files.createDirectories(studio);
        Files.writeString(studio.resolve("banner.cbx"), "a sealed banner");
        byte[] file = Files.readAllBytes(backups.create(PASSWORD).file());

        Path target = Files.createDirectories(DIR.resolve("blocked"));
        Files.writeString(target.resolve("test.db"), "what was there before");
        Files.writeString(target.resolve("not-a-folder"), "in the way");
        var folders = new java.util.LinkedHashMap<String, Path>();
        folders.put("person-profiles", target.resolve("person-profiles"));
        folders.put("studio-profiles", target.resolve("not-a-folder/studio-profiles"));
        BackupLayout layout = new BackupLayout(target.resolve("test.db"), true,
                DIR.resolve("blocked-keys/db.key"), DIR.resolve("blocked-keys/img.key"), folders);

        BackupService there = new BackupService(layout, dataSource, new WriteTurns(), AT_LEAST_AS_NEW);
        there.prepare(new ByteArrayInputStream(file), PASSWORD);
        there.confirm();
        RestoreApplier.apply(layout);

        assertEquals("what was there before", Files.readString(layout.database()));
        assertTrue(Files.notExists(layout.databaseKeyFile()));
        assertTrue(there.status().restoreFailed());
        assertFalse(there.status().restorePending());
    }

    private static BackupLayout layoutWithAll(BackupLayout layout) {
        Path pictures = layout.folders().get("person-profiles");
        var folders = new java.util.LinkedHashMap<String, Path>();
        folders.put("person-profiles", pictures);
        folders.put("studio-profiles", pictures.resolveSibling("studio-profiles"));
        folders.put("user-profiles", pictures.resolveSibling("user-profiles"));
        folders.put("providers", layout.database().resolveSibling("providers"));
        return new BackupLayout(layout.database(), layout.encrypted(), layout.databaseKeyFile(),
                layout.imageKeyFile(), folders);
    }

    private static byte[] open(byte[] file, String password) throws IOException {
        try (InputStream in = BackupCipher.decrypt(new ByteArrayInputStream(file), password.toCharArray())) {
            return in.readAllBytes();
        }
    }
}
