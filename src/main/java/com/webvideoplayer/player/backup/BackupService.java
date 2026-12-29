package com.webvideoplayer.player.backup;

import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.FileVisitResult;
import java.nio.file.SimpleFileVisitor;
import com.webvideoplayer.player.db.DatabaseEncryption;
import com.webvideoplayer.player.db.DatabaseKeyStore;
import com.webvideoplayer.player.db.WriteTurns;
import com.webvideoplayer.player.utils.OwnerOnlyFiles;

import javax.sql.DataSource;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Makes a backup file and prepares one to be restored. The restore itself happens at the next
 * start, in {@link RestoreApplier}.
 */
public class BackupService {

    /** Raised only when an older CineBox could not read the new contents. */
    static final int FORMAT = 1;

    private static final int SHORTEST_PASSWORD = 8;
    private static final String MANIFEST = "manifest.properties";
    private static final String LAST_BACKUP = "last-backup.txt";
    private static final String WORK = ".backup-work";

    private final BackupLayout layout;
    private final DataSource dataSource;
    private final WriteTurns turns;
    private final String version;

    public BackupService(BackupLayout layout, DataSource dataSource, WriteTurns turns, String version) {
        this.layout = layout;
        this.dataSource = dataSource;
        this.turns = turns;
        this.version = version;
    }

    /** What a backup says about itself. */
    public record Summary(String createdAt, String appVersion, long movieAndVideoCollections,
                          long photoCollections, long titles, long users) {
    }

    public record Status(String lastBackup, boolean restorePending, boolean restoreFailed) {
    }

    /** A finished backup waiting to be downloaded. */
    public record Made(Path file, String fileName) {
    }

    /** A null password makes a backup anyone holding the file can open. */
    public synchronized Made create(String password) throws IOException {
        if (password != null) {
            requirePassword(password);
        }
        Path work = layout.dataFolder().resolve(WORK);
        // Anything left from an earlier backup that was never downloaded.
        BackupFiles.delete(work);
        Files.createDirectories(work);

        String name = "CineBox-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm"))
                + (password == null ? "-unprotected" : "") + ".cineboxbackup";
        Path target = work.resolve(UUID.randomUUID() + ".cineboxbackup");
        Path snapshot = work.resolve("snapshot.db");

        try {
            Properties manifest = snapshot(snapshot);

            try (ZipOutputStream zip = new ZipOutputStream(
                    BackupCipher.encrypt(Files.newOutputStream(target),
                            password == null ? null : password.toCharArray()))) {
                // The manifest comes first, so a backup can be refused before the rest is unpacked.
                StringWriter text = new StringWriter();
                manifest.store(text, null);
                add(zip, MANIFEST, text.toString().getBytes(StandardCharsets.UTF_8));
                add(zip, "database.db", snapshot);

                if (layout.encrypted()) {
                    add(zip, "database.key",
                            DatabaseKeyStore.load(layout.databaseKeyFile(), false)
                                    .getBytes(StandardCharsets.US_ASCII));
                }
                String imageKey = imageKey();
                if (imageKey != null) {
                    add(zip, "images.key", imageKey.getBytes(StandardCharsets.US_ASCII));
                }
                for (Map.Entry<String, Path> folder : layout.folders().entrySet()) {
                    addFolder(zip, "folders/" + folder.getKey() + "/", folder.getValue());
                }
            }
            OwnerOnlyFiles.restrict(target);
            return new Made(target, name);
        } catch (IOException ex) {
            Files.deleteIfExists(target);
            throw ex;
        } finally {
            Files.deleteIfExists(snapshot);
        }
    }

    public void downloaded() throws IOException {
        Files.writeString(layout.dataFolder().resolve(LAST_BACKUP), Instant.now().toString());
    }

    public Status status() throws IOException {
        Path last = layout.dataFolder().resolve(LAST_BACKUP);
        return new Status(
                Files.isRegularFile(last) ? Files.readString(last).trim() : null,
                Files.isRegularFile(layout.dataFolder().resolve(RestoreApplier.STAGING)
                        .resolve(RestoreApplier.READY)),
                Files.isRegularFile(layout.dataFolder().resolve(RestoreApplier.FAILED)));
    }

    /**
     * Unpacks a backup beside the current data and checks it. Nothing CineBox is using changes;
     * that happens only after {@link #confirm}, at the next start.
     */
    public synchronized Summary prepare(InputStream upload, String password) throws IOException {
        Path staging = layout.dataFolder().resolve(RestoreApplier.STAGING);
        BackupFiles.delete(staging);
        Files.createDirectories(staging);
        boolean ready = false;

        try {
            Properties manifest = null;
            InputStream opened = BackupCipher.decrypt(upload,
                    password == null ? null : password.toCharArray());
            try (ZipInputStream zip = new ZipInputStream(opened)) {
                for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                    if (manifest == null) {
                        if (!MANIFEST.equals(entry.getName())) {
                            throw new BackupException("This backup file is damaged.");
                        }
                        manifest = new Properties();
                        manifest.load(new StringReader(
                                new String(zip.readNBytes(64 * 1024), StandardCharsets.UTF_8)));
                        check(manifest);
                        continue;
                    }
                    unpack(zip, entry.getName(), staging);
                }
                // Reading to the last block proves the file was not cut short.
                opened.transferTo(OutputStream.nullOutputStream());
            }
            if (manifest == null) {
                throw new BackupException("This backup file is empty.");
            }
            verify(staging);
            Files.writeString(staging.resolve("summary.properties"), store(manifest));
            ready = true;
            return summary(manifest);
        } finally {
            if (!ready) {
                BackupFiles.delete(staging);
            }
        }
    }

    public synchronized void confirm() throws IOException {
        Path staging = layout.dataFolder().resolve(RestoreApplier.STAGING);
        if (!Files.isRegularFile(staging.resolve("summary.properties"))) {
            throw new BackupException("Choose a backup file first.");
        }
        Files.deleteIfExists(layout.dataFolder().resolve(RestoreApplier.FAILED));
        Properties manifest = new Properties();
        manifest.load(new StringReader(Files.readString(staging.resolve("summary.properties"))));
        Files.writeString(staging.resolve(RestoreApplier.READY),
                manifest.getProperty("folders", ""), StandardCharsets.UTF_8);
    }

    public synchronized void cancel() throws IOException {
        BackupFiles.delete(layout.dataFolder().resolve(RestoreApplier.STAGING));
    }

    private Properties snapshot(Path target) throws IOException {
        Properties manifest = new Properties();
        manifest.setProperty("format", String.valueOf(FORMAT));
        manifest.setProperty("appVersion", version);
        manifest.setProperty("createdAt", Instant.now().toString());
        manifest.setProperty("encrypted", String.valueOf(layout.encrypted()));
        // What this backup covers, so restoring it later never clears a part added since.
        manifest.setProperty("folders", String.join(",", layout.folders().keySet()));

        turns.take();
        try (Connection c = dataSource.getConnection(); Statement s = c.createStatement()) {
            s.execute("VACUUM INTO '" + target.toString().replace('\\', '/').replace("'", "''") + "'");
            count(s, manifest, "collections", "collections");
            count(s, manifest, "photoCollections", "photo_collections");
            count(s, manifest, "titles", "media_items");
            count(s, manifest, "users", "users");
        } catch (SQLException ex) {
            throw new IOException("Could not copy the database.", ex);
        } finally {
            turns.release();
        }
        return manifest;
    }

    /** A table that does not exist counts as empty, so the summary never stops a backup. */
    private static void count(Statement s, Properties manifest, String key, String table) {
        try (ResultSet r = s.executeQuery("SELECT count(*) FROM " + table)) {
            r.next();
            manifest.setProperty(key, String.valueOf(r.getLong(1)));
        } catch (SQLException missing) {
            manifest.setProperty(key, "0");
        }
    }

    private void check(Properties manifest) throws BackupException {
        if (number(manifest, "format") > FORMAT
                || newer(manifest.getProperty("appVersion", ""), version)) {
            throw new BackupException("This backup was made by a newer CineBox. Update CineBox first.");
        }
        if (Boolean.parseBoolean(manifest.getProperty("encrypted")) != layout.encrypted()) {
            throw new BackupException("This backup's database does not match how this CineBox stores data.");
        }
    }

    static boolean newer(String theirs, String ours) {
        String[] a = theirs.split("[.-]");
        String[] b = ours.split("[.-]");
        for (int i = 0; i < 3; i++) {
            int left = i < a.length && a[i].matches("\\d{1,9}") ? Integer.parseInt(a[i]) : 0;
            int right = i < b.length && b[i].matches("\\d{1,9}") ? Integer.parseInt(b[i]) : 0;
            if (left != right) {
                return left > right;
            }
        }
        return false;
    }

    private void verify(Path staging) throws IOException {
        Path database = staging.resolve("database.db");
        if (!Files.isRegularFile(database)) {
            throw new BackupException("This backup has no database.");
        }
        if (layout.encrypted()) {
            Path keyFile = staging.resolve("database.key");
            if (!Files.isRegularFile(keyFile)) {
                throw new BackupException("This backup has no database key.");
            }
            String key = Files.readString(keyFile).trim();
            if (!key.matches("[0-9a-f]{64}")) {
                throw new BackupException("This backup's database key is damaged.");
            }
            String forced = System.getenv("CINEBOX_DB_KEY");
            if (forced != null && !forced.isBlank() && !forced.trim().equals(key)) {
                throw new BackupException("CINEBOX_DB_KEY is set to a different key. Unset it and try again.");
            }
            DatabaseEncryption.verifyKey(database, key);
        }
        String forcedImages = System.getenv("CINEBOX_PROFILE_KEY");
        Path images = staging.resolve("images.key");
        if (forcedImages != null && !forcedImages.isBlank() && Files.isRegularFile(images)
                && !forcedImages.trim().equals(Files.readString(images).trim())) {
            throw new BackupException("CINEBOX_PROFILE_KEY is set to a different key. Unset it and try again.");
        }
    }

    private void unpack(ZipInputStream zip, String name, Path staging) throws IOException {
        boolean expected = name.equals("database.db") || name.equals("database.key")
                || name.equals("images.key")
                || layout.folders().keySet().stream().anyMatch(f -> name.startsWith("folders/" + f + "/"));
        Path target = staging.resolve(name).normalize();
        // Only the parts listed in the layout, and never outside the one it names.
        boolean inside = !name.startsWith("folders/") || layout.folders().keySet().stream()
                .anyMatch(f -> name.startsWith("folders/" + f + "/")
                        && target.startsWith(staging.resolve("folders").resolve(f)));
        if (!expected || !inside || !target.startsWith(staging) || name.endsWith("/")) {
            throw new BackupException("This backup holds something this CineBox does not expect.");
        }
        Files.createDirectories(target.getParent());
        Files.copy(zip, target);
        if (name.endsWith(".key")) {
            OwnerOnlyFiles.restrict(target);
        }
    }

    private String imageKey() throws IOException {
        String forced = System.getenv("CINEBOX_PROFILE_KEY");
        if (forced != null && !forced.isBlank()) {
            return forced.trim();
        }
        return Files.isRegularFile(layout.imageKeyFile())
                ? Files.readString(layout.imageKeyFile()).trim()
                : null;
    }

    private static void add(ZipOutputStream zip, String name, byte[] content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content);
        zip.closeEntry();
    }

    private static void add(ZipOutputStream zip, String name, Path file) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        Files.copy(file, (OutputStream) zip);
        zip.closeEntry();
    }

    private static void addFolder(ZipOutputStream zip, String prefix, Path folder) throws IOException {
        if (!Files.isDirectory(folder)) {
            return;
        }
        List<Path> files = new ArrayList<>();
        Files.walkFileTree(folder, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes a) {
                // A junction inside would pull whatever it points at into the backup.
                return BackupFiles.isLink(a) ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes a) {
                if (a.isRegularFile()) {
                    files.add(file);
                }
                return FileVisitResult.CONTINUE;
            }
        });
        for (Path file : files) {
            add(zip, prefix + folder.relativize(file).toString().replace('\\', '/'), file);
        }
    }

    private static void requirePassword(String password) throws BackupException {
        if (password == null || password.length() < SHORTEST_PASSWORD) {
            throw new BackupException("Use a backup password of at least " + SHORTEST_PASSWORD + " characters.");
        }
    }

    private static String store(Properties manifest) throws IOException {
        StringWriter text = new StringWriter();
        manifest.store(text, null);
        return text.toString();
    }

    private static long number(Properties manifest, String key) {
        String value = manifest.getProperty(key, "0");
        return value.matches("\\d{1,18}") ? Long.parseLong(value) : 0;
    }

    private static Summary summary(Properties manifest) {
        return new Summary(manifest.getProperty("createdAt"), manifest.getProperty("appVersion"),
                number(manifest, "collections"), number(manifest, "photoCollections"),
                number(manifest, "titles"), number(manifest, "users"));
    }
}
