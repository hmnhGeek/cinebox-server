package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.utils.FfmpegExecutables;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * The picture shown for a bookmark, cut from the film when it is asked for.
 * Nothing is written: FFmpeg hands the picture back through a pipe, and only
 * the most recent ones are remembered, in memory.
 */
@Service
public class BookmarkFrameService {

    private static final int REMEMBERED = 200;
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final int SECONDS_TO_WAIT = 15;

    /** Cuts one frame; an empty result means the film gave none. */
    interface FrameCutter {
        byte[] cut(Path video, long positionSeconds) throws IOException, InterruptedException;
    }

    private final BookmarkService bookmarks;
    private final CollectionService collections;
    private final FrameCutter cutter;

    /* A few at a time, so a long list never crowds out playback. */
    private final Semaphore running = new Semaphore(3, true);

    private final Map<String, byte[]> recent = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, byte[]> eldest) {
            return size() > REMEMBERED;
        }
    };

    @Autowired
    public BookmarkFrameService(BookmarkService bookmarks, CollectionService collections) {
        this(bookmarks, collections, BookmarkFrameService::ffmpeg);
    }

    BookmarkFrameService(BookmarkService bookmarks, CollectionService collections, FrameCutter cutter) {
        this.bookmarks = bookmarks;
        this.collections = collections;
        this.cutter = cutter;
    }

    public byte[] frame(String bookmarkId) {
        // Checked every time, before anything remembered is handed out.
        BookmarkService.Moment moment = bookmarks.moment(bookmarkId);
        synchronized (recent) {
            byte[] known = recent.get(moment.bookmarkId());
            if (known != null) {
                return known;
            }
        }
        byte[] picture;
        try {
            Path video = collections.getVideo(moment.mediaItemId()).getFile().toPath();
            if (!running.tryAcquire(SECONDS_TO_WAIT, TimeUnit.SECONDS)) {
                throw unavailable(HttpStatus.SERVICE_UNAVAILABLE);
            }
            try {
                picture = cutter.cut(video, moment.positionSeconds());
            } finally {
                running.release();
            }
        } catch (IOException e) {
            throw unavailable(HttpStatus.NOT_FOUND);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw unavailable(HttpStatus.SERVICE_UNAVAILABLE);
        }
        if (picture.length == 0) {
            throw unavailable(HttpStatus.NOT_FOUND);
        }
        synchronized (recent) {
            recent.put(moment.bookmarkId(), picture);
        }
        return picture;
    }

    private static byte[] ffmpeg(Path video, long positionSeconds) throws IOException, InterruptedException {
        // Seeking before the input and decoding key frames only: one picture's worth of work.
        List<String> command = new ArrayList<>(List.of(
                FfmpegExecutables.ffmpeg(), "-v", "error", "-nostdin",
                "-skip_frame", "nokey", "-noaccurate_seek", "-ss", Long.toString(positionSeconds),
                "-i", video.toString(),
                "-an", "-sn", "-dn", "-frames:v", "1",
                "-vf", "scale='min(400,iw)':-2",
                "-c:v", "mjpeg", "-q:v", "5", "-f", "image2pipe", "pipe:1"));
        Process process = new ProcessBuilder(command)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
        // Read while it runs, with a time limit covering both.
        CompletableFuture<byte[]> output = CompletableFuture.supplyAsync(() -> {
            try (InputStream stream = process.getInputStream()) {
                return stream.readNBytes(MAX_BYTES);
            } catch (IOException e) {
                return new byte[0];
            }
        });
        try {
            if (!process.waitFor(SECONDS_TO_WAIT, TimeUnit.SECONDS) || process.exitValue() != 0) {
                return new byte[0];
            }
            return output.join();
        } finally {
            process.destroyForcibly();
        }
    }

    private static ResponseStatusException unavailable(HttpStatus status) {
        return new ResponseStatusException(status, "No picture for this moment.");
    }
}
