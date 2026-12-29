package com.webvideoplayer.player.photos;

import com.webvideoplayer.player.entities.PhotoCollection;
import com.webvideoplayer.player.photos.PhotoDtos.PhotoSearchDTO;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Searching while a collection is still being read for the first time. */
class PhotoSearchReadingTest {

    @Test
    void manySearchesReadOnceAndAnswerBeforeTheReadEnds() throws Exception {
        Path root = Path.of("library").toAbsolutePath();
        Path album = root.resolve("Beach");
        Path slow = root.resolve("Slow");
        PhotoCollection collection = new PhotoCollection("c1", "Holidays", root.toString());

        CountDownLatch disk = new CountDownLatch(1);
        PhotoService photos = mock(PhotoService.class);
        when(photos.availableRoots()).thenReturn(List.of(new PhotoService.Root(collection, root)));
        when(photos.relative(any(), any())).thenAnswer(call ->
                root.relativize(call.<Path>getArgument(1)).toString());
        when(photos.countedSummary(anyString())).thenReturn(java.util.Optional.empty());
        when(photos.scan(root)).thenReturn(new PhotoService.Scan(List.of(album, slow), List.of()));
        when(photos.scan(album)).thenReturn(new PhotoService.Scan(List.of(), List.of(album.resolve("sand.jpg"))));
        when(photos.scan(slow)).thenAnswer(call -> {
            disk.await(30, TimeUnit.SECONDS);
            return new PhotoService.Scan(List.of(), List.of(slow.resolve("shell.jpg")));
        });
        PhotoSearchService search = new PhotoSearchService(photos, mock(PhotoLabelService.class));

        try (var requests = Executors.newFixedThreadPool(8)) {
            List<CompletableFuture<PhotoSearchDTO>> answers = IntStream.range(0, 8)
                    .mapToObj(i -> CompletableFuture.supplyAsync(() -> search.searchSoon("sand"), requests))
                    .toList();
            for (var answer : answers) {
                PhotoSearchDTO found = answer.get(10, TimeUnit.SECONDS);
                assertTrue(found.reading(), "says there is more to come");
                assertEquals(1, found.photos().size(), "with what has been read so far");
            }
        }

        disk.countDown();
        PhotoSearchDTO complete = search.search("shell");
        assertFalse(complete.reading());
        assertEquals(1, complete.photos().size());
        verify(photos, times(1)).scan(root);
    }

    @Test
    void listsEveryAlbumAtAnyDepthWithItsPhotosBelow() {
        Path root = Path.of("library").toAbsolutePath();
        Path year = root.resolve("2025");
        Path trip = year.resolve("Trip");
        PhotoCollection collection = new PhotoCollection("c1", "Holidays", root.toString());

        PhotoService photos = mock(PhotoService.class);
        when(photos.availableRoots()).thenReturn(List.of(new PhotoService.Root(collection, root)));
        when(photos.relative(any(), any())).thenAnswer(call ->
                root.relativize(call.<Path>getArgument(1)).toString().replace('\\', '/'));
        when(photos.scan(root)).thenReturn(new PhotoService.Scan(List.of(year), List.of()));
        when(photos.scan(year)).thenReturn(new PhotoService.Scan(List.of(trip), List.of(year.resolve("a.jpg"))));
        when(photos.scan(trip)).thenReturn(new PhotoService.Scan(List.of(), List.of(trip.resolve("b.jpg"))));
        PhotoSearchService search = new PhotoSearchService(photos, mock(PhotoLabelService.class));

        var albums = search.albums("c1").albums();

        assertEquals(List.of("2025", "2025/Trip"), albums.stream().map(PhotoDtos.AlbumHit::path).toList());
        assertEquals(List.of(2, 1), albums.stream().map(PhotoDtos.AlbumHit::photoCount).toList());
        assertThrows(ResponseStatusException.class, () -> search.albums("someone-elses"));
    }
}
