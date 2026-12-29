package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.db.WriteTurns;
import com.webvideoplayer.player.entities.MediaItem;
import com.webvideoplayer.player.entities.MediaTechnicalInfo;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import com.webvideoplayer.player.repositories.MediaTechnicalInfoRepository;
import com.webvideoplayer.player.utils.MediaFilePathResolver;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A save made while someone else is saving would make theirs fail, so it waits. */
class TechnicalInfoTakesTurnsTest {

    @Test
    void theScanWaitsForItsTurnBeforeSaving() throws Exception {
        MediaItemRepository items = mock(MediaItemRepository.class);
        MediaTechnicalInfoRepository records = mock(MediaTechnicalInfoRepository.class);
        when(records.findByMediaItem_Id("one")).thenReturn(Optional.of(new MediaTechnicalInfo()));
        when(items.findWithCollectionById("one")).thenReturn(Optional.of(new MediaItem()));
        WriteTurns turns = new WriteTurns();
        MediaTechnicalInfoWorker worker = new MediaTechnicalInfoWorker(items, records,
                mock(MediaFilePathResolver.class), mock(FFprobeService.class),
                mock(TechnicalInfoJobRegistry.class), turns);

        turns.take();
        CompletableFuture<Void> scan;
        try {
            scan = CompletableFuture.runAsync(() -> worker.extractAsync("one"));
            Thread.sleep(300);
            verify(records, never()).save(any());
        } finally {
            turns.release();
        }

        scan.get(5, TimeUnit.SECONDS);
        verify(records, timeout(1000).atLeastOnce()).save(any());
    }
}
