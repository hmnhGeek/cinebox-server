package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.auth.CurrentUser;
import com.webvideoplayer.player.entities.Playlist;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import com.webvideoplayer.player.repositories.MediaMetadataRepository;
import com.webvideoplayer.player.repositories.PlaylistItemRepository;
import com.webvideoplayer.player.repositories.PlaylistRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PlaylistServiceTest {

    private PlaylistRepository playlists;
    private PlaylistItemRepository entries;
    private PlaylistService service;

    @BeforeEach
    void setUp() {
        playlists = mock(PlaylistRepository.class);
        entries = mock(PlaylistItemRepository.class);
        CurrentUser user = mock(CurrentUser.class);
        when(user.id()).thenReturn("me");
        service = new PlaylistService(playlists, entries, mock(MediaItemRepository.class),
                mock(MediaMetadataRepository.class), mock(CollectionService.class), user);
    }

    @Test
    void anotherPersonsPlaylistCannotBeChanged() {
        when(playlists.findByIdAndOwnerId("theirs", "me")).thenReturn(Optional.empty());

        assertThrows(ResponseStatusException.class, () -> service.delete("theirs"));
        assertThrows(ResponseStatusException.class, () -> service.add("theirs", "film"));
        assertThrows(ResponseStatusException.class, () -> service.remove("theirs", "film"));
        assertThrows(ResponseStatusException.class, () -> service.rename("theirs", "Mine"));

        verify(entries, never()).deleteByPlaylist_Id(any());
        verify(entries, never()).deleteByPlaylist_IdAndMediaItem_Id(any(), any());
        verify(entries, never()).save(any());
    }

    @Test
    void aNameIsTrimmedAndMayNotBeBlankOrVeryLong() {
        when(playlists.save(any())).thenAnswer(call -> call.getArgument(0, Playlist.class));

        assertEquals("Weekend", service.create("  Weekend ").name());
        assertThrows(ResponseStatusException.class, () -> service.create("   "));
        assertThrows(ResponseStatusException.class, () -> service.create("x".repeat(81)));
    }
}
