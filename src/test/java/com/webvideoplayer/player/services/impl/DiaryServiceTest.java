package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.auth.CurrentUser;
import com.webvideoplayer.player.dto.DiaryDtos.EntryRequest;
import com.webvideoplayer.player.entities.Collection;
import com.webvideoplayer.player.enums.CollectionType;
import com.webvideoplayer.player.entities.DiaryEntry;
import com.webvideoplayer.player.entities.MediaItem;
import com.webvideoplayer.player.repositories.DiaryEntryRepository;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import com.webvideoplayer.player.repositories.MediaRatingRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DiaryServiceTest {

    private final DiaryEntryRepository entries = mock(DiaryEntryRepository.class);
    private final MediaRatingRepository ratings = mock(MediaRatingRepository.class);
    private final MediaItemRepository items = mock(MediaItemRepository.class);
    private final CollectionService collections = mock(CollectionService.class);
    private final CurrentUser currentUser = mock(CurrentUser.class);
    private final DiaryService diary = new DiaryService(entries, ratings, items, collections, currentUser);

    private final Collection movies = new Collection();
    private final MediaItem film = new MediaItem();

    @BeforeEach
    void setUp() {
        movies.setId("c1");
        movies.setType(CollectionType.MOVIES.name());
        film.setId("m1");
        film.setCollection(movies);
        when(currentUser.id()).thenReturn("me");
        when(items.findById("m1")).thenReturn(Optional.of(film));
        when(entries.save(any())).thenAnswer(call -> call.getArgument(0));
    }

    @Test
    void finishingAFilmAddsOneEntryADay() {
        String today = LocalDate.now().toString();

        diary.recordFinished("me", film);
        var saved = ArgumentCaptor.forClass(DiaryEntry.class);
        verify(entries).save(saved.capture());
        assertEquals(today, saved.getValue().getWatchedOn());

        when(entries.existsByOwnerIdAndMediaItem_IdAndWatchedOn("me", "m1", today)).thenReturn(true);
        diary.recordFinished("me", film);
        verify(entries).save(any());
    }

    @Test
    void onlyFilmsGoInTheDiary() {
        movies.setType(CollectionType.VIDEOS.name());

        diary.recordFinished("me", film);
        assertThrows(ResponseStatusException.class, () -> diary.rate("m1", 8));
        verify(entries, never()).save(any());
        verify(ratings, never()).save(any());
    }

    @Test
    void refusesABadRatingDayOrNote() {
        assertThrows(ResponseStatusException.class, () -> diary.rate("m1", 0));
        assertThrows(ResponseStatusException.class, () -> diary.rate("m1", 11));
        for (var request : List.of(
                new EntryRequest("yesterday", null),
                new EntryRequest(LocalDate.now().plusDays(2).toString(), null),
                new EntryRequest("2020-01-01", "x".repeat(501)))) {
            assertThrows(ResponseStatusException.class, () -> diary.add("m1", request));
        }
        verify(entries, never()).save(any());
    }

    @Test
    void someoneElsesEntryIsNotFound() {
        when(entries.findByIdAndOwnerId("e1", "me")).thenReturn(Optional.empty());

        assertThrows(ResponseStatusException.class, () -> diary.delete("e1"));
        verify(entries, never()).delete(any(DiaryEntry.class));
    }
}
