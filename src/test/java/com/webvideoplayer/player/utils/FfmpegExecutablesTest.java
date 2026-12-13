package com.webvideoplayer.player.utils;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FfmpegExecutablesTest {

    private static final String KEY = "CINEBOX_FFMPEG_DIR";

    @AfterEach
    void clearProperty() {
        System.clearProperty(KEY);
    }

    @Test
    void fallsBackToBareNamesWhenNoFolderIsConfigured() {
        System.clearProperty(KEY);

        assertEquals("ffmpeg", FfmpegExecutables.ffmpeg());
        assertEquals("ffprobe", FfmpegExecutables.ffprobe());
    }

    @Test
    void usesTheConfiguredFolderWhenTheToolIsThere(@TempDir Path dir)
            throws Exception {
        Files.createFile(dir.resolve("ffmpeg.exe"));
        Files.createFile(dir.resolve("ffprobe.exe"));
        System.setProperty(KEY, dir.toString());

        assertEquals(
                dir.resolve("ffmpeg.exe").toAbsolutePath().toString(),
                FfmpegExecutables.ffmpeg()
        );
        assertTrue(FfmpegExecutables.ffprobe().endsWith("ffprobe.exe"));
    }

    @Test
    void fallsBackWhenTheConfiguredFolderLacksTheTool(@TempDir Path dir) {
        System.setProperty(KEY, dir.toString());

        assertEquals("ffmpeg", FfmpegExecutables.ffmpeg());
    }
}
