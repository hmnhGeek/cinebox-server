package com.webvideoplayer.player.backup;

import com.webvideoplayer.player.db.DatabaseKeyStore;
import org.springframework.core.env.Environment;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Everything a backup holds, and where it lives. This is the one list: something new that
 * CineBox keeps outside the database is added to {@link #folders} and is then backed up and
 * restored. The database is copied whole, so new tables need nothing here.
 */
public record BackupLayout(
        Path database,
        boolean encrypted,
        Path databaseKeyFile,
        Path imageKeyFile,
        Map<String, Path> folders
) {

    public static BackupLayout from(Environment environment) {
        Path database = path(environment.getProperty("cinebox.database.path", "./data/cinebox.db"));
        boolean encrypted = !"off".equalsIgnoreCase(
                environment.getProperty("cinebox.database.encryption", "on").trim());

        String dbKey = environment.getProperty("cinebox.database.key-file", "");
        String imageKey = environment.getProperty("cinebox.person-profiles.storage.key-file", "");
        Path pictures = path(environment.getProperty(
                "cinebox.person-profiles.storage.root", "./data/person-profiles"));

        Map<String, Path> folders = new LinkedHashMap<>();
        folders.put("person-profiles", pictures);
        folders.put("studio-profiles", pictures.resolveSibling("studio-profiles"));
        folders.put("user-profiles", pictures.resolveSibling("user-profiles"));
        folders.put("wishlist-profiles", pictures.resolveSibling("wishlist-profiles"));
        // Programs the user added; what they cache ("provider-data") is left out.
        folders.put("providers", path(environment.getProperty(
                "cinebox.providers.root", "./data/providers")));

        return new BackupLayout(database, encrypted,
                dbKey.isBlank() ? DatabaseKeyStore.defaultKeyFile() : path(dbKey),
                imageKey.isBlank()
                        ? path(Path.of(System.getProperty("user.home"), ".cinebox",
                                "profile-images.key").toString())
                        : path(imageKey),
                folders);
    }

    /** Where backups are built and restores are prepared: beside the database, never in media. */
    public Path dataFolder() {
        return database.getParent();
    }

    private static Path path(String value) {
        return Path.of(value).toAbsolutePath().normalize();
    }
}
