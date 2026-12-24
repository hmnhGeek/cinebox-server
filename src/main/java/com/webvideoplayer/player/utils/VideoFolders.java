package com.webvideoplayer.player.utils;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The video files of a videos collection: which ones there are, and what to call them. */
public final class VideoFolders {

    /** Banner pictures live here, not videos. */
    private static final String HERO_FOLDER = "hero_images";

    private static final Set<String> EXTENSIONS = Set.of(
            "mp4", "mkv", "avi", "mov", "webm", "m4v", "ts");

    /** Names that cameras and phones give, such as VID_20240315_183000. */
    private static final Pattern CAMERA_NAME = Pattern.compile(
            "(?i)(?:VID|MOV|PXL|video)?[_-]?(\\d{4})(\\d{2})(\\d{2})[_-](\\d{2})(\\d{2})(\\d{2})\\d*");

    private static final DateTimeFormatter CAMERA_TITLE =
            DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.ENGLISH);

    private VideoFolders() {
    }

    /** {@code complete} is false when something could not be read, so nothing may be removed. */
    public record Scan(List<Path> videos, boolean complete) {
    }

    public static Scan scan(Path root) throws IOException {
        List<Path> videos = new ArrayList<>();
        boolean[] complete = {true};

        // The collection folder itself may be a link; links inside it are not followed.
        Path real = root.toRealPath();

        Files.walkFileTree(real, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                if (dir.equals(real)) {
                    return FileVisitResult.CONTINUE;
                }
                String name = dir.getFileName().toString();
                // Hidden and system folders are left alone. A link (isOther covers Windows
                // junctions) could lead outside the collection or back into it.
                return attrs.isOther() || name.startsWith(".") || name.startsWith("$")
                        || name.equalsIgnoreCase("System Volume Information")
                        || name.equalsIgnoreCase(HERO_FOLDER)
                        ? FileVisitResult.SKIP_SUBTREE
                        : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                if (attrs.isRegularFile() && isVideo(file.getFileName().toString())) {
                    videos.add(root.resolve(real.relativize(file)));
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException error) {
                complete[0] = false;
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path dir, IOException error) {
                if (error != null) {
                    complete[0] = false;
                }
                return FileVisitResult.CONTINUE;
            }
        });

        videos.sort(null);
        return new Scan(videos, complete[0]);
    }

    /** The folder itself and every folder inside it that a scan looks into. */
    public static List<Path> folders(Path root) throws IOException {
        List<Path> folders = new ArrayList<>();
        Files.walkFileTree(root.toRealPath(), new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                if (!folders.isEmpty()
                        && (attrs.isOther() || dir.getFileName().toString().startsWith("."))) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                folders.add(dir);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException error) {
                return FileVisitResult.CONTINUE;
            }
        });
        return folders;
    }

    static boolean isVideo(String fileName) {
        int dot = fileName.lastIndexOf('.');
        // A leading dot is a hidden file, such as the "._name.mp4" files some systems leave.
        return dot > 0 && !fileName.startsWith(".")
                && EXTENSIONS.contains(fileName.substring(dot + 1).toLowerCase(Locale.ROOT));
    }

    /** A readable title from a file name. The file itself is never renamed. */
    public static String titleFor(String fileName) {
        int dot = fileName.lastIndexOf('.');
        String base = dot > 0 ? fileName.substring(0, dot) : fileName;

        Matcher camera = CAMERA_NAME.matcher(base);
        if (camera.matches()) {
            try {
                return LocalDateTime.of(number(camera, 1), number(camera, 2), number(camera, 3),
                        number(camera, 4), number(camera, 5), number(camera, 6))
                        .format(CAMERA_TITLE);
            } catch (DateTimeException notADate) {
                // Just digits that look like a date; use the name as it is.
            }
        }

        // Dots separate words only in names written without spaces.
        String words = base.replace('_', ' ');
        if (!words.contains(" ")) {
            words = words.replace('.', ' ');
        }
        words = words.replaceAll("\\s+", " ").trim();

        if (words.isEmpty()) {
            return base;
        }
        return Character.toUpperCase(words.charAt(0)) + words.substring(1);
    }

    private static int number(Matcher matcher, int group) {
        return Integer.parseInt(matcher.group(group));
    }
}
