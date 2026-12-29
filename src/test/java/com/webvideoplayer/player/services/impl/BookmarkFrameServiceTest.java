package com.webvideoplayer.player.services.impl;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.FileSystemResource;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BookmarkFrameServiceTest {

    private final BookmarkService bookmarks = mock(BookmarkService.class);
    private final CollectionService collections = mock(CollectionService.class);
    private final AtomicInteger cuts = new AtomicInteger();

    private BookmarkFrameService service(Path folder, byte[] picture) throws IOException {
        Path film = Files.writeString(folder.resolve("film.mp4"), "film");
        when(bookmarks.moment("b1")).thenReturn(new BookmarkService.Moment("b1", "m1", 42));
        when(collections.getVideo("m1")).thenReturn(new FileSystemResource(film));
        return new BookmarkFrameService(bookmarks, collections, (video, seconds) -> {
            cuts.incrementAndGet();
            return picture;
        });
    }

    @Test
    void cutsOnceThenRemembersAndWritesNothing(@TempDir Path folder) throws IOException {
        BookmarkFrameService service = service(folder, new byte[]{1, 2, 3});

        assertArrayEquals(new byte[]{1, 2, 3}, service.frame("b1"));
        assertArrayEquals(new byte[]{1, 2, 3}, service.frame("b1"));

        assertEquals(1, cuts.get());
        try (var files = Files.list(folder)) {
            assertEquals(1, files.count());
        }
    }

    @Test
    void aBookmarkOutOfReachIsRefusedEvenWhenItsPictureIsRemembered(@TempDir Path folder) throws IOException {
        BookmarkFrameService service = service(folder, new byte[]{1});
        service.frame("b1");
        when(bookmarks.moment("b1")).thenThrow(new ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND));

        assertThrows(ResponseStatusException.class, () -> service.frame("b1"));
    }

    @Test
    void anEmptyPictureIsNotFoundAndNotRemembered(@TempDir Path folder) throws IOException {
        BookmarkFrameService service = service(folder, new byte[0]);

        assertThrows(ResponseStatusException.class, () -> service.frame("b1"));
        assertThrows(ResponseStatusException.class, () -> service.frame("b1"));
        assertEquals(2, cuts.get());
    }
}
