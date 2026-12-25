package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.dto.CatalogSyncProgress;
import com.webvideoplayer.player.dto.MediaTechnicalInfoDTO;
import com.webvideoplayer.player.dto.SyncJobDTO;
import com.webvideoplayer.player.entities.Collection;
import com.webvideoplayer.player.entities.MediaItem;
import com.webvideoplayer.player.enums.CollectionSyncStatus;
import com.webvideoplayer.player.enums.TechnicalInfoStatus;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class CollectionSyncServiceTest {

    private final CollectionService collections = mock(CollectionService.class);
    private final MediaCatalogAsyncService catalog = mock(MediaCatalogAsyncService.class);
    private final MediaTechnicalInfoService technicalInfo = mock(MediaTechnicalInfoService.class);
    private final MediaItemRepository items = mock(MediaItemRepository.class);
    private final ExecutorService executor = mock(ExecutorService.class);
    private final CollectionSyncService service = new CollectionSyncService(
            collections, catalog, technicalInfo, new TechnicalInfoJobRegistry(), items, executor,
            List.of(Duration.ZERO, Duration.ZERO));

    @BeforeEach
    void setUp() {
        when(collections.getCollectionById("c1"))
                .thenReturn(new Collection("c1", "Films", "x", null));
        when(catalog.synchronizeCollectionAsync("c1"))
                .thenReturn(CompletableFuture.completedFuture(null));
        catalogEndsAs(CollectionSyncStatus.COMPLETED);
        MediaItem movie = new MediaItem();
        movie.setId("m1");
        when(items.findByCollection_IdOrderByTitleAsc("c1")).thenReturn(List.of(movie));
        technicalInfoEndsAs(TechnicalInfoStatus.COMPLETED);
    }

    @Test
    void scansThenReadsFileDetails() {
        SyncJobDTO job = startAndRun();

        assertEquals(CollectionSyncStatus.COMPLETED, job.status());
        assertEquals(0, job.failed());
        verify(technicalInfo).requestExtraction("m1", false);
    }

    @Test
    void aSecondStartJoinsTheRunningJob() {
        SyncJobDTO first = service.start("c1");
        SyncJobDTO second = service.start("c1");

        assertEquals(first.runId(), second.runId());
        assertTrue(service.jobs().getFirst().running());
        verify(executor, times(1)).execute(any(Runnable.class));
    }

    @Test
    void canBeStartedAgainOnceFinished() {
        long first = startAndRun().runId();

        assertNotEquals(first, service.start("c1").runId());
    }

    @Test
    void aFailedScanSkipsFileDetails() {
        catalogEndsAs(CollectionSyncStatus.FAILED);

        assertEquals(CollectionSyncStatus.FAILED, startAndRun().status());
        verifyNoInteractions(technicalInfo);
    }

    @Test
    void fileDetailsAreTriedThreeTimesThenCounted() {
        technicalInfoEndsAs(TechnicalInfoStatus.FAILED);

        SyncJobDTO job = startAndRun();

        assertEquals(CollectionSyncStatus.COMPLETED, job.status());
        assertEquals(1, job.failed());
        verify(technicalInfo).requestExtraction("m1", false);
        verify(technicalInfo, times(2)).requestExtraction("m1", true);
    }

    private SyncJobDTO startAndRun() {
        service.start("c1");
        ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
        verify(executor).execute(task.capture());
        task.getValue().run();
        return service.jobs().getFirst();
    }

    private void catalogEndsAs(CollectionSyncStatus status) {
        when(catalog.getProgress("c1")).thenReturn(new CatalogSyncProgress(status, 100, 1, 1));
    }

    private void technicalInfoEndsAs(TechnicalInfoStatus status) {
        MediaTechnicalInfoDTO dto = mock(MediaTechnicalInfoDTO.class);
        when(dto.status()).thenReturn(status);
        when(technicalInfo.getTechnicalInfo("m1")).thenReturn(dto);
    }
}
