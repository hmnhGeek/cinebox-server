package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.dto.FindDetailsDtos.ApplyRequest;
import com.webvideoplayer.player.dto.FindDetailsDtos.Preview;
import com.webvideoplayer.player.dto.NfoSyncStatusDTO;
import com.webvideoplayer.player.dto.VideoMetadata;
import com.webvideoplayer.player.entities.Collection;
import com.webvideoplayer.player.entities.MediaItem;
import com.webvideoplayer.player.metadata.MetadataProvider;
import com.webvideoplayer.player.metadata.MovieDetails;
import com.webvideoplayer.player.metadata.ProviderRegistry;
import com.webvideoplayer.player.metadata.SearchResult;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Finding details for a film that is already there: nothing of the user's is lost. */
class FindDetailsServiceTest {

    private static final byte[] NEW_PICTURE = {(byte) 0xFF, (byte) 0xD8, 9, 9};
    private static final String NFO =
            "<movie><title>Old</title><custom>mine</custom><rating>5.0</rating></movie>";

    @TempDir
    Path root;

    private final MediaItem item = mock(MediaItem.class);
    private final MediaMetadataManagementService metadata =
            mock(MediaMetadataManagementService.class);
    private final NfoSyncService nfoSync = mock(NfoSyncService.class);
    private FindDetailsService service;
    private Path folder;

    @BeforeEach
    void setUp() throws IOException {
        folder = Files.createDirectory(root.resolve("Old"));
        Files.writeString(folder.resolve("Old.mkv"), "a film");
        Files.writeString(folder.resolve("Old.nfo"), NFO);
        Files.writeString(folder.resolve("thumbnail.jpg"), "old picture");

        Collection collection = mock(Collection.class);
        when(collection.getId()).thenReturn("films");
        when(collection.getFolder()).thenReturn(root.toString());
        when(item.getCollection()).thenReturn(collection);
        when(item.getRelativePath()).thenReturn("Old/Old.mkv");

        MediaItemRepository items = mock(MediaItemRepository.class);
        when(items.findById("1")).thenReturn(Optional.of(item));
        CollectionService collections = mock(CollectionService.class);
        when(collections.getMovieCollections()).thenReturn(List.of(collection));

        MetadataProvider provider = mock(MetadataProvider.class);
        when(provider.id()).thenReturn("sample");
        when(provider.name()).thenReturn("Sample");
        when(provider.notReadyReason()).thenReturn(Optional.empty());
        when(provider.search(any())).thenReturn(List.of(
                new SearchResult("9", "New", null, 2001, null, null)));
        when(provider.details("9")).thenReturn(new MovieDetails("9", "New", null, null, "Short",
                "A plot", null, 2001, null, null, null, null, null, null, null, null, 8.0, null,
                Map.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                null, "backdrop", List.of()));
        when(provider.image(eq("backdrop"), any())).thenReturn(NEW_PICTURE);
        ProviderRegistry registry = mock(ProviderRegistry.class);
        when(registry.find("sample")).thenReturn(Optional.of(provider));

        when(metadata.getMetadata("1"))
                .thenAnswer(call -> VideoMetadata.builder().title("Old").build());
        NfoSyncStatusDTO synced = NfoSyncStatusDTO.builder().status("SYNCED").build();
        when(nfoSync.synchronize("1")).thenReturn(synced);

        service = new FindDetailsService(registry, collections, items, metadata, nfoSync,
                new NfoFileService());
    }

    private Preview preview() {
        String token = service.search("1", "sample", null, "New", null).token();
        return service.preview("1", token, "9");
    }

    @Test
    void offersToReplaceNothingByItself() {
        Preview preview = preview();

        assertTrue(preview.rows().stream().filter(r -> r.key().equals("plot"))
                .findFirst().orElseThrow().selected());
        assertFalse(preview.rows().stream().filter(r -> r.key().equals("title"))
                .findFirst().orElseThrow().selected());
        assertFalse(preview.rows().stream().filter(r -> r.key().equals("rating"))
                .findFirst().orElseThrow().selected());
        assertFalse(preview.pictures().getFirst().selected());
    }

    @Test
    void keepsTheOldPictureAndNfoBesideTheNewOnes() throws IOException {
        service.apply("1", new ApplyRequest(preview().token(),
                List.of("plot", "tagline", "thumbnail"), Map.of()));

        assertArrayEquals(NEW_PICTURE, Files.readAllBytes(folder.resolve("thumbnail.jpg")));
        assertEquals("old picture", read("thumbnail.previous-"));
        assertEquals(NFO, read("Old.nfo.previous-"));
        String nfo = Files.readString(folder.resolve("Old.nfo"));
        assertTrue(nfo.contains("<custom>mine</custom>"));
        assertTrue(nfo.contains("<rating>5.0</rating>"));
        assertTrue(nfo.contains("<tagline>Short</tagline>"));
        assertEquals("a film", Files.readString(folder.resolve("Old.mkv")));
    }

    @Test
    void changesNothingWhenTheFilmChangedMeanwhile() throws IOException {
        String token = preview().token();
        Files.writeString(folder.resolve("poster.jpg"), "added since");

        assertThrows(ResponseStatusException.class, () -> service.apply("1",
                new ApplyRequest(token, List.of("thumbnail"), Map.of())));

        verify(metadata, never()).applyFound(any(), any());
        assertEquals("old picture", Files.readString(folder.resolve("thumbnail.jpg")));
    }

    @Test
    void refusesAFilmWithoutItsOwnFolder() {
        when(item.getRelativePath()).thenReturn("Loose.mkv");

        assertThrows(ResponseStatusException.class,
                () -> service.search("1", "sample", null, "New", null));
    }

    private String read(String prefix) throws IOException {
        try (Stream<Path> files = Files.list(folder)) {
            return Files.readString(files
                    .filter(f -> f.getFileName().toString().startsWith(prefix))
                    .findFirst().orElseThrow());
        }
    }
}
