package com.webvideoplayer.player.utils;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs the real ffmpeg on a small generated clip. Skipped when ffmpeg is
 * not installed.
 */
class VideoPreviewIntegrationTest {

    private static boolean available;

    @BeforeAll
    static void checkFfmpeg() {
        available = run(FfmpegExecutables.ffmpeg(), "-version")
                && run(FfmpegExecutables.ffprobe(), "-version");
    }

    private static boolean run(String... command) {
        try {
            Process process = new ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .start();
            process.getInputStream().readAllBytes();

            return process.waitFor(30, TimeUnit.SECONDS)
                    && process.exitValue() == 0;
        } catch (IOException | InterruptedException e) {
            return false;
        }
    }

    private static Path makeClip(Path folder, int seconds) throws Exception {
        Path clip = folder.resolve("Movie.mp4");

        Process process = new ProcessBuilder(
                FfmpegExecutables.ffmpeg(), "-v", "error", "-y",
                "-f", "lavfi", "-i",
                "testsrc=duration=" + seconds + ":size=640x360:rate=12",
                "-pix_fmt", "yuv420p",
                clip.toString()
        ).redirectErrorStream(true).start();

        process.getInputStream().readAllBytes();
        assertEquals(0, process.waitFor());

        return clip;
    }

    @Test
    void createsAValidPreviewAndLeavesNothingElseBehind(@TempDir Path folder)
            throws Exception {
        Assumptions.assumeTrue(available, "ffmpeg is not installed");

        Path clip = makeClip(folder, 40);
        double duration = VideoDurationUtils.getDuration(clip);

        int[] last = {-1};

        Path preview = VideoPreviewUtils.generate(
                clip, folder, duration, 2, 120,
                new PreviewCancellation(), percent -> last[0] = percent
        );

        assertEquals(PreviewFiles.previewPath(folder), preview);
        assertTrue(Files.size(preview) > 0);
        assertEquals(100, last[0]);
        assertFalse(Files.exists(PreviewFiles.tempPath(folder)));

        double previewLength = VideoDurationUtils.getDuration(preview);

        assertTrue(previewLength > 7 && previewLength < 11,
                "preview length was " + previewLength);
        assertTrue(Files.exists(clip), "the movie must be untouched");
    }

    @Test
    void anExistingPreviewIsNeverOverwritten(@TempDir Path folder)
            throws Exception {
        Assumptions.assumeTrue(available, "ffmpeg is not installed");

        Path clip = makeClip(folder, 40);
        Path existing = folder.resolve("preview.mp4");
        Files.write(existing, new byte[]{9, 9, 9});

        VideoPreviewUtils.generate(
                clip, folder, 40, 2, 120,
                new PreviewCancellation(), percent -> { }
        );

        assertEquals(3, Files.size(existing));
        assertFalse(Files.exists(PreviewFiles.tempPath(folder)));
    }

    @Test
    void anUnreadableVideoFailsCleanly(@TempDir Path folder) throws Exception {
        Assumptions.assumeTrue(available, "ffmpeg is not installed");

        Path broken = folder.resolve("Movie.mkv");
        Files.write(broken, "not a video".getBytes());

        assertThrows(IOException.class, () -> VideoPreviewUtils.generate(
                broken, folder, 600, 2, 120,
                new PreviewCancellation(), percent -> { }
        ));

        assertFalse(Files.exists(PreviewFiles.previewPath(folder)));
        assertFalse(Files.exists(PreviewFiles.tempPath(folder)));
        assertTrue(Files.exists(broken), "the movie must be untouched");
    }

    @Test
    void aCancelledRunLeavesNoFiles(@TempDir Path folder) throws Exception {
        Assumptions.assumeTrue(available, "ffmpeg is not installed");

        Path clip = makeClip(folder, 40);
        PreviewCancellation cancellation = new PreviewCancellation();
        cancellation.cancel();

        assertThrows(IOException.class, () -> VideoPreviewUtils.generate(
                clip, folder, 40, 2, 120, cancellation, percent -> { }
        ));

        assertFalse(Files.exists(PreviewFiles.previewPath(folder)));
        assertFalse(Files.exists(PreviewFiles.tempPath(folder)));
    }

    @Test
    void anEmptyLeftoverPreviewIsReplaced(@TempDir Path folder)
            throws Exception {
        Assumptions.assumeTrue(available, "ffmpeg is not installed");

        Path clip = makeClip(folder, 40);
        Files.createFile(folder.resolve("preview.mp4"));

        VideoPreviewUtils.generate(
                clip, folder, 40, 2, 120,
                new PreviewCancellation(), percent -> { }
        );

        assertTrue(Files.size(folder.resolve("preview.mp4")) > 0);
    }
}
