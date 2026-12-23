package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.dto.CatalogSyncProgress;
import com.webvideoplayer.player.dto.DashboardDTO;
import com.webvideoplayer.player.entities.Collection;
import com.webvideoplayer.player.entities.MediaItem;
import com.webvideoplayer.player.enums.CollectionSyncStatus;
import com.webvideoplayer.player.repositories.DashboardRepository;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class DashboardServiceTest {

    private final CollectionService collections = mock(CollectionService.class);
    private final DashboardRepository repository = mock(DashboardRepository.class);
    private final DashboardService service = new DashboardService(collections, repository,
            new com.webvideoplayer.player.auth.CurrentUser());

    @org.junit.jupiter.api.BeforeEach
    void signedIn() {
        com.webvideoplayer.player.auth.SignedIn.admin();
    }

    @Test
    void noAvailableCollectionsMeansEmptyDashboardAndNoQueries() {
        when(collections.getAllCollections()).thenReturn(List.of());

        assertEquals(DashboardDTO.empty(), service.getDashboard());
        verifyNoInteractions(repository);
    }

    @Test
    void everyQueryIsScopedToAvailableCollections() {
        Collection open = new Collection("open", "Open", "unused", null);
        List<String> ids = List.of("open");
        MediaItem movie = new MediaItem();
        movie.setId("m1");
        movie.setTitle("Movie");
        movie.setCollection(open);
        movie.setLastScannedAt(Instant.parse("2026-01-01T00:00:00Z"));

        when(collections.getAllCollections()).thenReturn(List.of(open));
        when(collections.getCatalogSyncProgress("open")).thenReturn(
                new CatalogSyncProgress(CollectionSyncStatus.IN_PROGRESS, 40, 4, 10));
        when(repository.countMovies(ids)).thenReturn(10L);
        when(repository.sumRuntimeSeconds(ids)).thenReturn(7200L);
        when(repository.sumFileSizeBytes(ids)).thenReturn(5000L);
        when(repository.countWatched(ids, "local")).thenReturn(3L);
        when(repository.findLastScanned(eq(ids), any())).thenReturn(List.of(movie));
        when(repository.findRecentlyAdded(eq(ids), any())).thenReturn(List.of(movie));
        when(repository.findWithoutMetadata(eq(ids), any())).thenReturn(
                new PageImpl<>(List.of(movie), PageRequest.of(0, 1), 8));

        DashboardDTO result = service.getDashboard();

        assertEquals(10, result.movies());
        assertEquals(7200, result.totalRuntimeSeconds());
        assertEquals(5000, result.totalSizeBytes());
        assertEquals(3, result.watched());
        assertEquals(movie.getLastScannedAt(), result.lastScannedAt());
        assertEquals(8, result.missingMetadata());
        assertEquals("m1", result.recentlyAdded().get(0).mediaItemId());
        assertEquals(40, result.collections().get(0).syncPercent());
    }

    private static <T> T eq(T value) {
        return org.mockito.ArgumentMatchers.eq(value);
    }
}
