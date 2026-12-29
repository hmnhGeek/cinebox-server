package com.webvideoplayer.player.metadata.external;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Reads a provider's .zip in memory. A name that could land outside the folder it is
 * unpacked into is refused, as is anything larger than a provider has reason to be.
 */
final class ProviderZip {

    static final int MOST_ZIP_BYTES = 10 * 1024 * 1024;
    private static final int MOST_FILES = 500;
    private static final int MOST_BYTES = 50 * 1024 * 1024;

    private static final Pattern BAD_NAME =
            Pattern.compile(".*[<>:\"|?*\\p{Cntrl}].*|.*[. ]|(?i)(con|prn|aux|nul|com\\d|lpt\\d)(\\..*)?");
    /* Left behind by archivers and interpreters; never part of a provider. */
    private static final Set<String> IGNORED = Set.of("__MACOSX", "__pycache__", ".DS_Store", "Thumbs.db");

    private ProviderZip() {
    }

    static class Invalid extends IOException {
        Invalid(String message) {
            super(message);
        }
    }

    /**
     * The files by relative path, with "/". Zipping a folder wraps everything in it,
     * so a single outer folder around provider.json is taken off.
     */
    static Map<String, byte[]> read(byte[] zip) throws IOException {
        if (zip.length > MOST_ZIP_BYTES) {
            throw new Invalid("A provider package may be at most 10 MB");
        }

        Map<String, byte[]> files = new LinkedHashMap<>();
        Set<String> names = new LinkedHashSet<>();
        int total = 0;

        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
                if (entry.isDirectory()) {
                    continue;
                }
                List<String> parts = List.of(entry.getName().replace('\\', '/').split("/", -1));
                if (parts.stream().anyMatch(IGNORED::contains)) {
                    continue;
                }
                if (parts.stream().anyMatch(p -> p.isEmpty() || p.equals(".") || p.equals("..")
                        || BAD_NAME.matcher(p).matches())) {
                    throw new Invalid("The package holds a file name that isn't allowed");
                }
                String name = String.join("/", parts);
                if (!names.add(name.toLowerCase(Locale.ROOT)) || files.size() >= MOST_FILES) {
                    throw new Invalid("The package holds too many or repeated files");
                }
                byte[] bytes = in.readNBytes(MOST_BYTES - total + 1);
                total += bytes.length;
                if (total > MOST_BYTES) {
                    throw new Invalid("The package unpacks to more than 50 MB");
                }
                files.put(name, bytes);
            }
        }

        if (!files.containsKey(ProviderManifest.FILE_NAME)) {
            List<String> manifests = files.keySet().stream()
                    .filter(n -> n.endsWith("/" + ProviderManifest.FILE_NAME)
                            && n.indexOf('/') == n.lastIndexOf('/'))
                    .toList();
            if (manifests.size() != 1) {
                throw new Invalid("The .zip has no provider.json in it");
            }
            String outer = manifests.getFirst().substring(0, manifests.getFirst().indexOf('/') + 1);
            Map<String, byte[]> inner = new LinkedHashMap<>();
            files.forEach((name, bytes) -> {
                if (name.startsWith(outer)) {
                    inner.put(name.substring(outer.length()), bytes);
                }
            });
            return inner;
        }

        return files;
    }

    static String fingerprint(byte[] zip) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(zip));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
