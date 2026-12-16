package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.dto.StatisticsDTO;
import com.webvideoplayer.player.dto.StatisticsDTO.Count;
import com.webvideoplayer.player.entities.Collection;
import com.webvideoplayer.player.repositories.StatisticsRepository;
import com.webvideoplayer.player.repositories.StatisticsRepository.MovieRow;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class StatisticsServiceTest {

    private final CollectionService collections = mock(CollectionService.class);
    private final StatisticsRepository repository = mock(StatisticsRepository.class);
    private final StatisticsService service = new StatisticsService(collections, repository);

    @Test
    void noAvailableCollectionsMeansNoQueries() {
        when(collections.getAllCollections()).thenReturn(List.of());

        assertEquals(StatisticsDTO.empty(), service.getStatistics());
        verifyNoInteractions(repository);
    }

    @Test
    void aggregatesMoviesOfAvailableCollections() {
        List<String> ids = List.of("a", "b");
        when(collections.getAllCollections()).thenReturn(List.of(
                new Collection("a", "Small", "unused", null),
                new Collection("b", "Big", "unused", null)));
        when(repository.findMovies(ids)).thenReturn(List.of(
                new MovieRow("a", "Long", 9000L, 1L, 100L, "1080p", "h264", true, 9000L),
                new MovieRow("b", "Heavy", null, 3000L, 900L, "4K", "hevc", false, 120L),
                new MovieRow("b", "Plain", null, null, null, null, null, null, null)));
        when(repository.findYears(ids)).thenReturn(Arrays.asList(1994, 1999, 2011, null));

        StatisticsDTO result = service.getStatistics();

        assertEquals(3, result.movies());
        assertEquals(12000, result.runtimeSeconds());
        assertEquals(1000, result.sizeBytes());
        assertEquals(1, result.watched());
        assertEquals(1, result.inProgress());
        assertEquals(4, result.withMetadata());
        assertEquals(List.of(new Count("1990s", 2), new Count("2010s", 1)), result.decades());
        assertEquals(List.of(new Count("1080p", 1), new Count("4K", 1)), result.resolutions());
        assertEquals("Big", result.collections().get(0).title());
        assertEquals(2, result.collections().get(0).movies());
        assertEquals("Long", result.longest().title());
        assertEquals("Heavy", result.largest().title());
    }
}
