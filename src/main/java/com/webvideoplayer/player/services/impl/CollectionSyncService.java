package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.dto.SyncJobDTO;
import com.webvideoplayer.player.dto.SyncJobDTO.Stage;
import com.webvideoplayer.player.entities.MediaItem;
import com.webvideoplayer.player.enums.CollectionSyncStatus;
import com.webvideoplayer.player.enums.TechnicalInfoStatus;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Syncs the collections asked for from their cards, one after another: first the catalog,
 * then each video's technical information. It runs on the server, so it carries on when the
 * page is reloaded or closed, and a collection that is already syncing is not started again.
 */
@Slf4j
@Service
public class CollectionSyncService {

    private static final Duration VIDEO_TIMEOUT = Duration.ofMinutes(15);
    private static final List<Duration> RETRY_DELAYS =
            List.of(Duration.ofSeconds(5), Duration.ofSeconds(15));
    private static final long POLL_MS = 500;

    private final CollectionService collectionService;
    private final MediaCatalogAsyncService catalogService;
    private final MediaTechnicalInfoService technicalInfoService;
    private final TechnicalInfoJobRegistry technicalInfoJobs;
    private final MediaItemRepository mediaItemRepository;
    private final ExecutorService executor;
    private final List<Duration> retryDelays;

    /** The latest job of each collection; finished ones stay so their outcome can be read. */
    private final Map<String, SyncJobDTO> jobs = new LinkedHashMap<>();
    private long lastRunId;

    @Autowired
    public CollectionSyncService(
            CollectionService collectionService,
            MediaCatalogAsyncService catalogService,
            MediaTechnicalInfoService technicalInfoService,
            TechnicalInfoJobRegistry technicalInfoJobs,
            MediaItemRepository mediaItemRepository
    ) {
        this(collectionService, catalogService, technicalInfoService,
                technicalInfoJobs, mediaItemRepository,
                Executors.newSingleThreadExecutor(task -> {
                    Thread thread = new Thread(task, "collection-sync");
                    thread.setDaemon(true);
                    return thread;
                }),
                RETRY_DELAYS);
    }

    CollectionSyncService(
            CollectionService collectionService,
            MediaCatalogAsyncService catalogService,
            MediaTechnicalInfoService technicalInfoService,
            TechnicalInfoJobRegistry technicalInfoJobs,
            MediaItemRepository mediaItemRepository,
            ExecutorService executor,
            List<Duration> retryDelays
    ) {
        this.collectionService = collectionService;
        this.catalogService = catalogService;
        this.technicalInfoService = technicalInfoService;
        this.technicalInfoJobs = technicalInfoJobs;
        this.mediaItemRepository = mediaItemRepository;
        this.executor = executor;
        this.retryDelays = retryDelays;
    }

    public synchronized List<SyncJobDTO> jobs() {
        return List.copyOf(jobs.values());
    }

    /** Starts a sync, or returns the one already queued or running for this collection. */
    public synchronized SyncJobDTO start(String collectionId) {
        SyncJobDTO current = jobs.get(collectionId);

        if (current != null && current.running()) {
            return current;
        }

        String title = collectionService.getCollectionById(collectionId).getTitle();
        lastRunId = Math.max(System.currentTimeMillis(), lastRunId + 1);

        SyncJobDTO job = new SyncJobDTO(collectionId, title, lastRunId,
                CollectionSyncStatus.QUEUED, Stage.CATALOG, 0, 0, 0);
        jobs.put(collectionId, job);
        executor.execute(() -> run(collectionId));
        return job;
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }

    private synchronized void update(
            String collectionId, CollectionSyncStatus status, Stage stage,
            int percentage, int total, int failed
    ) {
        SyncJobDTO job = jobs.get(collectionId);
        jobs.put(collectionId, new SyncJobDTO(collectionId, job.title(), job.runId(),
                status, stage, percentage, total, failed));
    }

    private void run(String collectionId) {
        boolean finished = false;

        try {
            if (scan(collectionId)) {
                readTechnicalInfo(collectionId);
                finished = true;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | RuntimeException e) {
            log.warn("Sync of collection {} did not finish", collectionId, e);
        } finally {
            if (!finished) {
                fail(collectionId);
            }
        }
    }

    private synchronized void fail(String collectionId) {
        SyncJobDTO job = jobs.get(collectionId);
        update(collectionId, CollectionSyncStatus.FAILED, job.stage(),
                job.percentage(), job.total(), job.failed());
    }

    /** @return false if the catalog scan failed */
    private boolean scan(String collectionId) throws InterruptedException, ExecutionException {
        update(collectionId, CollectionSyncStatus.IN_PROGRESS, Stage.CATALOG, 0, 0, 0);
        CompletableFuture<Void> scan = catalogService.synchronizeCollectionAsync(collectionId);

        while (true) {
            try {
                scan.get(POLL_MS, TimeUnit.MILLISECONDS);
                break;
            } catch (TimeoutException e) {
                update(collectionId, CollectionSyncStatus.IN_PROGRESS, Stage.CATALOG,
                        catalogService.getProgress(collectionId).percentage(), 0, 0);
            }
        }

        return catalogService.getProgress(collectionId).status() != CollectionSyncStatus.FAILED;
    }

    private void readTechnicalInfo(String collectionId) throws InterruptedException {
        List<MediaItem> videos =
                mediaItemRepository.findByCollection_IdOrderByTitleAsc(collectionId);
        int failed = 0;

        for (int index = 0; index < videos.size(); index++) {
            update(collectionId, CollectionSyncStatus.IN_PROGRESS, Stage.TECHNICAL_INFO,
                    index * 100 / videos.size(), videos.size(), failed);

            if (!readWithRetries(videos.get(index).getId())) {
                failed++;
            }
        }

        update(collectionId, CollectionSyncStatus.COMPLETED, Stage.TECHNICAL_INFO,
                100, videos.size(), failed);
    }

    private boolean readWithRetries(String mediaItemId) throws InterruptedException {
        for (int attempt = 0; ; attempt++) {
            // A retry reads the file again rather than trusting the failed result.
            if (read(mediaItemId, attempt > 0)) {
                return true;
            }

            if (attempt >= retryDelays.size()) {
                return false;
            }

            Thread.sleep(retryDelays.get(attempt).toMillis());
        }
    }

    private boolean read(String mediaItemId, boolean force) throws InterruptedException {
        try {
            technicalInfoService.requestExtraction(mediaItemId, force);

            long deadline = System.nanoTime() + VIDEO_TIMEOUT.toNanos();

            while (technicalInfoJobs.isRegistered(mediaItemId)) {
                if (System.nanoTime() - deadline > 0) {
                    return false;
                }
                Thread.sleep(POLL_MS);
            }

            return technicalInfoService.getTechnicalInfo(mediaItemId).status()
                    == TechnicalInfoStatus.COMPLETED;

        } catch (RuntimeException e) {
            log.warn("File details unavailable for media item {}", mediaItemId, e);
            return false;
        }
    }
}
