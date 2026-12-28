package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.auth.CurrentUser;
import com.webvideoplayer.player.dto.PlaylistCoverPickDTO;
import com.webvideoplayer.player.dto.PlaylistSummaryDTO;
import com.webvideoplayer.player.entities.MediaItem;
import com.webvideoplayer.player.entities.Playlist;
import com.webvideoplayer.player.entities.PlaylistItem;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import com.webvideoplayer.player.repositories.MediaMetadataRepository;
import com.webvideoplayer.player.repositories.PlaylistItemRepository;
import com.webvideoplayer.player.repositories.PlaylistRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PlaylistServiceTest {

    private PlaylistRepository playlists;
    private PlaylistItemRepository entries;
    private PlaylistService service;
    private CollectionService collections;

    @BeforeEach
    void setUp() {
        playlists = mock(PlaylistRepository.class);
        entries = mock(PlaylistItemRepository.class);
        CurrentUser user = mock(CurrentUser.class);
        when(user.id()).thenReturn("me");
        collections = mock(CollectionService.class);
        GalleryService gallery = mock(GalleryService.class);
        service = new PlaylistService(playlists, entries, mock(MediaItemRepository.class),
                mock(MediaMetadataRepository.class), collections, user, gallery);
        when(gallery.canShow(any(), any())).thenReturn(true);
    }

    @Test
    void anotherPersonsPlaylistCannotBeChanged() {
        when(playlists.findByIdAndOwnerId("theirs", "me")).thenReturn(Optional.empty());

        assertThrows(ResponseStatusException.class, () -> service.delete("theirs"));
        assertThrows(ResponseStatusException.class, () -> service.add("theirs", "film"));
        assertThrows(ResponseStatusException.class, () -> service.remove("theirs", "film"));
        assertThrows(ResponseStatusException.class, () -> service.update("theirs", "Mine", null));

        verify(entries, never()).deleteByPlaylist_Id(any());
        verify(entries, never()).deleteByPlaylist_IdAndMediaItem_Id(any(), any());
        verify(entries, never()).save(any());
    }

    @Test
    void aNameIsTrimmedAndMayNotBeBlankOrVeryLong() {
        when(playlists.save(any())).thenAnswer(call -> call.getArgument(0, Playlist.class));

        assertEquals("Weekend", service.create("  Weekend ", null).name());
        assertThrows(ResponseStatusException.class, () -> service.create("   ", null));
        assertThrows(ResponseStatusException.class, () -> service.create("x".repeat(81), null));
    }

    @Test
    void aPlaylistWithNothingAvailableIsHiddenButAnEmptyOneIsNot() {
        Playlist away = playlist("away");
        Playlist empty = playlist("empty");
        when(playlists.findByOwnerIdOrderByCreatedAtDesc("me")).thenReturn(List.of(away, empty));
        when(playlists.findByIdAndOwnerId("away", "me")).thenReturn(Optional.of(away));

        com.webvideoplayer.player.entities.Collection elsewhere =
                new com.webvideoplayer.player.entities.Collection();
        elsewhere.setId("locked");
        MediaItem item = new MediaItem();
        item.setId("film");
        item.setCollection(elsewhere);
        PlaylistItem entry = new PlaylistItem();
        entry.setMediaItem(item);
        when(entries.findByPlaylist_IdOrderByAddedAtAsc("away")).thenReturn(List.of(entry));
        when(collections.getAvailableCollectionIds()).thenReturn(List.of());

        assertEquals(List.of("empty"), service.list().stream().map(PlaylistSummaryDTO::id).toList());
        assertThrows(ResponseStatusException.class, () -> service.get("away"));
        assertThrows(ResponseStatusException.class, () -> service.delete("away"));
        verify(entries, never()).deleteByPlaylist_Id(any());

        when(collections.getAvailableCollectionIds()).thenReturn(List.of("locked"));
        assertEquals(2, service.list().size());
    }

    @Test
    void aStarMovesAPlaylistToTheFrontAndCanBeTakenBack() {
        Playlist newer = playlist("newer");
        Playlist older = playlist("older");
        when(playlists.findByOwnerIdOrderByCreatedAtDesc("me")).thenReturn(List.of(newer, older));
        when(playlists.findByIdAndOwnerId("older", "me")).thenReturn(Optional.of(older));

        service.setStar("older", true);
        assertEquals(List.of("older", "newer"),
                service.list().stream().map(PlaylistSummaryDTO::id).toList());
        assertThrows(ResponseStatusException.class, () -> service.setStar("theirs", true));

        service.setStar("older", false);
        assertNull(older.getStarredAt());
        assertEquals(List.of("newer", "older"),
                service.list().stream().map(PlaylistSummaryDTO::id).toList());
    }

    @Test
    void theCardShowsUpToFourChosenPicturesInTheirOrder() {
        Playlist mine = playlist("mine");
        when(playlists.findByIdAndOwnerId("mine", "me")).thenReturn(Optional.of(mine));
        when(playlists.findByOwnerIdOrderByCreatedAtDesc("me")).thenReturn(List.of(mine));
        com.webvideoplayer.player.entities.Collection films =
                new com.webvideoplayer.player.entities.Collection();
        films.setId("films");
        films.setType("MOVIES");
        List<PlaylistItem> held = java.util.stream.IntStream.range(0, 6).mapToObj(number -> {
            MediaItem item = new MediaItem();
            item.setId("film-" + number);
            item.setCollection(films);
            PlaylistItem entry = new PlaylistItem();
            entry.setMediaItem(item);
            return entry;
        }).toList();
        when(entries.findByPlaylist_IdOrderByAddedAtAsc("mine")).thenReturn(held);
        when(collections.getAvailableCollectionIds()).thenReturn(List.of("films"));
        List<PlaylistCoverPickDTO> picks = List.of(
                new PlaylistCoverPickDTO("film-3", "still"),
                new PlaylistCoverPickDTO("film-1", null));

        service.setCover("mine", picks);
        PlaylistSummaryDTO shown = service.list().get(0);

        assertEquals(picks, shown.coverPicks());
        assertEquals(4, shown.posterUrls().size());
        assertEquals("/api/v1/collections/films/videos/film-3/gallery/still",
                shown.posterUrls().get(0));
        assertThrows(ResponseStatusException.class, () -> service.setCover("mine",
                List.of(new PlaylistCoverPickDTO("elsewhere", null))));
        assertThrows(ResponseStatusException.class, () -> service.setCover("mine",
                java.util.Collections.nCopies(2, picks.get(0))));
        assertThrows(ResponseStatusException.class, () -> service.setCover("theirs", picks));

        service.setCover("mine", List.of());
        assertNull(mine.getCoverPicks());
    }

    @Test
    void playlistsWithTheSameTitlesGetDifferentPictures() {
        when(playlists.findByOwnerIdOrderByCreatedAtDesc("me"))
                .thenReturn(List.of(playlist("second"), playlist("first")));
        com.webvideoplayer.player.entities.Collection films =
                new com.webvideoplayer.player.entities.Collection();
        films.setId("films");
        List<PlaylistItem> held = java.util.stream.IntStream.range(0, 8).mapToObj(number -> {
            MediaItem item = new MediaItem();
            item.setId("film-" + number);
            item.setCollection(films);
            PlaylistItem entry = new PlaylistItem();
            entry.setMediaItem(item);
            return entry;
        }).toList();
        when(entries.findByPlaylist_IdOrderByAddedAtAsc(any())).thenReturn(held);
        when(collections.getAvailableCollectionIds()).thenReturn(List.of("films"));

        List<PlaylistSummaryDTO> shown = service.list();

        assertNotEquals(shown.get(0).posterUrls().get(0), shown.get(1).posterUrls().get(0));
        assertNotEquals(shown.get(0).posterUrls(), shown.get(1).posterUrls());
    }

    private static Playlist playlist(String id) {
        Playlist playlist = new Playlist();
        playlist.setId(id);
        playlist.setName(id);
        return playlist;
    }

    @Test
    void aDescriptionIsOptionalAndLimited() {
        when(playlists.save(any())).thenAnswer(call -> call.getArgument(0, Playlist.class));
        ArgumentCaptor<Playlist> saved = ArgumentCaptor.forClass(Playlist.class);

        service.create("One", "   ");
        service.create("Two", "  Rainy Sundays ");

        verify(playlists, times(2)).save(saved.capture());
        assertNull(saved.getAllValues().get(0).getDescription());
        assertEquals("Rainy Sundays", saved.getAllValues().get(1).getDescription());
        assertThrows(ResponseStatusException.class, () -> service.create("Three", "x".repeat(501)));
    }

    @Test
    void aStoryNeedsAMoodIsLimitedAndABlankOneRemovesIt() {
        Playlist mine = playlist("mine");
        when(playlists.findByIdAndOwnerId("mine", "me")).thenReturn(Optional.of(mine));

        service.saveStory("mine", "  The Last Light ", " A lamp unlit ", "  Once.\r\n\r\nTwice.  ", "golden");
        assertEquals("The Last Light", mine.getStoryTitle());
        assertEquals("A lamp unlit", mine.getStoryTagline());
        assertEquals("Once.\n\nTwice.", mine.getStory());
        assertEquals("golden", mine.getStoryMood());

        assertThrows(ResponseStatusException.class, () -> service.saveStory("mine", "Title", null, "x", null));

        assertThrows(ResponseStatusException.class, () -> service.saveStory("mine", "  ", null, "x", "golden"));
        assertThrows(ResponseStatusException.class, () -> service.saveStory("mine", "Title", null, "x", "loud"));
        assertThrows(ResponseStatusException.class,
                () -> service.saveStory("mine", "Title", null, "x".repeat(5001), "golden"));
        assertThrows(ResponseStatusException.class,
                () -> service.saveStory("mine", "x".repeat(101), null, "x", "golden"));
        assertThrows(ResponseStatusException.class, () -> service.saveStory("theirs", "Title", null, "x", "golden"));

        service.saveStory("mine", "Kept?", "Kept?", "   ", null);
        assertNull(mine.getStoryTitle());
        assertNull(mine.getStoryTagline());
        assertNull(mine.getStory());
        assertNull(mine.getStoryMood());
    }
}
