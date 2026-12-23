package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.dto.CatalogSyncProgress;
import com.webvideoplayer.player.dto.MediaTechnicalInfoDTO;
import com.webvideoplayer.player.dto.SyncAllStatusDTO;
import com.webvideoplayer.player.entities.Collection;
import com.webvideoplayer.player.entities.MediaItem;
import com.webvideoplayer.player.enums.CollectionSyncStatus;
import com.webvideoplayer.player.enums.TechnicalInfoStatus;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class SyncAllServiceTest {

    @TempDir
    Path root;

    private final CollectionService collections = mock(CollectionService.class);
    private final MediaCatalogAsyncService catalog = mock(MediaCatalogAsyncService.class);
    private final MediaTechnicalInfoService technicalInfo = mock(MediaTechnicalInfoService.class);
    private final MediaItemRepository items = mock(MediaItemRepository.class);
    private final ExecutorService executor = mock(ExecutorService.class);
    private final SyncAllService service = new SyncAllService(
            collections, catalog, technicalInfo, new TechnicalInfoJobRegistry(), items, executor);

    @BeforeEach
    void setUp() throws IOException {
        Files.createDirectory(root.resolve("Movie"));
        when(collections.getAllAvailableCollections())
                .thenReturn(List.of(new Collection("c1", "Films", root.toString(), null)));
        when(catalog.synchronizeCollectionAsync("c1"))
                .thenReturn(CompletableFuture.completedFuture(null));
        catalogEndsAs(CollectionSyncStatus.COMPLETED);
        MediaItem movie = new MediaItem();
        movie.setId("m1");
        when(items.findByCollection_IdOrderByTitleAsc("c1")).thenReturn(List.of(movie));
        technicalInfoEndsAs(TechnicalInfoStatus.COMPLETED);
    }

    @Test
    void syncsTheCatalogThenTheFileDetails() {
        SyncAllStatusDTO result = startAndRun();

        assertFalse(result.running());
        assertTrue(result.problems().isEmpty());
        verify(catalog).synchronizeCollectionAsync("c1");
        verify(technicalInfo).requestExtraction("m1", false);
    }

    @Test
    void aSecondStartJoinsTheRunningJob() {
        SyncAllStatusDTO first = service.start();
        SyncAllStatusDTO second = service.start();

        assertEquals(first.runId(), second.runId());
        verify(executor, times(1)).execute(any());
    }

    @Test
    void neverScansAFolderThatLooksEmpty() throws IOException {
        Files.delete(root.resolve("Movie"));

        assertEquals(List.of("Films"), startAndRun().problems());
        verify(catalog, never()).synchronizeCollectionAsync(anyString());
    }

    @Test
    void aFailedScanSkipsFileDetails() {
        catalogEndsAs(CollectionSyncStatus.FAILED);

        assertEquals(List.of("Films"), startAndRun().problems());
        verifyNoInteractions(technicalInfo);
    }

    @Test
    void failedFileDetailsAreReported() {
        technicalInfoEndsAs(TechnicalInfoStatus.FAILED);

        assertEquals(List.of("Films"), startAndRun().problems());
    }

    private SyncAllStatusDTO startAndRun() {
        service.start();
        ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
        verify(executor).execute(task.capture());
        task.getValue().run();
        return service.status();
    }

    private void catalogEndsAs(CollectionSyncStatus status) {
        when(catalog.getProgress("c1")).thenReturn(new CatalogSyncProgress(status, 100, 1, 1));
    }

    private void technicalInfoEndsAs(TechnicalInfoStatus status) {
        MediaTechnicalInfoDTO dto = mock(MediaTechnicalInfoDTO.class);
        when(dto.status()).thenReturn(status);
        when(technicalInfo.getTechnicalInfo("m1")).thenReturn(dto);
    }

    private static Runnable any() {
        return org.mockito.ArgumentMatchers.any(Runnable.class);
    }
}
