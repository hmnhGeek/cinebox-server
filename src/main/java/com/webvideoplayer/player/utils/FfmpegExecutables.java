package com.webvideoplayer.player.utils;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Resolves the FFmpeg command-line tools.
 *
 * <p>If the {@code CINEBOX_FFMPEG_DIR} system property (or environment
 * variable) points at a folder that contains the tool, that copy is used.
 * Otherwise the bare command name is returned and the operating system
 * looks it up on {@code PATH}, which is the behaviour for a development
 * setup.</p>
 */
public final class FfmpegExecutables {

    private static final String DIR_KEY = "CINEBOX_FFMPEG_DIR";

    private FfmpegExecutables() {
    }

    public static String ffmpeg() {
        return resolve("ffmpeg");
    }

    public static String ffprobe() {
        return resolve("ffprobe");
    }

    private static String resolve(String tool) {
        String dir = System.getProperty(DIR_KEY);

        if (dir == null || dir.isBlank()) {
            dir = System.getenv(DIR_KEY);
        }

        if (dir == null || dir.isBlank()) {
            return tool;
        }

        Path folder = Path.of(dir.trim());

        for (String name : new String[]{tool + ".exe", tool}) {
            Path candidate = folder.resolve(name);

            if (Files.isRegularFile(candidate)) {
                return candidate.toAbsolutePath().toString();
            }
        }

        return tool;
    }
}
