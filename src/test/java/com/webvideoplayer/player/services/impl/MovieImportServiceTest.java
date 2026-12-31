package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.metadata.ProviderRegistry;
import com.webvideoplayer.player.metadata.external.ProviderCatalog;
import com.webvideoplayer.player.dto.AssistantDtos.ChatResponse;
import com.webvideoplayer.player.dto.VideoMetadata;
import com.webvideoplayer.player.entities.Collection;
import com.webvideoplayer.player.entities.MediaItem;
import com.webvideoplayer.player.enums.CollectionSyncStatus;
import com.webvideoplayer.player.metadata.MovieNfoWriter;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import com.webvideoplayer.player.tmdb.TmdbClient;
import com.webvideoplayer.player.tmdb.TmdbException;
import com.webvideoplayer.player.tmdb.TmdbMetadataProvider;
import com.webvideoplayer.player.tmdb.TmdbMovie;
import com.webvideoplayer.player.tmdb.TmdbMovie.CastMember;
import com.webvideoplayer.player.tmdb.TmdbMovie.Summary;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MovieImportServiceTest {

    @TempDir
    Path tempDir;

    TmdbSettingsService settings = mock(TmdbSettingsService.class);
    TmdbClient tmdb = mock(TmdbClient.class);
    CollectionService collections = mock(CollectionService.class);
    MediaCatalogSyncService sync = mock(MediaCatalogSyncService.class);
    MediaCatalogAsyncService async = mock(MediaCatalogAsyncService.class);
    MediaItemRepository items = mock(MediaItemRepository.class);

    MovieImportService service;
    Collection collection;
    Path libraryRoot;
    Path downloads;

    @BeforeEach
    void setUp() throws IOException {
        libraryRoot = Files.createDirectory(tempDir.resolve("library"));
        downloads = Files.createDirectory(tempDir.resolve("downloads"));

        collection = new Collection();
        collection.setId("c1");
        collection.setTitle("Movies");
        collection.setFolder(libraryRoot.toString());

        when(settings.getApiKey()).thenReturn(Optional.of("k".repeat(32)));
        when(collections.getMovieCollections()).thenReturn(List.of(collection));
        when(collections.getAllCollections()).thenReturn(List.of(collection));
        when(async.getSyncStatus("c1"))
                .thenReturn(CollectionSyncStatus.COMPLETED);
        when(tmdb.search(anyString(), anyString(), any()))
                .thenReturn(List.of(new Summary(7, "The Matrix", 1999, "x", null, "en")));
        when(tmdb.details(anyString(), eq(7L))).thenReturn(movie());
        when(tmdb.downloadImage(any(), anyString())).thenReturn(jpeg());

        MediaItem item = new MediaItem();
        item.setId("m1");
        when(items.findByCollection_IdAndRelativePath(eq("c1"), anyString()))
                .thenReturn(Optional.of(item));
        when(collections.mapToVideoMetadata(org.mockito.ArgumentMatchers.<List<MediaItem>>any()))
                .thenReturn(List.of(new VideoMetadata()));

        service = new MovieImportService(
                new ProviderRegistry(new TmdbMetadataProvider(settings, tmdb), mock(ProviderCatalog.class)),
                new MovieNfoWriter(),
                collections, sync, async, items
        );
    }

    @Test
    void importsMovesFileAndWritesNfoAndImages() throws IOException {
        Path source = movieFile(downloads, "The.Matrix.1999.1080p.mkv");
        byte[] original = Files.readAllBytes(source);

        ChatResponse plan = service.prepare(
                source.toString(), List.of(collection), "movies", null, null
        );

        assertEquals("IMPORT_CONFIRM", plan.action());
        assertEquals(1, plan.importPlan().candidates().size());
        assertTrue(Files.exists(source), "nothing moves before confirming");

        ChatResponse done = service.confirm(plan.importPlan().token(), "7");

        Path folder = libraryRoot.resolve("The Matrix (1999)");
        assertFalse(Files.exists(source), "original must be moved, not copied");
        assertTrue(Files.isSameFile(
                folder.resolve("The Matrix (1999).mkv"),
                folder.resolve("The Matrix (1999).mkv")));
        assertEquals(
                original.length,
                Files.size(folder.resolve("The Matrix (1999).mkv"))
        );
        assertTrue(Files.exists(folder.resolve("poster.jpg")));
        assertTrue(Files.exists(folder.resolve("thumbnail.jpg")));

        String nfo = Files.readString(folder.resolve("movie.nfo"));
        assertTrue(nfo.contains("<title>The Matrix</title>"));
        assertTrue(nfo.contains("<year>1999</year>"));
        assertTrue(nfo.contains("type=\"tmdb\""));
        assertTrue(nfo.contains("<name>Keanu Reeves</name>"));
        assertTrue(nfo.contains("<role>Neo</role>"));
        assertTrue(nfo.contains("<director>Lana Wachowski</director>"));

        assertEquals(1, done.results().size());

        // A used token cannot be replayed.
        assertTrue(service.confirm(plan.importPlan().token(), "7")
                .reply().contains("expired"));
    }

    @Test
    void movesAcrossDrivesWithVerification() throws IOException {
        // The library sits under the project (D:); downloads under the OS
        // temp dir. When these are different volumes the copy path is used.
        Path otherVolumeLibrary = Files.createDirectories(
                Path.of("target", "import-test-library").toAbsolutePath()
        );

        try {
            collection.setFolder(otherVolumeLibrary.toString());

            Path source = movieFile(downloads, "Matrix.mkv");
            long size = Files.size(source);

            ChatResponse plan = service.prepare(
                    source.toString(), List.of(collection), null, "The Matrix", 1999
            );
            service.confirm(plan.importPlan().token(), "7");

            Path target = otherVolumeLibrary
                    .resolve("The Matrix (1999)")
                    .resolve("The Matrix (1999).mkv");

            assertFalse(Files.exists(source));
            assertEquals(size, Files.size(target));
            assertFalse(Files.exists(Path.of(target + ".part")));
        } finally {
            deleteTree(otherVolumeLibrary);
        }
    }

    @Test
    void refusesFilesAlreadyInsideACollection() throws IOException {
        Path inside = movieFile(libraryRoot, "Existing.mkv");

        ChatResponse reply = service.prepare(
                inside.toString(), List.of(collection), null, null, null
        );

        assertNull(reply.importPlan());
        assertTrue(reply.reply().contains("already inside"));
        assertTrue(Files.exists(inside));
    }

    @Test
    void neverTakesAFileOutOfAVideosCollection() throws IOException {
        Path videos = Files.createDirectories(downloads.resolve("home-videos"));
        Path clip = movieFile(videos, "clip.mp4");
        // Not a film collection, so only the list of every collection has it.
        when(collections.getAllCollections()).thenReturn(List.of(collection,
                new Collection("v", "Home videos", videos.toString(), "x", "VIDEOS")));

        ChatResponse reply = service.prepare(
                clip.toString(), List.of(collection), null, null, null
        );

        assertNull(reply.importPlan());
        assertTrue(Files.exists(clip));
    }

    @Test
    void neverOverwritesAnExistingFolder() throws IOException {
        Files.createDirectory(libraryRoot.resolve("The Matrix (1999)"));
        Path source = movieFile(downloads, "m.mkv");

        ChatResponse plan = service.prepare(
                source.toString(), List.of(collection), null, null, null
        );
        ChatResponse reply = service.confirm(plan.importPlan().token(), "7");

        assertTrue(reply.reply().contains("already exists"));
        assertTrue(Files.exists(source), "original must be untouched");
    }

    @Test
    void tmdbFailureLeavesTheFileAndAllowsRetry() throws IOException {
        Path source = movieFile(downloads, "m.mkv");

        ChatResponse plan = service.prepare(
                source.toString(), List.of(collection), null, null, null
        );

        when(tmdb.details(anyString(), anyLong()))
                .thenThrow(new TmdbException(0, "Couldn't reach TMDB"));

        ChatResponse failed = service.confirm(plan.importPlan().token(), "7");

        assertTrue(failed.reply().contains("Nothing was moved"));
        assertTrue(Files.exists(source));
        assertFalse(Files.exists(libraryRoot.resolve("The Matrix (1999)")));

        org.mockito.Mockito.doReturn(movie())
                .when(tmdb).details(anyString(), eq(7L));

        service.confirm(plan.importPlan().token(), "7");
        assertFalse(Files.exists(source));
    }

    @Test
    void rejectsAnIdThatWasNotOffered() throws IOException {
        Path source = movieFile(downloads, "m.mkv");

        ChatResponse plan = service.prepare(
                source.toString(), List.of(collection), null, null, null
        );

        ChatResponse reply = service.confirm(plan.importPlan().token(), "999");

        assertTrue(reply.reply().contains("wasn't one of the options"));
        assertTrue(Files.exists(source));
    }

    @Test
    void rejectsNonVideoAndMissingFiles() throws IOException {
        Path text = Files.writeString(downloads.resolve("notes.txt"), "hi");

        assertTrue(service.prepare(text.toString(), List.of(collection),
                null, null, null).reply().contains("supported video"));

        assertTrue(service.prepare(downloads.resolve("nope.mkv").toString(),
                List.of(collection), null, null, null)
                .reply().contains("can't find"));

        assertTrue(Files.exists(text));
    }

    @Test
    void asksWhichCollectionWhenSeveralAndNoneNamed() throws IOException {
        Collection other = new Collection();
        other.setId("c2");
        other.setTitle("Classics");
        other.setFolder(libraryRoot.toString());

        Path source = movieFile(downloads, "m.mkv");

        ChatResponse reply = service.prepare(
                source.toString(), List.of(collection, other), null, null, null
        );

        assertNull(reply.importPlan());
        assertTrue(reply.reply().contains("Classics"));
    }

    @Test
    void needsATmdbKey() throws IOException {
        when(settings.getApiKey()).thenReturn(Optional.empty());
        Path source = movieFile(downloads, "m.mkv");

        ChatResponse reply = service.prepare(
                source.toString(), List.of(collection), null, null, null
        );

        assertTrue(reply.reply().contains("TMDB API key"));
        assertTrue(Files.exists(source));
    }

    @Test
    void guessesTitleAndYearFromMessyFileNames() {
        assertEquals("The Matrix",
                MovieImportService.guessTitle("The.Matrix.1999.1080p.BluRay.x264.mkv"));
        assertEquals(1999,
                MovieImportService.guessYear("The.Matrix.1999.1080p.BluRay.x264.mkv"));
        assertEquals("Blade Runner 2049",
                MovieImportService.guessTitle("Blade Runner 2049 (2017) 4K.mkv"));
        assertEquals(2017,
                MovieImportService.guessYear("Blade Runner 2049 (2017) 4K.mkv"));
        assertEquals("Heat",
                MovieImportService.guessTitle("Heat.mp4"));
        assertNull(MovieImportService.guessYear("Heat.mp4"));
        assertNotNull(MovieImportService.guessTitle("1917.mkv"));
    }

    /* ------------------------------------------------------------- */

    private Path movieFile(Path dir, String name) throws IOException {
        byte[] data = new byte[300_000];
        new java.util.Random(1).nextBytes(data);
        return Files.write(dir.resolve(name), data);
    }

    private byte[] jpeg() {
        byte[] bytes = new byte[500];
        bytes[0] = (byte) 0xFF;
        bytes[1] = (byte) 0xD8;
        return bytes;
    }

    private TmdbMovie movie() {
        return new TmdbMovie(
                7, "The Matrix", "The Matrix", "Welcome to the Real World.",
                "A hacker learns the truth.", "1999-03-30", 1999, 136,
                List.of("Action", "Science Fiction"),
                List.of("Warner Bros."), "United States of America", "US",
                "English", null, "tt0133093", 8.2, 25000, "R",
                List.of("Lana Wachowski"), List.of("Lilly Wachowski"),
                List.of(new CastMember("Keanu Reeves", "Neo")),
                List.of("simulation"), "/abcdef123.jpg", "/ghijkl456.jpg"
        );
    }

    private void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }

        try (Stream<Path> walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.delete(path);
                } catch (IOException ignored) {
                }
            });
        }
    }
}
