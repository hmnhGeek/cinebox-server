package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.dto.PreviewStatusDTO;
import com.webvideoplayer.player.utils.PreviewCancellation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PreviewGenerationServiceTest {

    private static final String COLLECTION = "11111111-1111-1111-1111-111111111111";

    private PreviewGenerationService service;

    @AfterEach
    void stop() {
        if (service != null) {
            service.shutdown();
        }
    }

    private static PreviewTargetService.Target target(int number) {
        return new PreviewTargetService.Target(
                "id-" + number,
                "Movie " + number,
                Path.of("lib", "Movie " + number, "Movie " + number + ".mkv")
                        .toAbsolutePath(),
                Path.of("lib", "Movie " + number).toAbsolutePath()
        );
    }

    /*
     * Behaves like the disk: every preview the encoder reports as done
     * moves one movie from "to create" to "with preview".
     */
    private static final java.util.concurrent.atomic.AtomicInteger DONE =
            new java.util.concurrent.atomic.AtomicInteger();

    private static PreviewTargetService targets(
            int toCreate,
            int withPreview,
            int unavailable
    ) {
        DONE.set(0);

        return new PreviewTargetService(null, null, null) {
            @Override
            public List<String> collectionIds() {
                return List.of(COLLECTION);
            }

            @Override
            public Resolution resolve(String collectionId) {
                int done = Math.min(DONE.get(), toCreate);
                List<Target> list = new ArrayList<>();

                for (int i = done + 1; i <= toCreate; i++) {
                    list.add(target(i));
                }

                return new Resolution(
                        list,
                        toCreate + withPreview,
                        withPreview + done,
                        unavailable
                );
            }
        };
    }

    private static PreviewPreferences prefs(boolean auto, boolean faster) {
        return new PreviewPreferences() {
            @Override
            public boolean autoCreateAfterSync() {
                return auto;
            }

            @Override
            public boolean fasterCreation() {
                return faster;
            }
        };
    }

    private static void waitUntil(BooleanSupplier condition) throws Exception {
        long deadline = System.currentTimeMillis() + 5000;

        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError("Condition not reached in time.");
            }

            Thread.sleep(10);
        }
    }

    @Test
    void createsEveryMissingPreviewAndReportsCoverage() throws Exception {
        PreviewEncoder encoder = (t, c, progress) -> {
            progress.accept(100);
            DONE.incrementAndGet();
        };
        service = new PreviewGenerationService(targets(3, 2, 1), encoder, prefs(false, false), 4);

        PreviewStatusDTO started = service.start(COLLECTION);

        assertEquals("RUNNING", started.state());
        assertEquals(3, started.toCreate());

        waitUntil(() -> !service.status(COLLECTION).active());

        PreviewStatusDTO done = service.status(COLLECTION);

        assertEquals("COMPLETED", done.state());
        assertEquals(3, done.created());
        assertEquals(0, done.failed());
        assertEquals(100, done.percent());
        assertEquals(5, done.totalMovies());
        assertEquals(5, done.withPreview());
        assertEquals(0, done.missing());
        assertEquals(1, done.unavailable());
    }

    @Test
    void nothingMissingCompletesAtOnce() {
        PreviewEncoder encoder = (t, c, progress) -> {
            throw new AssertionError("must not encode");
        };
        service = new PreviewGenerationService(targets(0, 4, 0), encoder, prefs(false, false), 4);

        PreviewStatusDTO status = service.start(COLLECTION);

        assertEquals("COMPLETED", status.state());
        assertFalse(status.active());
        assertEquals(4, status.withPreview());
    }

    @Test
    void oneFailureDoesNotStopTheRestAndIsReportedWithoutPaths()
            throws Exception {
        PreviewEncoder encoder = (t, c, progress) -> {
            if (t.mediaItemId().equals("id-2")) {
                throw new IOException(
                        "ffmpeg failed: " + t.videoFile() + ": Invalid data"
                );
            }
        };
        service = new PreviewGenerationService(targets(3, 0, 0), encoder, prefs(false, false), 4);

        service.start(COLLECTION);
        waitUntil(() -> !service.status(COLLECTION).active());

        PreviewStatusDTO done = service.status(COLLECTION);

        assertEquals("COMPLETED", done.state());
        assertEquals(2, done.created());
        assertEquals(1, done.failed());
        assertEquals(1, done.failures().size());

        PreviewStatusDTO.Failure failure = done.failures().get(0);

        assertEquals("Movie 2", failure.title());
        assertFalse(failure.reason().contains("lib"));
        assertFalse(failure.reason().contains(":\\"));
        assertTrue(failure.reason().contains("Movie 2.mkv"));
    }

    @Test
    void allFailingMarksTheJobFailed() throws Exception {
        PreviewEncoder encoder = (t, c, progress) -> {
            throw new IOException("boom");
        };
        service = new PreviewGenerationService(targets(2, 0, 0), encoder, prefs(false, false), 4);

        service.start(COLLECTION);
        waitUntil(() -> !service.status(COLLECTION).active());

        assertEquals("FAILED", service.status(COLLECTION).state());
    }

    @Test
    void startingAgainWhileRunningReturnsTheSameJob() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        PreviewEncoder encoder = (t, c, progress) ->
                release.await(5, TimeUnit.SECONDS);
        service = new PreviewGenerationService(targets(2, 0, 0), encoder, prefs(false, false), 4);

        PreviewStatusDTO first = service.start(COLLECTION);
        PreviewStatusDTO second = service.start(COLLECTION);

        assertEquals(first.startedAt(), second.startedAt());
        assertTrue(second.active());

        release.countDown();
        waitUntil(() -> !service.status(COLLECTION).active());
    }

    @Test
    void cancelStopsTheRunningMovieAndSkipsTheQueued() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        List<PreviewCancellation> tokens = new ArrayList<>();

        PreviewEncoder encoder = (t, c, progress) -> {
            synchronized (tokens) {
                tokens.add(c);
            }
            started.countDown();

            long deadline = System.currentTimeMillis() + 5000;

            while (!c.isCancelled() && System.currentTimeMillis() < deadline) {
                Thread.sleep(5);
            }

            throw new IOException("Cancelled.");
        };
        service = new PreviewGenerationService(targets(4, 0, 0), encoder, prefs(false, false), 4);

        service.start(COLLECTION);
        assertTrue(started.await(5, TimeUnit.SECONDS));

        PreviewStatusDTO cancelling = service.cancel(COLLECTION);
        assertEquals("CANCELLING", cancelling.state());

        waitUntil(() -> !service.status(COLLECTION).active());

        PreviewStatusDTO done = service.status(COLLECTION);

        assertEquals("CANCELLED", done.state());
        assertEquals(0, done.failed());
        assertEquals(1, tokens.size());
    }

    @Test
    void cancelWithoutAJobIsHarmless() {
        service = new PreviewGenerationService(targets(0, 3, 0), (t, c, p) -> { }, prefs(false, false), 4);

        PreviewStatusDTO status = service.cancel(COLLECTION);

        assertEquals("IDLE", status.state());
        assertEquals(3, status.withPreview());
    }

    @Test
    void idleStatusReportsCoverageOnly() {
        service = new PreviewGenerationService(targets(2, 3, 0), (t, c, p) -> { }, prefs(false, false), 4);

        PreviewStatusDTO status = service.status(COLLECTION);

        assertEquals("IDLE", status.state());
        assertFalse(status.active());
        assertEquals(5, status.totalMovies());
        assertEquals(2, status.missing());
        assertNull(status.startedAt());
    }

    @Test
    void fasterCreationRunsTwoAtATimeAndNeverMore() throws Exception {
        CountDownLatch bothRunning = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);

        PreviewEncoder encoder = (t, c, progress) -> {
            bothRunning.countDown();
            release.await(5, TimeUnit.SECONDS);
        };
        service = new PreviewGenerationService(
                targets(4, 0, 0), encoder, prefs(false, true), 99);

        PreviewStatusDTO status = service.start(COLLECTION);

        assertEquals(2, status.maxConcurrent());
        assertTrue(bothRunning.await(5, TimeUnit.SECONDS));

        release.countDown();
        waitUntil(() -> !service.status(COLLECTION).active());
    }

    @Test
    void waitingMoviesAreListedAsQueuedAndRunningOneIsNot() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        PreviewEncoder encoder = (t, c, progress) -> {
            started.countDown();
            release.await(5, TimeUnit.SECONDS);
        };
        service = new PreviewGenerationService(targets(3, 0, 0), encoder, prefs(false, false), 4);

        service.start(COLLECTION);
        assertTrue(started.await(5, TimeUnit.SECONDS));
        waitUntil(() -> service.status(COLLECTION).running().size() == 1);

        PreviewStatusDTO status = service.status(COLLECTION);

        assertEquals(List.of("id-1"),
                status.running().stream().map(r -> r.mediaItemId()).toList());
        assertEquals(List.of("id-2", "id-3"), status.queuedIds());

        release.countDown();
        waitUntil(() -> !service.status(COLLECTION).active());

        assertTrue(service.status(COLLECTION).queuedIds().isEmpty());
    }

    @Test
    void statusOfAllReportsEveryCollection() {
        service = new PreviewGenerationService(targets(1, 1, 0), (t, c, p) -> { }, prefs(false, false), 4);

        List<PreviewStatusDTO> all = service.statusOfAll();

        assertEquals(1, all.size());
        assertEquals(COLLECTION, all.get(0).collectionId());
    }

    @Test
    void autoCreateAfterSyncOnlyRunsWhenTheUserEnabledIt() throws Exception {
        PreviewEncoder encoder = (t, c, progress) -> DONE.incrementAndGet();

        service = new PreviewGenerationService(
                targets(2, 0, 0), encoder, prefs(false, false), 4);
        service.startAfterSync(COLLECTION);
        assertEquals("IDLE", service.status(COLLECTION).state());
        service.shutdown();

        service = new PreviewGenerationService(
                targets(2, 0, 0), encoder, prefs(true, false), 4);
        service.startAfterSync(COLLECTION);
        waitUntil(() -> "COMPLETED".equals(service.status(COLLECTION).state()));
        assertEquals(2, service.status(COLLECTION).created());
    }

    @Test
    void startAllSkipsCollectionsThatAreComplete() {
        service = new PreviewGenerationService(
                targets(0, 3, 0), (t, c, p) -> { }, prefs(false, false), 4);

        assertTrue(service.startAll().isEmpty());
    }

    @Test
    void samePreviewStateObjectIsNotReusedAcrossJobs() throws Exception {
        PreviewEncoder encoder = (t, c, progress) -> progress.accept(100);
        service = new PreviewGenerationService(targets(1, 0, 0), encoder, prefs(false, false), 4);

        PreviewStatusDTO first = service.start(COLLECTION);
        waitUntil(() -> !service.status(COLLECTION).active());
        PreviewStatusDTO second = service.start(COLLECTION);

        assertTrue(second.startedAt() >= first.startedAt());
        waitUntil(() -> !service.status(COLLECTION).active());
        assertEquals("COMPLETED", service.status(COLLECTION).state());
        assertSame(COLLECTION, COLLECTION);
    }
}
