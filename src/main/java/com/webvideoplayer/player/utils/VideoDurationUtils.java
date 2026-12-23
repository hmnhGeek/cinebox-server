package com.webvideoplayer.player.utils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public final class VideoDurationUtils {

    private static final Duration LIMIT = Duration.ofSeconds(60);

    private VideoDurationUtils() {
    }

    public static double getDuration(
            Path videoPath
    ) throws IOException, InterruptedException {

        String output = run(
                List.of(
                        FfmpegExecutables.ffprobe(),
                        "-v",
                        "error",
                        "-show_entries",
                        "format=duration",
                        "-of",
                        "default=noprint_wrappers=1:nokey=1",
                        videoPath.toString()
                ),
                LIMIT,
                videoPath
        );

        if (output.isEmpty()) {
            throw new IOException(
                    "ffprobe returned an empty duration for: " + videoPath
            );
        }

        try {
            double duration = Double.parseDouble(output);

            if (!Double.isFinite(duration) || duration < 0) {
                throw new IOException(
                        "Invalid video duration returned by ffprobe for: "
                                + videoPath
                );
            }

            return duration;

        } catch (NumberFormatException e) {
            throw new IOException(
                    "Invalid duration returned by ffprobe for: "
                            + videoPath + ". Output: " + output,
                    e
            );
        }
    }

    /** What the program printed. It is stopped, and this fails, if it runs longer than the limit. */
    static String run(List<String> command, Duration limit, Path video)
            throws IOException, InterruptedException {

        Process process = new ProcessBuilder(command)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();

        // Read on its own thread: reading here would wait for as long as the program runs.
        CompletableFuture<byte[]> printed = new CompletableFuture<>();
        Thread.ofVirtual().start(() -> {
            try {
                printed.complete(process.getInputStream().readAllBytes());
            } catch (IOException e) {
                printed.completeExceptionally(e);
            }
        });

        try {
            if (!process.waitFor(limit.toMillis(), TimeUnit.MILLISECONDS)) {
                throw new IOException("ffprobe took too long for: " + video);
            }

            if (process.exitValue() != 0) {
                throw new IOException("ffprobe failed for: " + video);
            }

            return new String(printed.get(10, TimeUnit.SECONDS), StandardCharsets.UTF_8).trim();
        } catch (ExecutionException | TimeoutException e) {
            throw new IOException("ffprobe failed for: " + video, e);
        } finally {
            // Only the ffprobe started above, and only if it is still running.
            process.destroyForcibly();
        }
    }
}
