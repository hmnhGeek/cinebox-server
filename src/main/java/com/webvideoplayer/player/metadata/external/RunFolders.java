package com.webvideoplayer.player.metadata.external;

import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Map;

/**
 * The short-lived, readable copies of uploaded providers. These folders are the only
 * thing this code deletes. A provider could leave a link or junction in its copy that
 * points at the user's files, so a link is removed itself and never entered.
 */
@Slf4j
final class RunFolders {

    private static final String PREFIX = "run-";

    private final Path root;

    RunFolders(Path root) {
        this.root = root.toAbsolutePath().normalize();
    }

    Path create(Map<String, byte[]> files) throws IOException {
        Files.createDirectories(root);
        Path folder = Files.createTempDirectory(root, PREFIX);

        for (Map.Entry<String, byte[]> file : files.entrySet()) {
            Path target = folder.resolve(file.getKey()).normalize();
            if (!target.startsWith(folder)) {
                throw new IOException("A file would land outside the provider's folder");
            }
            Files.createDirectories(target.getParent());
            Files.write(target, file.getValue());
        }

        return folder;
    }

    /** Copies left by a CineBox that was stopped mid-call. */
    void removeLeftovers() {
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try (DirectoryStream<Path> folders = Files.newDirectoryStream(root, PREFIX + "*")) {
            folders.forEach(this::remove);
        } catch (IOException e) {
            log.warn("Old provider copies could not be listed: {}", e.toString());
        }
    }

    void remove(Path folder) {
        Path target = folder.toAbsolutePath().normalize();

        if (!root.equals(target.getParent()) || !target.getFileName().toString().startsWith(PREFIX)) {
            throw new IllegalArgumentException("Not a provider copy: " + target);
        }

        try {
            Files.walkFileTree(target, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attributes)
                        throws IOException {
                    // A Windows junction is neither a link nor an ordinary folder.
                    if (attributes.isSymbolicLink() || attributes.isOther()) {
                        Files.delete(dir);
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attributes)
                        throws IOException {
                    Files.delete(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path dir, IOException failure)
                        throws IOException {
                    Files.delete(dir);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            log.warn("A provider copy could not be removed: {}", e.toString());
        }
    }
}
