package com.webvideoplayer.player.services;

import com.webvideoplayer.player.auth.SignedIn;
import com.webvideoplayer.player.dto.FavoriteCollectionDTO;
import com.webvideoplayer.player.dto.FavoriteStatusDTO;
import com.webvideoplayer.player.entities.Collection;
import com.webvideoplayer.player.entities.Favorite;
import com.webvideoplayer.player.entities.MediaItem;
import com.webvideoplayer.player.repositories.FavoriteRepository;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import com.webvideoplayer.player.repositories.MediaMetadataRepository;
import com.webvideoplayer.player.services.impl.CollectionService;
import com.webvideoplayer.player.auth.CurrentUser;
import com.webvideoplayer.player.services.impl.FavoriteService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FavoriteServiceTest {

    private FavoriteRepository favorites;
    private MediaItemRepository items;
    private CollectionService collections;
    private FavoriteService service;

    @BeforeEach
    void setUp() {
        SignedIn.admin();
        favorites = mock(FavoriteRepository.class);
        items = mock(MediaItemRepository.class);
        collections = mock(CollectionService.class);
        service = new FavoriteService(
                favorites,
                items,
                mock(MediaMetadataRepository.class),
                collections,
                new CurrentUser()
        );
    }

    @Test
    void addingStoresOneFavouriteForTheCurrentOwner() {
        when(items.findById("m1")).thenReturn(Optional.of(new MediaItem()));
        when(favorites.existsByOwnerIdAndMediaItem_Id("local", "m1"))
                .thenReturn(false);

        FavoriteStatusDTO result = service.add("m1");

        assertTrue(result.favorite());
        verify(favorites).save(any(Favorite.class));
    }

    @Test
    void addingTwiceDoesNotCreateADuplicate() {
        when(items.findById("m1")).thenReturn(Optional.of(new MediaItem()));
        when(favorites.existsByOwnerIdAndMediaItem_Id("local", "m1"))
                .thenReturn(true);

        assertTrue(service.add("m1").favorite());
        verify(favorites, never()).save(any(Favorite.class));
    }

    @Test
    void addingAnUnknownMovieIsNotFound() {
        when(items.findById("nope")).thenReturn(Optional.empty());

        assertThrows(ResponseStatusException.class, () -> service.add("nope"));
        verify(favorites, never()).save(any(Favorite.class));
    }

    @Test
    void removingOnlyAffectsTheCurrentOwner() {
        assertEquals(false, service.remove("m1").favorite());
        verify(favorites).deleteByOwnerIdAndMediaItem_Id("local", "m1");
    }

    @Test
    void listIsEmptyWhenNoCollectionIsAvailable() {
        when(collections.getAvailableCollectionIds()).thenReturn(List.of());

        assertTrue(service.list(PageRequest.of(0, 10)).isEmpty());
        verify(favorites, never())
                .findByOwnerIdAndMediaItem_Collection_IdInOrderByCreatedAtDesc(
                        any(), any(), any());
    }

    @Test
    void listForOneCollectionQueriesOnlyThatCollection() {
        when(collections.getAvailableCollectionIds())
                .thenReturn(List.of("a", "b"));
        when(favorites
                .findByOwnerIdAndMediaItem_Collection_IdInOrderByCreatedAtDesc(
                        any(), any(), any()))
                .thenReturn(Page.empty());

        service.list(PageRequest.of(0, 10), "b", null);

        verify(favorites)
                .findByOwnerIdAndMediaItem_Collection_IdInOrderByCreatedAtDesc(
                        "local", List.of("b"), PageRequest.of(0, 10));
    }

    @Test
    void anUnavailableCollectionCannotBeAskedFor() {
        when(collections.getAvailableCollectionIds()).thenReturn(List.of("a"));

        assertTrue(service.list(PageRequest.of(0, 10), "locked", null).isEmpty());
        verify(favorites, never())
                .findByOwnerIdAndMediaItem_Collection_IdInOrderByCreatedAtDesc(
                        any(), any(), any());
    }

    @Test
    void onlyAvailableCollectionsWithFavouritesAreOfferedByName() {
        when(favorites.countPerCollectionByOwnerId("local")).thenReturn(List.of(
                new Object[]{"z", 2L},
                new Object[]{"a", 1L},
                new Object[]{"locked", 5L}));
        List<Collection> available = List.of(
                collection("z", "Zulu"),
                collection("a", "alpha"),
                collection("e", "Empty"));
        when(collections.getAllCollections()).thenReturn(available);

        assertEquals(
                List.of(new FavoriteCollectionDTO("a", "alpha", 1, "MOVIES"),
                        new FavoriteCollectionDTO("z", "Zulu", 2, "MOVIES")),
                service.collections());
    }

    @Test
    void listForOneKindQueriesOnlyCollectionsOfThatKind() {
        Collection clips = collection("v", "Clips");
        clips.setType("VIDEOS");
        List<Collection> all = List.of(collection("f", "Films"), clips);
        when(collections.getAllCollections()).thenReturn(all);
        when(collections.getAvailableCollectionIds()).thenReturn(List.of("f", "v"));
        when(favorites
                .findByOwnerIdAndMediaItem_Collection_IdInOrderByCreatedAtDesc(
                        any(), any(), any()))
                .thenReturn(Page.empty());

        service.list(PageRequest.of(0, 10), null, "VIDEOS");

        verify(favorites)
                .findByOwnerIdAndMediaItem_Collection_IdInOrderByCreatedAtDesc(
                        "local", List.of("v"), PageRequest.of(0, 10));
    }

    private static Collection collection(String id, String title) {
        Collection collection = new Collection();
        collection.setId(id);
        collection.setTitle(title);
        return collection;
    }
}
