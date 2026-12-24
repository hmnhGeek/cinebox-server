package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.dto.PreviewStatusDTO;
import com.webvideoplayer.player.utils.PreviewCancellation;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Creates the hover previews of a collection in the background.
 *
 * <p>One job runs per collection. Movies are encoded by a small worker
 * pool (default one at a time), each preview is written safely next to its
 * movie, and the job can be cancelled at any moment. The truth about which
 * previews exist is always the files on disk, so status stays correct
 * after a restart.</p>
 */
@Slf4j
@Service
public class PreviewGenerationService {

    public enum State {
        IDLE, RUNNING, CANCELLING, COMPLETED, CANCELLED, FAILED, UNAVAILABLE
    }

    private static final int MAX_FAILURES_KEPT = 50;
    private static final long COVERAGE_TTL_MS = 10_000;
    private static final Pattern DRIVE_PATH =
            Pattern.compile("[A-Za-z]:[\\\\/]\\S*");

    private static final class Running {
        final String title;
        final AtomicInteger percent = new AtomicInteger();

        Running(String title) {
            this.title = title;
        }
    }

    private static final class Job {
        final String collectionId;
        final long startedAt = System.currentTimeMillis();
        volatile Long finishedAt;
        volatile State state = State.RUNNING;
        volatile String message;
        volatile boolean cancelRequested;

        final int totalMovies;
        final int withPreview;
        final int unavailable;
        final int toCreate;

        final AtomicInteger created = new AtomicInteger();
        final AtomicInteger failed = new AtomicInteger();
        final AtomicInteger remaining;

        final Map<String, Running> running = new ConcurrentHashMap<>();
        final List<PreviewStatusDTO.Failure> failures =
                Collections.synchronizedList(new ArrayList<>());
        final Set<PreviewCancellation> tokens = ConcurrentHashMap.newKeySet();
        final Set<String> queued = new java.util.concurrent.ConcurrentSkipListSet<>();

        Job(String collectionId, PreviewTargetService.Resolution resolution) {
            this.collectionId = collectionId;
            this.totalMovies = resolution.totalMovies();
            this.withPreview = resolution.withPreview();
            this.unavailable = resolution.unavailable();
            this.toCreate = resolution.toCreate().size();
            this.remaining = new AtomicInteger(toCreate);

            for (PreviewTargetService.Target target : resolution.toCreate()) {
                queued.add(target.mediaItemId());
            }
        }

        boolean isActive() {
            return state == State.RUNNING || state == State.CANCELLING;
        }
    }

    private record Coverage(
            int totalMovies,
            int withPreview,
            int unavailable,
            String message,
            long takenAt
    ) {
    }

    private final PreviewTargetService targets;
    private final PreviewEncoder encoder;
    private final PreviewPreferences preferences;
    private final int concurrencyCeiling;
    private volatile int maxConcurrent = 1;
    private final ThreadPoolExecutor workers;

    private final Object lock = new Object();
    private final Map<String, Job> jobs = new ConcurrentHashMap<>();
    private final Map<String, Coverage> coverageCache =
            new ConcurrentHashMap<>();

    public PreviewGenerationService(
            PreviewTargetService targets,
            PreviewEncoder encoder,
            PreviewPreferences preferences,
            @Value("${cinebox.previews.max-concurrent:4}") int concurrencyCeiling
    ) {
        this.targets = targets;
        this.encoder = encoder;
        this.preferences = preferences;
        this.concurrencyCeiling = Math.max(1, Math.min(4, concurrencyCeiling));

        AtomicInteger counter = new AtomicInteger();

        this.workers = new ThreadPoolExecutor(
                1,
                1,
                0L,
                TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>(),
                task -> {
                    Thread thread = new Thread(
                            task,
                            "preview-worker-" + counter.incrementAndGet()
                    );
                    thread.setDaemon(true);
                    return thread;
                }
        );
    }

    /**
     * Starts creating the missing previews of a collection. Safe to call
     * again while a job runs: the running job is returned unchanged.
     */
    public PreviewStatusDTO start(String collectionId) {

        applyConcurrency();

        Job running = jobs.get(collectionId);

        if (running != null && running.isActive()) {
            return snapshot(running);
        }

        PreviewTargetService.Resolution resolution =
                targets.resolve(collectionId);

        Job job;

        synchronized (lock) {

            Job existing = jobs.get(collectionId);

            if (existing != null && existing.isActive()) {
                return snapshot(existing);
            }

            job = new Job(collectionId, resolution);
            jobs.put(collectionId, job);
            coverageCache.remove(collectionId);

            if (job.toCreate == 0) {
                job.state = State.COMPLETED;
                job.finishedAt = System.currentTimeMillis();
                return snapshot(job);
            }
        }

        log.info(
                "Preview job started for collection {}: {} to create",
                collectionId,
                job.toCreate
        );

        for (PreviewTargetService.Target target : resolution.toCreate()) {
            workers.execute(() -> runOne(job, target));
        }

        return snapshot(job);
    }

    /**
     * Called after a collection sync finishes. Starts previews only when the
     * user turned that option on, and never lets a problem here affect the
     * sync that just completed.
     */
    public void startAfterSync(String collectionId) {

        try {
            if (preferences.autoCreateAfterSync()) {
                start(collectionId);
            }
        } catch (RuntimeException e) {
            log.warn(
                    "Automatic previews not started for {}: {}",
                    collectionId,
                    e.getMessage()
            );
        }
    }

    /** Starts previews for every collection that has movies without one. */
    public List<PreviewStatusDTO> startAll() {

        List<PreviewStatusDTO> started = new ArrayList<>();

        for (String id : targets.collectionIds()) {
            try {
                PreviewStatusDTO status = status(id);

                if (!status.active()
                        && status.missing() > 0
                        && !State.UNAVAILABLE.name().equals(status.state())) {
                    started.add(start(id));
                }
            } catch (RuntimeException e) {
                log.warn("Previews not started for {}: {}", id, e.getMessage());
            }
        }

        return started;
    }

    /** Stops the running job. Previews already created are kept. */
    public PreviewStatusDTO cancel(String collectionId) {

        Job job = jobs.get(collectionId);

        if (job != null && job.isActive()) {
            job.cancelRequested = true;
            job.state = State.CANCELLING;

            for (PreviewCancellation token : job.tokens) {
                token.cancel();
            }
        }

        return status(collectionId);
    }

    public PreviewStatusDTO status(String collectionId) {

        Job job = jobs.get(collectionId);

        if (job != null && job.isActive()) {
            return snapshot(job);
        }

        Coverage coverage = coverageFor(collectionId);

        if (coverage.message() != null) {
            return unavailable(collectionId, coverage.message());
        }

        return settled(collectionId, job, coverage);
    }

    /** Status of every collection, for the Tasks menu. */
    public List<PreviewStatusDTO> statusOfAll() {

        List<PreviewStatusDTO> all = new ArrayList<>();

        // Previews of videos collections are made only on request, so one is listed only
        // once a job has been started for it.
        Set<String> listed = new java.util.LinkedHashSet<>(targets.collectionIds());
        listed.addAll(jobs.keySet());

        for (String id : listed) {
            try {
                all.add(status(id));
            } catch (RuntimeException e) {
                log.debug("Preview status skipped for {}: {}", id, e.getMessage());
            }
        }

        return all;
    }

    private void runOne(Job job, PreviewTargetService.Target target) {

        PreviewCancellation token = new PreviewCancellation();
        job.tokens.add(token);

        Running progress = new Running(target.title());

        try {
            if (job.cancelRequested) {
                return;
            }

            job.running.put(target.mediaItemId(), progress);
            job.queued.remove(target.mediaItemId());

            encoder.encode(target, token, progress.percent::set);

            job.created.incrementAndGet();

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();

        } catch (IOException | RuntimeException e) {

            if (job.cancelRequested || token.isCancelled()) {
                return;
            }

            job.failed.incrementAndGet();

            String reason = friendlyReason(e, target);

            if (job.failures.size() < MAX_FAILURES_KEPT) {
                job.failures.add(new PreviewStatusDTO.Failure(
                        target.mediaItemId(),
                        target.title(),
                        reason
                ));
            }

            log.warn(
                    "Preview failed for '{}': {}",
                    target.title(),
                    reason
            );

        } finally {
            job.queued.remove(target.mediaItemId());
            job.running.remove(target.mediaItemId());
            job.tokens.remove(token);

            if (job.remaining.decrementAndGet() == 0) {
                finish(job);
            }
        }
    }

    private void finish(Job job) {

        job.finishedAt = System.currentTimeMillis();
        coverageCache.remove(job.collectionId);

        if (job.cancelRequested) {
            job.state = State.CANCELLED;
        } else if (job.created.get() == 0 && job.failed.get() > 0) {
            job.state = State.FAILED;
            job.message = "No previews could be created.";
        } else {
            job.state = State.COMPLETED;
        }

        log.info(
                "Preview job {} for collection {}: {} created, {} failed",
                job.state,
                job.collectionId,
                job.created.get(),
                job.failed.get()
        );
    }

    private PreviewStatusDTO snapshot(Job job) {

        int created = job.created.get();
        int failed = job.failed.get();

        double inFlight = job.running.values().stream()
                .mapToInt(item -> item.percent.get())
                .sum() / 100.0;

        int percent = job.toCreate == 0
                ? 100
                : (int) Math.min(
                100,
                Math.round((created + failed + inFlight) * 100.0
                        / job.toCreate)
        );

        int withPreview = job.withPreview + created;

        return new PreviewStatusDTO(
                job.collectionId,
                job.state.name(),
                job.isActive(),
                job.totalMovies,
                withPreview,
                Math.max(0, job.totalMovies - withPreview),
                job.unavailable,
                job.toCreate,
                created,
                failed,
                job.state == State.COMPLETED && failed == 0 ? 100 : percent,
                maxConcurrent,
                job.startedAt,
                job.finishedAt,
                job.message,
                runningItems(job),
                List.copyOf(job.queued),
                List.copyOf(job.failures)
        );
    }

    private PreviewStatusDTO settled(
            String collectionId,
            Job last,
            Coverage coverage
    ) {

        int missing = Math.max(
                0,
                coverage.totalMovies() - coverage.withPreview()
        );

        return new PreviewStatusDTO(
                collectionId,
                last == null ? State.IDLE.name() : last.state.name(),
                false,
                coverage.totalMovies(),
                coverage.withPreview(),
                missing,
                coverage.unavailable(),
                last == null ? 0 : last.toCreate,
                last == null ? 0 : last.created.get(),
                last == null ? 0 : last.failed.get(),
                last == null ? 0 : 100,
                maxConcurrent,
                last == null ? null : last.startedAt,
                last == null ? null : last.finishedAt,
                last == null ? null : last.message,
                List.of(),
                List.of(),
                last == null ? List.of() : List.copyOf(last.failures)
        );
    }

    private PreviewStatusDTO unavailable(String collectionId, String message) {

        return new PreviewStatusDTO(
                collectionId,
                State.UNAVAILABLE.name(),
                false,
                0, 0, 0, 0, 0, 0, 0, 0,
                maxConcurrent,
                null,
                null,
                message,
                List.of(),
                List.of(),
                List.of()
        );
    }

    private List<PreviewStatusDTO.RunningItem> runningItems(Job job) {

        return job.running.entrySet().stream()
                .map(entry -> new PreviewStatusDTO.RunningItem(
                        entry.getKey(),
                        entry.getValue().title,
                        entry.getValue().percent.get()
                ))
                .sorted(Comparator.comparing(
                        PreviewStatusDTO.RunningItem::title,
                        String.CASE_INSENSITIVE_ORDER
                ))
                .toList();
    }

    private Coverage coverageFor(String collectionId) {

        Coverage cached = coverageCache.get(collectionId);

        if (cached != null
                && System.currentTimeMillis() - cached.takenAt()
                < COVERAGE_TTL_MS) {
            return cached;
        }

        try {
            PreviewTargetService.Resolution resolution =
                    targets.resolve(collectionId);

            Coverage fresh = new Coverage(
                    resolution.totalMovies(),
                    resolution.withPreview(),
                    resolution.unavailable(),
                    null,
                    System.currentTimeMillis()
            );

            coverageCache.put(collectionId, fresh);

            return fresh;

        } catch (ResponseStatusException e) {

            if (e.getStatusCode() == HttpStatus.CONFLICT) {
                return new Coverage(
                        0, 0, 0,
                        e.getReason(),
                        System.currentTimeMillis()
                );
            }

            throw e;
        }
    }

    /*
     * Reasons are shown to the user: keep them short and never include a
     * file system path.
     */
    static String friendlyReason(
            Exception error,
            PreviewTargetService.Target target
    ) {

        String text = error.getMessage();

        if (text == null || text.isBlank()) {
            return "The preview could not be created.";
        }

        text = text.replace(target.videoFile().toString(), fileName(target.videoFile()))
                .replace(target.movieFolder().toString(), "the movie folder");

        Matcher matcher = DRIVE_PATH.matcher(text);
        StringBuilder cleaned = new StringBuilder();

        while (matcher.find()) {
            String path = matcher.group();
            String leaf = path.substring(
                    Math.max(path.lastIndexOf('\\'), path.lastIndexOf('/')) + 1
            );
            matcher.appendReplacement(
                    cleaned,
                    Matcher.quoteReplacement(leaf)
            );
        }

        matcher.appendTail(cleaned);

        String result = cleaned.toString().trim();

        return result.length() > 300 ? result.substring(0, 300) + "…" : result;
    }

    private static String fileName(Path path) {
        Path name = path.getFileName();
        return name == null ? "the video" : name.toString();
    }

    private void applyConcurrency() {

        int wanted = preferences.fasterCreation()
                ? Math.min(2, concurrencyCeiling)
                : 1;

        synchronized (lock) {
            if (wanted == maxConcurrent) {
                return;
            }

            // Order matters: the maximum may never drop below the core size.
            if (wanted > workers.getMaximumPoolSize()) {
                workers.setMaximumPoolSize(wanted);
                workers.setCorePoolSize(wanted);
            } else {
                workers.setCorePoolSize(wanted);
                workers.setMaximumPoolSize(wanted);
            }

            maxConcurrent = wanted;
        }
    }

    @PreDestroy
    void shutdown() {

        for (Job job : jobs.values()) {
            if (job.isActive()) {
                job.cancelRequested = true;

                for (PreviewCancellation token : job.tokens) {
                    token.cancel();
                }
            }
        }

        workers.shutdownNow();
    }
}
