package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.db.WriteTurns;
import com.webvideoplayer.player.dto.StudioImportDTO;
import com.webvideoplayer.player.entities.Studio;
import com.webvideoplayer.player.entities.StudioBannerPicture;
import com.webvideoplayer.player.repositories.StudioBannerPictureRepository;
import com.webvideoplayer.player.repositories.StudioRepository;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Copies banner folders into CineBox in the background, one studio at a time, so
 * nobody waits for it. Each picture is saved on its own, and only that short
 * write takes a turn at the database. Progress is kept in memory: a restart
 * forgets it, and keeps the pictures already saved.
 */
@Slf4j
@Component
public class StudioBannerImports {

    private final StudioBannerStorage storage;
    private final StudioBannerFolder folders;
    private final StudioBannerPictureRepository pictureRepository;
    private final StudioRepository studioRepository;
    private final WriteTurns turns;

    private final ExecutorService worker = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "banner-import");
        thread.setDaemon(true);
        return thread;
    });

    private final Map<String, Job> jobs = new ConcurrentHashMap<>();

    private static final class Job {
        private final Studio studio;
        private final List<Path> files;
        private volatile String state = "QUEUED";
        private volatile boolean cancelled;
        private volatile int done;
        private volatile int skipped;

        private Job(Studio studio, List<Path> files) {
            this.studio = studio;
            this.files = files;
        }

        private boolean active() {
            return "QUEUED".equals(state) || "RUNNING".equals(state);
        }

        private StudioImportDTO dto() {
            return new StudioImportDTO(studio.getId(), studio.getName(), state,
                    files.size(), done, skipped);
        }
    }

    public StudioBannerImports(
            StudioBannerStorage storage,
            StudioBannerFolder folders,
            StudioBannerPictureRepository pictureRepository,
            StudioRepository studioRepository,
            WriteTurns turns) {
        this.storage = storage;
        this.folders = folders;
        this.pictureRepository = pictureRepository;
        this.studioRepository = studioRepository;
        this.turns = turns;
    }

    /** The caller has checked that the studio may be changed. */
    synchronized StudioImportDTO start(Studio studio, Path folder) {
        if (isActive(studio.getId())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "This studio is already importing a folder.");
        }
        List<Path> files = folders.list(folder.toString());
        if (files.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "That folder has no JPEG, PNG, WebP or GIF pictures up to 15 MB.");
        }
        Job job = new Job(studio, files);
        jobs.put(studio.getId(), job);
        StudioImportDTO started = job.dto();
        worker.submit(() -> run(job));
        return started;
    }

    boolean isActive(String studioId) {
        Job job = jobs.get(studioId);
        return job != null && job.active();
    }

    public List<StudioImportDTO> statuses() {
        return jobs.values().stream()
                .map(Job::dto)
                .sorted(Comparator.comparing(StudioImportDTO::studioName))
                .toList();
    }

    /** Stops a running import, or forgets a finished one. */
    public void dismiss(String studioId) {
        Job job = jobs.get(studioId);
        if (job == null) {
            return;
        }
        if (job.active()) {
            job.cancelled = true;
        } else {
            jobs.remove(studioId, job);
        }
    }

    /** Returns when everything queued so far has finished; for tests. */
    void await() {
        try {
            worker.submit(() -> { }).get();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException ex) {
            throw new IllegalStateException(ex);
        }
    }

    @PreDestroy
    void stop() {
        jobs.values().forEach(job -> job.cancelled = true);
        worker.shutdownNow();
    }

    private void run(Job job) {
        if (job.cancelled) {
            job.state = "CANCELLED";
            return;
        }
        job.state = "RUNNING";
        try {
            boolean turnedOn = false;
            // One at a time, so a large folder is never held in memory.
            for (Path file : job.files) {
                if (job.cancelled) {
                    job.state = "CANCELLED";
                    return;
                }
                var picture = folders.read(file);
                if (picture.isEmpty()) {
                    job.skipped++;
                } else {
                    save(job.studio, picture.get());
                    if (!turnedOn) {
                        // Only once, so a single picture chosen meanwhile stays.
                        turnOn(job.studio.getId());
                        turnedOn = true;
                    }
                }
                job.done++;
            }
            job.state = turnedOn ? "DONE" : "FAILED";
        } catch (RuntimeException ex) {
            log.warn("A banner import could not finish", ex);
            job.state = "FAILED";
        }
    }

    private void save(Studio studio, StudioBannerFolder.Picture picture) {
        storage.store(StudioBannerService.pictureId(studio, picture.hash()),
                new AlbumImage(picture.bytes(), picture.contentType()));
        inTurn(() -> {
            // A picture seen before keeps its position and whether it is shown.
            if (pictureRepository
                    .findByStudioIdAndContentHash(studio.getId(), picture.hash())
                    .isEmpty()) {
                StudioBannerPicture created = new StudioBannerPicture();
                created.setStudioId(studio.getId());
                created.setContentHash(picture.hash());
                created.setPositionX(50);
                created.setPositionY(45);
                pictureRepository.save(created);
            }
        });
    }

    private void turnOn(String studioId) {
        inTurn(() -> studioRepository.findById(studioId).ifPresent(studio -> {
            studio.setBannerRotation(true);
            studioRepository.save(studio);
        }));
    }

    private void inTurn(Runnable write) {
        turns.take();
        try {
            write.run();
        } finally {
            turns.release();
        }
    }
}
