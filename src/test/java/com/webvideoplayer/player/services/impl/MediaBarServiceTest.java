package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.auth.CurrentUser;
import com.webvideoplayer.player.auth.SignedIn;
import com.webvideoplayer.player.dto.MediaBarItemDTO;
import com.webvideoplayer.player.entities.Collection;
import com.webvideoplayer.player.entities.MediaItem;
import com.webvideoplayer.player.repositories.CollectionRepository;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import com.webvideoplayer.player.repositories.MediaMetadataRepository;
import com.webvideoplayer.player.repositories.MediaTechnicalInfoRepository;
import com.webvideoplayer.player.repositories.WatchProgressRepository;
import com.webvideoplayer.player.utils.MediaFilePathResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The banner only looks at the files of as many movies as it needs. */
class MediaBarServiceTest {

    @TempDir
    Path movies;

    @BeforeEach
    void signedIn() {
        SignedIn.admin();
    }

    @Test
    void looksOnlyUntilItHasFive() throws Exception {
        Collection collection = new Collection("c1", "Films", movies.toString(), "x");
        List<MediaItem> library = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            Path folder = Files.createDirectories(movies.resolve("Film " + i));
            Files.writeString(folder.resolve("film.mp4"), "x");
            Files.write(folder.resolve("thumbnail.png"), new byte[] {(byte) 0x89, 'P', 'N', 'G'});
            MediaItem item = new MediaItem();
            item.setId("item-" + i);
            item.setCollection(collection);
            item.setRelativePath("Film " + i + "/film.mp4");
            item.setTitle("Film " + i);
            library.add(item);
        }
        MediaItemRepository items = mock(MediaItemRepository.class);
        when(items.findAll()).thenReturn(library);
        CollectionRepository collections = mock(CollectionRepository.class);
        when(collections.findAll()).thenReturn(List.of(collection));
        MediaFilePathResolver resolver = spy(new MediaFilePathResolver());
        MediaBarService service = new MediaBarService(items, collections,
                mock(MediaMetadataRepository.class), mock(MediaTechnicalInfoRepository.class),
                mock(WatchProgressRepository.class), new CurrentUser(), resolver);

        List<MediaBarItemDTO> first = service.getFeaturedItems();

        assertEquals(5, first.size());
        verify(resolver, times(5)).resolve(anyString(), anyString());
        assertEquals(first, service.getFeaturedItems(), "the same order all day");
    }
}
