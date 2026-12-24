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
    private final StatisticsService service = new StatisticsService(collections, repository,
            new com.webvideoplayer.player.auth.CurrentUser());

    @org.junit.jupiter.api.BeforeEach
    void signedIn() {
        com.webvideoplayer.player.auth.SignedIn.admin();
    }

    @Test
    void noAvailableCollectionsMeansNoQueries() {
        when(collections.getMovieCollections()).thenReturn(List.of());

        assertEquals(StatisticsDTO.empty(List.of()), service.getStatistics(null));
        verifyNoInteractions(repository);
    }

    @Test
    void aFilterNarrowsEveryQueryToTheSelectedCollections() {
        when(collections.getMovieCollections()).thenReturn(List.of(
                new Collection("a", "Small", "unused", null),
                new Collection("b", "Big", "unused", null)));

        StatisticsDTO result = service.getStatistics(List.of("b", "unavailable"));

        List<String> ids = List.of("b");
        verify(repository).findMovies(ids, "local");
        verify(repository).findYears(ids);
        verify(repository).countTags(eq(ids), any());
        assertEquals(1, result.collections().size());
        assertEquals(2, result.available().size());
    }

    @Test
    void selectingOnlyUnavailableCollectionsRunsNoQueries() {
        when(collections.getMovieCollections()).thenReturn(List.of(
                new Collection("a", "Small", "unused", null)));

        StatisticsDTO result = service.getStatistics(List.of("unavailable"));

        assertEquals(0, result.movies());
        assertEquals(1, result.available().size());
        verifyNoInteractions(repository);
    }

    private static <T> T eq(T value) {
        return org.mockito.ArgumentMatchers.eq(value);
    }

    private static <T> T any() {
        return org.mockito.ArgumentMatchers.any();
    }

    @Test
    void namesBelowTheTopTenAreCountedAsOthers() {
        when(collections.getMovieCollections()).thenReturn(List.of(
                new Collection("a", "Small", "unused", null)));
        List<Count> genres = java.util.stream.IntStream.rangeClosed(1, 14)
                .mapToObj(i -> new Count("Genre " + i, 15 - i))
                .toList();
        when(repository.countGenres(eq(List.of("a")), any())).thenReturn(genres);

        StatisticsDTO result = service.getStatistics(null);

        assertEquals(10, result.genres().size());
        assertEquals(4 + 3 + 2 + 1, result.others().get("genres"));
        assertEquals(0, result.others().get("tags"));
    }

    @Test
    void everyMovieIsAnArtworkCandidate() {
        when(collections.getMovieCollections()).thenReturn(List.of(
                new Collection("a", "Small", "unused", null)));
        when(repository.findMovies(List.of("a"), "local")).thenReturn(java.util.stream.IntStream.range(0, 75)
                .mapToObj(i -> new MovieRow("m" + i, "a", "Film " + i,
                        null, null, null, null, null, null, null))
                .toList());

        StatisticsDTO result = service.getStatistics(null);

        assertEquals(75, result.artwork().size());
        assertEquals(75, result.collections().get(0).artwork().size());
    }

    @Test
    void aggregatesMoviesOfAvailableCollections() {
        List<String> ids = List.of("a", "b");
        when(collections.getMovieCollections()).thenReturn(List.of(
                new Collection("a", "Small", "unused", null),
                new Collection("b", "Big", "unused", null)));
        when(repository.findMovies(ids, "local")).thenReturn(List.of(
                new MovieRow("m1", "a", "Long", 9000L, 1L, 100L, "1080p", "h264", true, 9000L),
                new MovieRow("m2", "b", "Heavy", null, 3000L, 900L, "4K", "hevc", false, 120L),
                new MovieRow("m3", "b", "Plain", null, null, null, null, null, null, null)));
        when(repository.findYears(ids)).thenReturn(Arrays.asList(1994, 1999, 2011, null));

        StatisticsDTO result = service.getStatistics(null);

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
        assertEquals("m1", result.longest().id());
        assertEquals(List.of("m2", "m3"), result.collections().get(0).artwork());
        assertEquals(List.of("m2", "m1", "m3"), result.artwork());
    }
}
