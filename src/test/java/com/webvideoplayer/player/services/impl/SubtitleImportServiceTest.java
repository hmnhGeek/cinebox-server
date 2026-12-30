package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.dto.AssistantDtos.ChatResponse;
import com.webvideoplayer.player.entities.Collection;
import com.webvideoplayer.player.entities.MediaItem;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SubtitleImportServiceTest {

    private final MediaItemRepository items = mock(MediaItemRepository.class);
    private final SubtitleService subtitles = mock(SubtitleService.class);
    private final SubtitleImportService service = new SubtitleImportService(items, subtitles);
    private final Collection films = mock(Collection.class);

    private MediaItem film(String id, String title) {
        MediaItem item = mock(MediaItem.class);
        when(item.getId()).thenReturn(id);
        when(item.getTitle()).thenReturn(title);
        return item;
    }

    private ChatResponse prepare(Path file, String words) {
        when(films.getId()).thenReturn("c1");
        List<MediaItem> all = List.of(film("m1", "Heat"), film("m2", "Heat 2"), film("m3", "Up"));
        when(items.findByCollection_IdOrderByTitleAsc("c1")).thenReturn(all);
        return service.prepare(file.toString(), words, List.of(films));
    }

    @Test
    void nothingIsAddedUntilAnOfferedFilmIsConfirmed(@TempDir Path folder) throws IOException {
        Path file = Files.writeString(folder.resolve("download.srt"), "text");
        when(subtitles.add(anyString(), anyString(), any(), any()))
                .thenReturn(new SubtitleService.Track("t", "English", "en", false));

        ChatResponse offer = prepare(file, "add this to heat 2 please");

        assertEquals("SUBTITLE_CONFIRM", offer.action());
        assertEquals(List.of("m2", "m1"), offer.importPlan().candidates().stream().map(c -> c.id()).toList());
        assertEquals("download.srt", offer.importPlan().fileName());
        verify(subtitles, never()).add(anyString(), anyString(), any(), any());

        String token = offer.importPlan().token();
        assertTrue(service.confirm(token, "m2", "en").reply().contains("English"));
        verify(subtitles).add(eq("m2"), eq("download.srt"), any(), eq("en"));
        assertTrue(Files.exists(file));
        assertThrows(ResponseStatusException.class, () -> service.confirm(token, "m2", "en"));
    }

    @Test
    void aFilmThatWasNotOfferedIsRefused(@TempDir Path folder) throws IOException {
        Path file = Files.writeString(folder.resolve("Heat.srt"), "text");
        String token = prepare(file, "").importPlan().token();

        assertThrows(ResponseStatusException.class, () -> service.confirm(token, "m3", null));
        verify(subtitles, never()).add(anyString(), anyString(), any(), any());
    }
}
