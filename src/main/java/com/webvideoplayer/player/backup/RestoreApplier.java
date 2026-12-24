package com.webvideoplayer.player.backup;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationEnvironmentPreparedEvent;
import org.springframework.context.ApplicationListener;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;

/**
 * Puts a prepared restore in place while CineBox is starting, before anything has the database
 * open. The data it replaces is moved aside, not deleted, and if any step fails everything is
 * moved back.
 */
public class RestoreApplier implements ApplicationListener<ApplicationEnvironmentPreparedEvent> {

    static final String STAGING = ".restore-staging";
    static final String READY = "ready";
    static final String RESTORED = ".restored";
    static final String FAILED = ".restore-failed";

    private static final Logger log = LoggerFactory.getLogger(RestoreApplier.class);

    @Override
    public void onApplicationEvent(ApplicationEnvironmentPreparedEvent event) {
        apply(BackupLayout.from(event.getEnvironment()));
    }

    private record Moved(Path from, Path to) {
    }

    static void apply(BackupLayout layout) {
        Path staging = layout.dataFolder().resolve(STAGING);
        if (!Files.isRegularFile(staging.resolve(READY))) {
            return;
        }

        String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        Path keptData = layout.dataFolder().resolve("before-restore-" + stamp);
        Deque<Moved> moved = new ArrayDeque<>();

        try {
            List<String> folders = List.of(Files.readString(staging.resolve(READY),
                    StandardCharsets.UTF_8).split(","));

            for (String suffix : new String[]{"", "-wal", "-shm"}) {
                Path file = layout.database().resolveSibling(layout.database().getFileName() + suffix);
                aside(file, keptData.resolve("database").resolve(file.getFileName()), moved);
            }
            move(staging.resolve("database.db"), layout.database(), moved);

            replaceKey(staging.resolve("database.key"), layout.databaseKeyFile(), stamp, moved);
            replaceKey(staging.resolve("images.key"), layout.imageKeyFile(), stamp, moved);

            for (Map.Entry<String, Path> folder : layout.folders().entrySet()) {
                // A part an older backup does not know about is left as it is.
                if (!folders.contains(folder.getKey())) {
                    continue;
                }
                // A backup with nothing for this folder leaves it: the folder is still needed.
                Path restored = staging.resolve("folders").resolve(folder.getKey());
                if (Files.isDirectory(restored)) {
                    aside(folder.getValue(), keptData.resolve(folder.getKey()), moved);
                    move(restored, folder.getValue(), moved);
                }
            }

            BackupFiles.delete(staging);
            Files.writeString(layout.dataFolder().resolve(RESTORED), stamp, StandardCharsets.UTF_8);
            log.warn("Restored from a backup. The data it replaced is in {}", keptData);
        } catch (IOException | RuntimeException failure) {
            log.error("The restore could not be applied; your data is being put back.", failure);
            while (!moved.isEmpty()) {
                Moved step = moved.pop();
                try {
                    BackupFiles.move(step.to(), step.from());
                } catch (IOException stuck) {
                    log.error("Could not move {} back to {}", step.to(), step.from(), stuck);
                }
            }
            try {
                Files.deleteIfExists(staging.resolve(READY));
                Files.writeString(layout.dataFolder().resolve(FAILED), stamp, StandardCharsets.UTF_8);
            } catch (IOException ignored) {
                // Nothing more can be recorded; the log has it.
            }
        }
    }

    private static void replaceKey(Path staged, Path keyFile, String stamp, Deque<Moved> moved)
            throws IOException {
        if (!Files.isRegularFile(staged)) {
            return;
        }
        // Old keys stay with the other keys, never beside the database.
        aside(keyFile, keyFile.resolveSibling("before-restore-" + stamp).resolve(keyFile.getFileName()), moved);
        move(staged, keyFile, moved);
    }

    private static void aside(Path current, Path keep, Deque<Moved> moved) throws IOException {
        if (Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
            move(current, keep, moved);
        }
    }

    private static void move(Path from, Path to, Deque<Moved> moved) throws IOException {
        BackupFiles.move(from, to);
        moved.push(new Moved(from, to));
    }
}
