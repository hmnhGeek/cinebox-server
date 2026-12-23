package com.webvideoplayer.player.photos;

import com.webvideoplayer.player.entities.PhotoCollection;
import com.webvideoplayer.player.photos.PhotoDtos.PhotoStatsDTO;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PhotoStatisticsServiceTest {

    @Test
    void countsOnceAndDoesNotKeepAVisitWaiting() throws Exception {
        Path root = Path.of("library").toAbsolutePath();
        Path album = root.resolve("Beach");
        CountDownLatch disk = new CountDownLatch(1);
        PhotoService photos = mock(PhotoService.class);
        when(photos.availableRoots()).thenReturn(List.of(new PhotoService.Root(
                new PhotoCollection("c1", "Holidays", root.toString()), root)));
        when(photos.relative(any(), any())).thenReturn("Beach");
        when(photos.scan(root)).thenReturn(new PhotoService.Scan(List.of(album), List.of()));
        when(photos.scan(album)).thenAnswer(call -> {
            disk.await(30, TimeUnit.SECONDS);
            return new PhotoService.Scan(List.of(), List.of(album.resolve("a.jpg"), album.resolve("b.jpg")), 30);
        });
        PhotoStatisticsService statistics = new PhotoStatisticsService(photos);

        PhotoStatsDTO first = statistics.statistics(Duration.ofMillis(200));
        PhotoStatsDTO second = statistics.statistics(Duration.ofMillis(200));
        assertTrue(first.partial() && first.counting() && second.partial());
        assertEquals(1, first.collections());

        disk.countDown();
        PhotoStatsDTO done = statistics.statistics(Duration.ofSeconds(20));
        assertFalse(done.partial() || done.counting());
        assertEquals(2, done.photos());
        assertEquals(30, done.sizeBytes());
        assertEquals(1, done.albums());
        verify(photos, times(1)).scan(root);
    }
}
