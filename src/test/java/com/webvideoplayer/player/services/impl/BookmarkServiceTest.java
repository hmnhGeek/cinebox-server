package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.auth.CurrentUser;
import com.webvideoplayer.player.entities.MediaBookmark;
import com.webvideoplayer.player.entities.MediaItem;
import com.webvideoplayer.player.repositories.MediaBookmarkRepository;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BookmarkServiceTest {

    private final MediaBookmarkRepository bookmarks = mock(MediaBookmarkRepository.class);
    private final MediaItemRepository items = mock(MediaItemRepository.class);
    private final CurrentUser currentUser = mock(CurrentUser.class);
    private final BookmarkService service =
            new BookmarkService(bookmarks, items, mock(CollectionService.class), currentUser);

    @BeforeEach
    void setUp() {
        when(currentUser.id()).thenReturn("me");
        when(items.findById("m1")).thenReturn(Optional.of(new MediaItem()));
        when(bookmarks.save(any())).thenAnswer(call -> call.getArgument(0));
    }

    @Test
    void savesAMomentWithATidiedNote() {
        assertEquals("The chase", service.add("m1", 90L, "  The chase ").note());
        assertNull(service.add("m1", 0L, "   ").note());
    }

    @Test
    void refusesABadMomentNoteOrTooMany() {
        assertThrows(ResponseStatusException.class, () -> service.add("m1", -1L, null));
        assertThrows(ResponseStatusException.class, () -> service.add("m1", null, null));
        assertThrows(ResponseStatusException.class, () -> service.add("m1", 1L, "x".repeat(101)));
        when(bookmarks.countByOwnerIdAndMediaItem_Id("me", "m1")).thenReturn(40L);
        assertThrows(ResponseStatusException.class, () -> service.add("m1", 1L, null));
        verify(bookmarks, never()).save(any());
    }

    @Test
    void someoneElsesBookmarkIsNotFound() {
        when(bookmarks.findByIdAndOwnerId("b1", "me")).thenReturn(Optional.empty());

        assertThrows(ResponseStatusException.class, () -> service.delete("b1"));
        verify(bookmarks, never()).delete(any(MediaBookmark.class));
    }
}
