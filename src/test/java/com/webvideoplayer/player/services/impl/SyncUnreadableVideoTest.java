package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.entities.Collection;
import com.webvideoplayer.player.entities.MediaItem;
import com.webvideoplayer.player.repositories.CollectionRepository;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import com.webvideoplayer.player.utils.VideoDurationUtils;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mockStatic;

/** A video whose length cannot be read is still listed, and such a scan removes nothing. */
@SpringBootTest
class SyncUnreadableVideoTest {

    private static final Path DIR;

    static {
        try {
            DIR = Files.createTempDirectory("cinebox-sync-test");
        } catch (IOException ex) {
            throw new ExceptionInInitializerError(ex);
        }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("cinebox.database.path", () -> DIR.resolve("test.db").toString());
        r.add("cinebox.database.key-file", () -> DIR.resolve("db.key").toString());
        r.add("cinebox.person-profiles.storage.root", () -> DIR.resolve("profiles").toString());
        r.add("cinebox.person-profiles.storage.key-file", () -> DIR.resolve("img.key").toString());
    }

    @Autowired CollectionRepository collections;
    @Autowired MediaItemRepository items;
    @Autowired MediaCatalogSyncService sync;

    @Test
    void keepsEverythingWhenALengthCannotBeRead() throws Exception {
        Path movies = Files.createDirectories(DIR.resolve("movies"));
        Path good = film(movies, "Good");
        Path gone = film(movies, "Gone");
        String id = collections.save(new Collection(null, "Films", movies.toString(), "x")).getId();

        try (MockedStatic<VideoDurationUtils> probe = mockStatic(VideoDurationUtils.class)) {
            probe.when(() -> VideoDurationUtils.getDuration(any())).thenReturn(90.0);
            sync.synchronizeCollection(id);
        }
        assertEquals(2, byTitle(id).size());

        // One movie's folder is moved away, and a new movie cannot be read.
        Files.move(gone, DIR.resolve("moved-away"));
        film(movies, "Broken");
        Files.writeString(good.resolve("Good.mp4"), "a different file now");

        try (MockedStatic<VideoDurationUtils> probe = mockStatic(VideoDurationUtils.class)) {
            probe.when(() -> VideoDurationUtils.getDuration(any()))
                    .thenThrow(new IOException("ffprobe took too long"));
            sync.synchronizeCollection(id);
        }
        Map<String, MediaItem> after = byTitle(id);
        assertEquals(List.of("Broken", "Gone", "Good"), after.keySet().stream().sorted().toList(),
                "the unreadable movie is listed and nothing is removed");
        assertNull(after.get("Broken").getDurationSeconds());
        assertEquals(90L, after.get("Good").getDurationSeconds());
        assertTrue(Files.exists(good.resolve("Good.mp4")));
        assertTrue(Files.exists(movies.resolve("Broken").resolve("Broken.mp4")));

        // Once it can be read, both lengths are filled in.
        try (MockedStatic<VideoDurationUtils> probe = mockStatic(VideoDurationUtils.class)) {
            probe.when(() -> VideoDurationUtils.getDuration(any())).thenReturn(120.0);
            sync.synchronizeCollection(id);
        }
        after = byTitle(id);
        assertEquals(120L, after.get("Broken").getDurationSeconds());
        assertEquals(120L, after.get("Good").getDurationSeconds());
    }

    @Test
    void readsTheNfoOfAVideoNotNamedAfterItsFolder() throws Exception {
        Path movies = Files.createDirectories(DIR.resolve("renamed"));
        Path folder = Files.createDirectories(movies.resolve("Folder Name"));
        Files.writeString(folder.resolve("other.mp4"), "not really a film");
        Files.writeString(folder.resolve("movie.nfo"), "<movie><title>From NFO</title></movie>");
        film(movies, "Zeta");
        String id = collections.save(new Collection(null, "Renamed", movies.toString(), "x")).getId();

        try (MockedStatic<VideoDurationUtils> probe = mockStatic(VideoDurationUtils.class)) {
            probe.when(() -> VideoDurationUtils.getDuration(any())).thenReturn(90.0);
            sync.synchronizeCollection(id);
        }

        assertEquals(List.of("From NFO", "Zeta"), byTitle(id).keySet().stream().sorted().toList());
    }

    private Path film(Path movies, String name) throws IOException {
        Path folder = Files.createDirectories(movies.resolve(name));
        Files.writeString(folder.resolve(name + ".mp4"), "not really a film");
        return folder;
    }

    private Map<String, MediaItem> byTitle(String collectionId) {
        return items.findAll().stream()
                .filter(item -> item.getCollection().getId().equals(collectionId))
                .collect(Collectors.toMap(MediaItem::getTitle, Function.identity()));
    }
}
