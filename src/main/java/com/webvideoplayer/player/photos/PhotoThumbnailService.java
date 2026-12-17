package com.webvideoplayer.player.photos;

import com.webvideoplayer.player.photos.PhotoDtos.ThumbnailJobDTO;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Prepares the grid thumbnails of a collection ahead of time, so opening a big album is quick.
 * It only does what opening an album would do anyway: it writes small JPEG copies into the
 * hidden cache folder beside the photos and never changes a photo. One collection runs at a
 * time; the rest wait their turn. Progress is kept in memory, so a restart simply forgets it.
 */
@Service
@RequiredArgsConstructor
public class PhotoThumbnailService {

    private static final int[] SIZES = {320, 640};
    private static final int MAX_DEPTH = 12;

    private final PhotoService photos;

    private final ExecutorService worker = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "photo-thumbnails");
        thread.setDaemon(true);
        return thread;
    });

    private static final class Job {
        final AtomicBoolean cancelled = new AtomicBoolean();
        final AtomicLong total = new AtomicLong();
        final AtomicLong done = new AtomicLong();
        final AtomicLong failed = new AtomicLong();
        volatile String state = "QUEUED";
    }

    private final Map<String, Job> jobs = new ConcurrentHashMap<>();

    /** Starts (or returns the one already running for) a collection. */
    public ThumbnailJobDTO start(String collectionId) {
        PhotoService.Root root = rootOf(collectionId);
        Job running = jobs.get(collectionId);
        if (running != null && ("QUEUED".equals(running.state) || "RUNNING".equals(running.state))) {
            return dto(root, running);
        }
        Job job = new Job();
        jobs.put(collectionId, job);
        worker.submit(() -> run(root, job));
        return dto(root, job);
    }

    public ThumbnailJobDTO cancel(String collectionId) {
        PhotoService.Root root = rootOf(collectionId);
        Job job = jobs.get(collectionId);
        if (job != null) {
            job.cancelled.set(true);
        }
        return dto(root, job);
    }

    public ThumbnailJobDTO status(String collectionId) {
        return dto(rootOf(collectionId), jobs.get(collectionId));
    }

    /** One entry for every reachable collection, so the Tasks menu can list them all. */
    public List<ThumbnailJobDTO> statuses() {
        List<ThumbnailJobDTO> out = new ArrayList<>();
        for (PhotoService.Root root : photos.availableRoots()) {
            out.add(dto(root, jobs.get(root.collection().getId())));
        }
        return out;
    }

    @PreDestroy
    void stop() {
        jobs.values().forEach(job -> job.cancelled.set(true));
        worker.shutdownNow();
    }

    private PhotoService.Root rootOf(String collectionId) {
        var collection = photos.collection(collectionId);
        return new PhotoService.Root(collection, photos.realRoot(collection));
    }

    private void run(PhotoService.Root root, Job job) {
        if (job.cancelled.get()) {
            job.state = "CANCELLED";
            return;
        }
        job.state = "RUNNING";
        try {
            List<Path> images = new ArrayList<>();
            gather(root.path(), 0, images, job);
            job.total.set(images.size());

            for (Path image : images) {
                if (job.cancelled.get()) {
                    job.state = "CANCELLED";
                    return;
                }
                boolean ok = true;
                for (int size : SIZES) {
                    try {
                        photos.thumbnail(image.getParent(), image, size);
                    } catch (RuntimeException ex) {
                        ok = false; // a damaged photo is skipped; the others carry on
                    }
                }
                if (!ok) {
                    job.failed.incrementAndGet();
                }
                job.done.incrementAndGet();
            }
            job.state = "DONE";
        } catch (RuntimeException ex) {
            job.state = "FAILED";
        }
    }

    private void gather(Path dir, int depth, List<Path> out, Job job) {
        if (depth > MAX_DEPTH || job.cancelled.get()) {
            return;
        }
        PhotoService.Scan scan;
        try {
            scan = photos.scan(dir);
        } catch (ResponseStatusException ex) {
            return;
        }
        out.addAll(scan.images());
        for (Path folder : scan.folders()) {
            gather(folder, depth + 1, out, job);
        }
    }

    private ThumbnailJobDTO dto(PhotoService.Root root, Job job) {
        String id = root.collection().getId();
        String name = root.collection().getName();
        if (job == null) {
            return new ThumbnailJobDTO(id, name, "IDLE", 0, 0, 0);
        }
        return new ThumbnailJobDTO(id, name, job.state, job.total.get(), job.done.get(), job.failed.get());
    }
}
