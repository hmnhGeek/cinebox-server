package com.webvideoplayer.player.utils;

import lombok.extern.slf4j.Slf4j;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;

/**
 * Builds the short hover preview for a movie.
 *
 * <p>The preview is a few three-second clips taken from across the film.
 * Each clip is located with a fast seek on its own input, so ffmpeg only
 * decodes the few seconds it needs instead of the whole film.</p>
 *
 * <p>The result is written to a temporary file next to the movie, checked,
 * and only then renamed to {@code preview.mp4}. A failed, cancelled or
 * timed-out run therefore never leaves a half-written preview behind.</p>
 */
@Slf4j
public final class VideoPreviewUtils {

    public static final int SEGMENT_SECONDS = 3;
    public static final int MIN_SEGMENTS = 3;
    public static final int MAX_SEGMENTS = 8;

    private static final int ERROR_LINES_KEPT = 12;
    private static final double MIN_VALID_SECONDS = 1.0;

    private static final ScheduledExecutorService WATCHDOG =
            Executors.newSingleThreadScheduledExecutor(task -> {
                Thread thread = new Thread(task, "preview-watchdog");
                thread.setDaemon(true);
                return thread;
            });

    private VideoPreviewUtils() {
    }

    /**
     * Start times of the clips, spread evenly with a small margin at both
     * ends. A video too short for that gets one clip from the start.
     */
    public static List<Double> planTimestamps(double durationSeconds) {

        List<Double> timestamps = new ArrayList<>();

        if (!Double.isFinite(durationSeconds) || durationSeconds <= 0) {
            return timestamps;
        }

        int segmentCount = Math.min(
                MAX_SEGMENTS,
                Math.max(MIN_SEGMENTS, (int) (durationSeconds / 300))
        );

        double margin = Math.min(10, durationSeconds * 0.02);
        double usable = durationSeconds - margin * 2 - SEGMENT_SECONDS;

        // Never take more clips than fit without overlapping each other.
        if (usable > 0) {
            segmentCount = Math.min(
                    segmentCount,
                    (int) (usable / SEGMENT_SECONDS) + 1
            );
        }

        if (usable <= 0 || segmentCount < 2) {
            timestamps.add(0.0);
            return timestamps;
        }

        for (int i = 0; i < segmentCount; i++) {
            timestamps.add(margin + usable * i / (segmentCount - 1));
        }

        return timestamps;
    }

    /**
     * The ffmpeg command line. Each clip is a separate fast-seeked input,
     * scaled and joined in one filter graph.
     */
    public static List<String> buildCommand(
            String ffmpeg,
            Path video,
            List<Double> timestamps,
            Path output,
            int threads
    ) {

        List<String> command = new ArrayList<>();

        command.add(ffmpeg);
        command.add("-hide_banner");
        command.add("-nostdin");
        command.add("-y");
        command.add("-v");
        command.add("error");

        for (double start : timestamps) {
            command.add("-ss");
            command.add(String.format(Locale.ROOT, "%.3f", start));
            command.add("-t");
            command.add(String.valueOf(SEGMENT_SECONDS));
            command.add("-i");
            command.add(video.toString());
        }

        StringBuilder filter = new StringBuilder();

        for (int i = 0; i < timestamps.size(); i++) {
            filter.append("[").append(i).append(":v:0]")
                    .append("scale=640:-2,setsar=1,format=yuv420p")
                    .append("[v").append(i).append("];");
        }

        for (int i = 0; i < timestamps.size(); i++) {
            filter.append("[v").append(i).append("]");
        }

        filter.append("concat=n=")
                .append(timestamps.size())
                .append(":v=1:a=0[outv]");

        command.add("-filter_complex");
        command.add(filter.toString());
        command.add("-map");
        command.add("[outv]");
        command.add("-an");
        command.add("-sn");
        command.add("-dn");
        command.add("-c:v");
        command.add("libx264");
        command.add("-preset");
        command.add("veryfast");
        command.add("-crf");
        command.add("28");
        command.add("-pix_fmt");
        command.add("yuv420p");
        command.add("-movflags");
        command.add("+faststart");

        if (threads > 0) {
            command.add("-threads");
            command.add(String.valueOf(threads));
        }

        command.add("-f");
        command.add("mp4");
        command.add("-progress");
        command.add("pipe:1");
        command.add("-nostats");
        command.add(output.toString());

        return command;
    }

    /**
     * Creates {@code preview.mp4} in the movie's folder.
     *
     * @return the preview path
     * @throws IOException when ffmpeg fails, times out, is cancelled, or
     *                     produces an unusable file
     */
    public static Path generate(
            Path video,
            Path movieFolder,
            double durationSeconds,
            int threads,
            long timeoutSeconds,
            PreviewCancellation cancellation,
            IntConsumer progressListener
    ) throws IOException, InterruptedException {

        if (!Files.isDirectory(movieFolder)) {
            throw new IOException("The movie folder is not available.");
        }

        Path finalPath = PreviewFiles.previewPath(movieFolder);

        if (PreviewFiles.hasUsablePreview(movieFolder)) {
            return finalPath;
        }

        return encode(video, movieFolder, finalPath, PreviewFiles.tempPath(movieFolder),
                durationSeconds, threads, timeoutSeconds, cancellation, progressListener);
    }

    /** Creates the preview of one video in a videos collection, in a hidden folder beside it. */
    public static Path generateBeside(
            Path video,
            double durationSeconds,
            int threads,
            long timeoutSeconds,
            PreviewCancellation cancellation,
            IntConsumer progressListener
    ) throws IOException, InterruptedException {

        Path finalPath = PreviewFiles.videoPreviewPath(video);

        if (PreviewFiles.isUsableFile(finalPath)) {
            return finalPath;
        }

        Path folder = finalPath.getParent();

        if (Files.isSymbolicLink(folder)) {
            throw new IOException("The preview folder is a link.");
        }

        Files.createDirectories(folder);

        return encode(video, folder, finalPath,
                folder.resolve(finalPath.getFileName() + ".part"),
                durationSeconds, threads, timeoutSeconds, cancellation, progressListener);
    }

    private static Path encode(
            Path video,
            Path movieFolder,
            Path finalPath,
            Path tempPath,
            double durationSeconds,
            int threads,
            long timeoutSeconds,
            PreviewCancellation cancellation,
            IntConsumer progressListener
    ) throws IOException, InterruptedException {

        List<Double> timestamps = planTimestamps(durationSeconds);

        if (timestamps.isEmpty()) {
            throw new IOException("The video length could not be read.");
        }

        if (!Files.isWritable(movieFolder)) {
            throw new IOException("The movie folder is read-only.");
        }

        long freeBytes = Files.getFileStore(movieFolder).getUsableSpace();

        if (freeBytes < 64L * 1024 * 1024) {
            throw new IOException("Not enough free disk space.");
        }

        // A leftover from an earlier interrupted run of this same code.
        Files.deleteIfExists(tempPath);

        List<String> command = buildCommand(
                FfmpegExecutables.ffmpeg(),
                video,
                timestamps,
                tempPath,
                threads
        );

        long totalMicros =
                (long) timestamps.size() * SEGMENT_SECONDS * 1_000_000L;

        Deque<String> errorLines = new ArrayDeque<>();
        ScheduledFuture<?> timeout = null;
        boolean success = false;

        try {
            log.info("Creating preview for {}", video);

            Process process = new ProcessBuilder(command)
                    .redirectErrorStream(false)
                    .start();

            cancellation.attach(process);

            timeout = WATCHDOG.schedule(
                    cancellation::timeOut,
                    timeoutSeconds,
                    TimeUnit.SECONDS
            );

            CompletableFuture<Void> errors = CompletableFuture.runAsync(
                    () -> drain(process, errorLines)
            );

            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(
                            process.getInputStream(),
                            StandardCharsets.UTF_8
                    ))) {

                String line;

                while ((line = reader.readLine()) != null) {
                    int percent = parseProgress(line, totalMicros);

                    if (percent >= 0) {
                        progressListener.accept(percent);
                    }
                }
            } catch (IOException ignored) {
                // The stream closes when the process is destroyed.
            }

            int exitCode = process.waitFor();
            errors.join();
            cancellation.detach();

            if (cancellation.isCancelled()) {
                throw new IOException("Cancelled.");
            }

            if (cancellation.isTimedOut()) {
                throw new IOException(
                        "Timed out after " + timeoutSeconds + " seconds."
                );
            }

            if (exitCode != 0) {
                throw new IOException(
                        "ffmpeg failed: " + summarise(errorLines)
                );
            }

            // A clip shorter than the usual minimum cannot give a longer preview.
            verify(tempPath, Math.min(MIN_VALID_SECONDS, durationSeconds / 2));

            move(tempPath, finalPath);
            success = true;

            progressListener.accept(100);
            log.info("Preview created: {}", finalPath);

            return finalPath;

        } finally {
            if (timeout != null) {
                timeout.cancel(false);
            }

            cancellation.detach();

            if (!success) {
                try {
                    Files.deleteIfExists(tempPath);
                } catch (IOException e) {
                    log.warn("Could not remove temporary preview {}", tempPath);
                }
            }
        }
    }

    static int parseProgress(String line, long totalMicros) {

        if (totalMicros <= 0 || !line.startsWith("out_time_us=")) {
            return -1;
        }

        try {
            long micros = Long.parseLong(
                    line.substring("out_time_us=".length()).trim()
            );

            return (int) Math.min(99, Math.max(0, micros * 100 / totalMicros));

        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static void drain(Process process, Deque<String> kept) {

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(
                        process.getErrorStream(),
                        StandardCharsets.UTF_8
                ))) {

            String line;

            while ((line = reader.readLine()) != null) {
                synchronized (kept) {
                    kept.addLast(line);

                    while (kept.size() > ERROR_LINES_KEPT) {
                        kept.removeFirst();
                    }
                }
            }
        } catch (IOException ignored) {
            // The stream closes when the process ends.
        }
    }

    private static String summarise(Deque<String> lines) {

        synchronized (lines) {
            String text = String.join(" | ", lines).trim();

            if (text.isEmpty()) {
                return "no details were reported.";
            }

            return text.length() > 400 ? text.substring(0, 400) + "…" : text;
        }
    }

    private static void verify(Path file, double shortest) throws IOException {

        if (!Files.isRegularFile(file) || Files.size(file) == 0) {
            throw new IOException("ffmpeg produced an empty file.");
        }

        double seconds;

        try {
            seconds = VideoDurationUtils.getDuration(file);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while checking the preview.");
        }

        if (seconds < shortest) {
            throw new IOException("The created preview is too short.");
        }
    }

    private static void move(Path from, Path to) throws IOException {

        try {
            Files.move(
                    from,
                    to,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
            );
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
