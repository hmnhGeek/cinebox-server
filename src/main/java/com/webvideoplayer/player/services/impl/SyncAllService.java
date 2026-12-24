package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.dto.SyncAllStatusDTO;
import com.webvideoplayer.player.entities.Collection;
import com.webvideoplayer.player.entities.MediaItem;
import com.webvideoplayer.player.enums.CollectionSyncStatus;
import com.webvideoplayer.player.enums.TechnicalInfoStatus;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;

/**
 * Syncs every available collection, one after another: first the catalog,
 * then each movie's technical information. It runs on the server, so it does
 * not depend on a browser tab staying open.
 */
@Slf4j
@Service
public class SyncAllService {

    private static final Duration MOVIE_TIMEOUT = Duration.ofMinutes(15);
    private static final long POLL_MS = 500;

    private final CollectionService collectionService;
    private final MediaCatalogAsyncService catalogService;
    private final MediaTechnicalInfoService technicalInfoService;
    private final TechnicalInfoJobRegistry technicalInfoJobs;
    private final MediaItemRepository mediaItemRepository;
    private final ExecutorService executor;

    private SyncAllStatusDTO status = SyncAllStatusDTO.idle();

    @Autowired
    public SyncAllService(
            CollectionService collectionService,
            MediaCatalogAsyncService catalogService,
            MediaTechnicalInfoService technicalInfoService,
            TechnicalInfoJobRegistry technicalInfoJobs,
            MediaItemRepository mediaItemRepository
    ) {
        this(collectionService, catalogService, technicalInfoService,
                technicalInfoJobs, mediaItemRepository,
                Executors.newSingleThreadExecutor(task -> {
                    Thread thread = new Thread(task, "sync-all");
                    thread.setDaemon(true);
                    return thread;
                }));
    }

    SyncAllService(
            CollectionService collectionService,
            MediaCatalogAsyncService catalogService,
            MediaTechnicalInfoService technicalInfoService,
            TechnicalInfoJobRegistry technicalInfoJobs,
            MediaItemRepository mediaItemRepository,
            ExecutorService executor
    ) {
        this.collectionService = collectionService;
        this.catalogService = catalogService;
        this.technicalInfoService = technicalInfoService;
        this.technicalInfoJobs = technicalInfoJobs;
        this.mediaItemRepository = mediaItemRepository;
        this.executor = executor;
    }

    public synchronized SyncAllStatusDTO status() {
        return status;
    }

    /** Starts a run, or returns the one already in progress. */
    public synchronized SyncAllStatusDTO start() {
        if (status.running()) {
            return status;
        }

        long runId = Math.max(System.currentTimeMillis(), status.runId() + 1);
        status = new SyncAllStatusDTO(runId, true, null, "Starting", 0, List.of());
        SyncAllStatusDTO started = status;
        executor.execute(this::run);
        return started;
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }

    private synchronized void progress(String title, String label, int percent) {
        status = new SyncAllStatusDTO(
                status.runId(), true, title, label, percent, status.problems());
    }

    private synchronized void finish(List<String> problems) {
        status = new SyncAllStatusDTO(
                status.runId(), false, null, null, 100, List.copyOf(problems));
    }

    private void run() {
        List<String> problems = new ArrayList<>();

        try {
            for (Collection collection : collectionService.getAllAvailableCollections()) {
                try {
                    if (!syncOne(collection)) {
                        problems.add(collection.getTitle());
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    problems.add(collection.getTitle());
                    return;
                } catch (Exception e) {
                    log.warn("Sync all: collection {} did not finish", collection.getId(), e);
                    problems.add(collection.getTitle());
                }
            }
        } catch (RuntimeException e) {
            log.error("Sync all could not list the collections", e);
            problems.add("your collections");
        } finally {
            finish(problems);
        }
    }

    /** @return false if the collection was skipped or some part of it failed */
    private boolean syncOne(Collection collection)
            throws IOException, InterruptedException, ExecutionException {

        String id = collection.getId();
        String title = collection.getTitle();
        progress(title, "Scanning for movies", 0);

        // An unattended run must never reconcile against a folder that is
        // readable but empty: that looks the same as a drive that is not mounted.
        if (collection.kind().hasFolderPerMovie()
                && !hasMovieFolders(Path.of(collection.getFolder()))) {
            log.warn("Sync all: collection {} has no folders on disk, skipped", id);
            return false;
        }

        CompletableFuture<Void> scan = catalogService.synchronizeCollectionAsync(id);

        while (true) {
            try {
                scan.get(POLL_MS, TimeUnit.MILLISECONDS);
                break;
            } catch (TimeoutException e) {
                progress(title, "Scanning for movies",
                        catalogService.getProgress(id).percentage());
            }
        }

        if (catalogService.getProgress(id).status() == CollectionSyncStatus.FAILED) {
            return false;
        }

        List<MediaItem> movies = mediaItemRepository.findByCollection_IdOrderByTitleAsc(id);
        boolean clean = true;

        for (int index = 0; index < movies.size(); index++) {
            progress(title,
                    "Reading file details, " + (index + 1) + " of " + movies.size(),
                    index * 100 / movies.size());

            clean &= readTechnicalInfo(movies.get(index).getId());
        }

        return clean;
    }

    private boolean readTechnicalInfo(String mediaItemId) throws InterruptedException {
        try {
            technicalInfoService.requestExtraction(mediaItemId, false);

            long deadline = System.nanoTime() + MOVIE_TIMEOUT.toNanos();

            while (technicalInfoJobs.isRegistered(mediaItemId)) {
                if (System.nanoTime() - deadline > 0) {
                    return false;
                }
                Thread.sleep(POLL_MS);
            }

            return technicalInfoService.getTechnicalInfo(mediaItemId).status()
                    == TechnicalInfoStatus.COMPLETED;

        } catch (RuntimeException e) {
            log.warn("Sync all: file details unavailable for media item {}", mediaItemId, e);
            return false;
        }
    }

    private static boolean hasMovieFolders(Path root) throws IOException {
        if (!Files.isDirectory(root)) {
            return false;
        }

        try (Stream<Path> entries = Files.list(root)) {
            return entries.anyMatch(Files::isDirectory);
        }
    }
}
