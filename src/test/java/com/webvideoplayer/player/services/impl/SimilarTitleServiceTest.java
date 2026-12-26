package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.dto.GenreDTO;
import com.webvideoplayer.player.dto.PersonDTO;
import com.webvideoplayer.player.dto.SimilarTitleDTO;
import com.webvideoplayer.player.dto.StudioDTO;
import com.webvideoplayer.player.dto.VideoMetadata;
import com.webvideoplayer.player.entities.Collection;
import com.webvideoplayer.player.entities.MediaItem;
import com.webvideoplayer.player.enums.CollectionType;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SimilarTitleServiceTest {

    private CollectionService collections;
    private MediaItemRepository items;
    private SimilarTitleService service;

    @BeforeEach
    void setUp() {
        collections = mock(CollectionService.class);
        items = mock(MediaItemRepository.class);
        service = new SimilarTitleService(collections, items);

        Collection films = collection("films", CollectionType.MOVIES);
        Collection videos = collection("videos", CollectionType.VIDEOS);
        when(collections.getAllCollections()).thenReturn(List.of(films, videos));

        when(collections.mapToVideoMetadata(anyList())).thenAnswer(call -> {
            List<MediaItem> asked = call.getArgument(0);
            return asked.stream().map(item -> VideoMetadata.builder()
                    .id(item.getId())
                    .collectionId(item.getCollection().getId())
                    .title(item.getTitle())
                    .directors(item.getId().equals("this") ? List.of(new PersonDTO("d", "D")) : List.of())
                    .genres(item.getId().equals("this") ? List.of(new GenreDTO("g", "G")) : List.of())
                    .studios(item.getId().equals("this") ? List.of(new StudioDTO("s", "S")) : List.of())
                    .build()).toList();
        });
    }

    @Test
    void ranksBySharedPartsAndLeavesOutItselfAndAStudioAlone() {
        MediaItem self = film("this", "This", "films");
        MediaItem both = film("both", "Zebra", "films");
        MediaItem genre = film("genre", "Apple", "films");
        MediaItem studio = film("studio", "Studio only", "films");
        when(items.findById("this")).thenReturn(Optional.of(self));
        when(items.findVideosByDirector(eq("d"), anyList(), any())).thenReturn(page(self, both));
        when(items.findVideosByGenre(eq("g"), anyList(), any())).thenReturn(page(self, both, genre));
        when(items.findVideosByStudio(eq("s"), anyList(), any())).thenReturn(page(self, studio));

        assertEquals(List.of("both", "genre"),
                service.similarTo("this").stream().map(SimilarTitleDTO::id).toList());
    }

    @Test
    void aFilmTheViewerMayNotSeeHasNoSimilarFilms() {
        MediaItem hidden = film("hidden", "Hidden", "elsewhere");
        when(items.findById("hidden")).thenReturn(Optional.of(hidden));

        assertTrue(service.similarTo("hidden").isEmpty());
    }

    @Test
    void aPlainVideoHasNoSimilarFilms() {
        MediaItem clip = film("clip", "Clip", "videos");
        when(items.findById("clip")).thenReturn(Optional.of(clip));

        assertTrue(service.similarTo("clip").isEmpty());
    }

    private static Collection collection(String id, CollectionType type) {
        Collection collection = mock(Collection.class);
        when(collection.getId()).thenReturn(id);
        when(collection.kind()).thenReturn(type);
        return collection;
    }

    private static MediaItem film(String id, String title, String collectionId) {
        Collection collection = mock(Collection.class);
        when(collection.getId()).thenReturn(collectionId);
        MediaItem item = mock(MediaItem.class);
        when(item.getId()).thenReturn(id);
        when(item.getTitle()).thenReturn(title);
        when(item.getCollection()).thenReturn(collection);
        return item;
    }

    private static PageImpl<MediaItem> page(MediaItem... items) {
        return new PageImpl<>(Arrays.asList(items));
    }
}
