package com.webvideoplayer.player.metadata.external;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/**
 * A fingerprint of a provider's folder, so that an approval holds only for the
 * files that were approved. It only reads.
 */
final class ProviderFiles {

    private static final int MOST_FILES = 500;
    private static final long MOST_BYTES = 50L * 1024 * 1024;

    private ProviderFiles() {
    }

    /** SHA-256 over every file's relative path and content. Links are refused. */
    static String fingerprint(Path folder) throws IOException {
        List<Path> files = new ArrayList<>();
        long[] bytes = {0};

        Files.walkFileTree(folder, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attributes)
                    throws IOException {
                // A Windows junction is neither a link nor an ordinary folder.
                if (attributes.isSymbolicLink() || attributes.isOther()) {
                    throw new IOException("A provider folder may not contain links");
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes)
                    throws IOException {
                if (!attributes.isRegularFile()) {
                    throw new IOException("A provider folder may not contain links");
                }
                files.add(file);
                bytes[0] += attributes.size();
                if (files.size() > MOST_FILES || bytes[0] > MOST_BYTES) {
                    throw new IOException("A provider folder may hold at most "
                            + MOST_FILES + " files and 50 MB");
                }
                return FileVisitResult.CONTINUE;
            }
        });

        files.sort((a, b) -> name(folder, a).compareTo(name(folder, b)));

        try {
            MessageDigest all = MessageDigest.getInstance("SHA-256");

            for (Path file : files) {
                MessageDigest one = MessageDigest.getInstance("SHA-256");
                try (InputStream in = Files.newInputStream(file)) {
                    byte[] buffer = new byte[8192];
                    for (int read = in.read(buffer); read > 0; read = in.read(buffer)) {
                        one.update(buffer, 0, read);
                    }
                }
                all.update(name(folder, file).getBytes(StandardCharsets.UTF_8));
                all.update((byte) 0);
                all.update(one.digest());
            }

            return HexFormat.of().formatHex(all.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String name(Path folder, Path file) {
        return folder.relativize(file).toString().replace('\\', '/');
    }
}
