package com.webvideoplayer.player.photos;

import com.webvideoplayer.player.auth.SignedIn;
import com.webvideoplayer.player.auth.CurrentUser;
import com.webvideoplayer.player.auth.CollectionGrantRepository;
import com.webvideoplayer.player.auth.UserSettingRepository;
import com.webvideoplayer.player.auth.UserSetting;
import com.webvideoplayer.player.entities.ApplicationSetting;
import com.webvideoplayer.player.entities.PhotoCollection;
import com.webvideoplayer.player.photos.PhotoDtos.PhotoSearchDTO;
import com.webvideoplayer.player.photos.PhotoDtos.PhotoSettingsDTO;
import com.webvideoplayer.player.photos.PhotoDtos.PhotoStatsDTO;
import com.webvideoplayer.player.photos.PhotoDtos.ThumbnailJobDTO;
import com.webvideoplayer.player.repositories.ApplicationSettingRepository;
import com.webvideoplayer.player.repositories.PhotoCollectionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.server.ResponseStatusException;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyIterable;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Statistics, the thumbnails task, search and preferences for photo collections. */
class PhotoToolsTest {

    @TempDir
    Path root;

    PhotoCollection collection = new PhotoCollection("col1", "Family Trips", null);
    PhotoService photos;

    @BeforeEach
    void setUp() throws IOException {
        SignedIn.admin();
        collection.setFolder(root.toString());
        PhotoCollectionRepository repo = mock(PhotoCollectionRepository.class);
        when(repo.findById("col1")).thenReturn(Optional.of(collection));
        when(repo.findAllByOrderByNameAsc()).thenAnswer(i -> List.of(collection));
        photos = new PhotoService(repo, new CurrentUser(), mock(CollectionGrantRepository.class));

        for (String album : List.of("Goa", "Manali")) {
            Files.createDirectories(root.resolve(album));
        }
        Files.createDirectories(root.resolve("Goa/Beach"));
        Files.createDirectories(root.resolve("Blank"));
        png(root.resolve("Goa/sunset-goa.png"));
        png(root.resolve("Goa/img2.png"));
        png(root.resolve("Goa/Beach/waves.png"));
        png(root.resolve("Manali/snow.png"));
        Files.writeString(root.resolve("Manali/readme.txt"), "not a photo");
    }

    private static void png(Path file) throws IOException {
        ImageIO.write(new BufferedImage(200, 120, BufferedImage.TYPE_INT_RGB), "png", file.toFile());
    }

    // ---- statistics ----

    @Test
    void statisticsCountEveryPhotoDeepDownAndOnlyRealAlbums() {
        PhotoStatsDTO stats = new PhotoStatisticsService(photos).statistics();

        assertEquals(1, stats.collections());
        assertEquals(2, stats.albums(), "Blank has no photos so it is not an album");
        assertEquals(4, stats.photos(), "three in Goa (one nested) and one in Manali");
        assertTrue(stats.sizeBytes() > 0);
        assertEquals("Goa", stats.biggestAlbums().get(0).name());
        assertEquals(3, stats.biggestAlbums().get(0).photos());
        assertEquals(4, stats.perCollection().get(0).photos());
    }

    @Test
    void statisticsAreReusedForAMinuteButNotAcrossACollectionChange() throws IOException {
        PhotoStatisticsService service = new PhotoStatisticsService(photos);
        assertEquals(4, service.statistics().photos());

        png(root.resolve("Manali/new.png"));
        assertEquals(4, service.statistics().photos(), "the answer is reused");

        collection.setName("Renamed");
        assertEquals(5, service.statistics().photos(), "a rename recounts at once");
    }

    // ---- thumbnails task ----

    @Test
    void thumbnailTaskBuildsTheCacheAndNeverTouchesThePhotos() throws Exception {
        PhotoThumbnailService service = new PhotoThumbnailService(photos);
        byte[] before = Files.readAllBytes(root.resolve("Goa/img2.png"));

        assertEquals("IDLE", service.statuses().get(0).state());
        service.start("col1");
        ThumbnailJobDTO done = waitFor(service, "DONE");

        assertEquals(4, done.total());
        assertEquals(4, done.done());
        assertEquals(0, done.failed());
        assertTrue(Files.exists(root.resolve("Goa/.cinebox-thumbs/img2.png.320.jpg")));
        assertTrue(Files.exists(root.resolve("Goa/Beach/.cinebox-thumbs/waves.png.640.jpg")));
        assertArrayEquals(before, Files.readAllBytes(root.resolve("Goa/img2.png")));
        assertTrue(Files.exists(root.resolve("Manali/readme.txt")));
        service.stop();
    }

    @Test
    void thumbnailTaskCanBeStopped() throws Exception {
        PhotoThumbnailService service = new PhotoThumbnailService(photos);
        for (int i = 0; i < 60; i++) {
            png(root.resolve("Manali/extra" + i + ".png"));
        }
        service.start("col1");
        service.cancel("col1");
        ThumbnailJobDTO job = waitForAny(service, "CANCELLED", "DONE");
        assertTrue(job.state().equals("CANCELLED") || job.state().equals("DONE"));
        assertThrows(ResponseStatusException.class, () -> service.start("missing"));
        service.stop();
    }

    private ThumbnailJobDTO waitFor(PhotoThumbnailService service, String state) throws InterruptedException {
        return waitForAny(service, state);
    }

    private ThumbnailJobDTO waitForAny(PhotoThumbnailService service, String... states) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < end) {
            ThumbnailJobDTO job = service.status("col1");
            if (List.of(states).contains(job.state())) {
                return job;
            }
            Thread.sleep(50);
        }
        fail("the thumbnail task did not finish: " + service.status("col1"));
        return null;
    }

    // ---- search ----

    @Test
    void searchFindsCollectionsAlbumsAndPhotosByNameOnly() {
        PhotoSearchService search = new PhotoSearchService(photos, org.mockito.Mockito.mock(PhotoLabelService.class));

        PhotoSearchDTO goa = search.search("GOA");
        assertEquals(List.of("Goa"), goa.albums().stream().map(a -> a.name()).toList());
        assertEquals(List.of("sunset-goa.png"), goa.photos().stream().map(p -> p.name()).toList());
        assertEquals("Goa", goa.photos().get(0).albumName());
        assertEquals("Goa", goa.photos().get(0).path());

        assertEquals(1, search.search("trips").collections().size());
        assertEquals("Family Trips", search.search("trips").collections().get(0).name());

        PhotoSearchDTO nested = search.search("waves");
        assertEquals("Goa/Beach", nested.photos().get(0).path());

        assertTrue(search.search("readme").photos().isEmpty(), "only photo files are searched");
        assertTrue(search.search("blank").albums().isEmpty(), "a folder with no photos is not an album");
        assertTrue(search.search("g").photos().isEmpty(), "one character is too short");
        assertFalse(search.search("goa").truncated());
    }

    @Test
    void searchMatchesInMemoryNamesAndRereadsWhenTheyAreForgottenOrAgeOut() throws IOException {
        PhotoSearchService search = new PhotoSearchService(photos, org.mockito.Mockito.mock(PhotoLabelService.class));
        assertEquals(1, search.search("snow").photos().size(), "read the first time");

        png(root.resolve("Manali/snow-2.png"));
        assertEquals(1, search.search("SNOW").photos().size(), "a recent read is reused, not walked again");

        search.forgetIndex();
        assertEquals(2, search.search("snow").photos().size(), "a fresh read sees the new photo");
    }

    @Test
    void searchAlsoMatchesACollectionsDescription() {
        PhotoSearchService search = new PhotoSearchService(photos, org.mockito.Mockito.mock(PhotoLabelService.class));
        assertEquals(0, search.search("monsoon").collections().size());

        collection.setDescription("Rain and Monsoon afternoons");
        assertEquals(1, search.search("monsoon").collections().size());
    }

    @Test
    void aCollectionThatCannotBeReachedIsNeverNamedAnywhere() {
        PhotoSearchService search = new PhotoSearchService(photos, org.mockito.Mockito.mock(PhotoLabelService.class));
        assertEquals(1, search.search("family").collections().size());

        collection.setFolder(collection.getFolder() + "-away");

        assertTrue(photos.listCollections().isEmpty());
        assertTrue(search.search("family").collections().isEmpty());
        assertTrue(new PhotoStatisticsService(photos).statistics().perCollection().isEmpty());
        assertTrue(new PhotoThumbnailService(photos).statuses().isEmpty());
    }

    private static PhotoAsk ask(boolean slideshow, String... terms) {
        return new PhotoAsk(List.of(terms), slideshow, false, false, "", null, "");
    }

    @Test
    void knoxShowsMatchingAlbumsWithoutNamingThemInItsReply() {
        PhotoAssistant knox = new PhotoAssistant(photos, new PhotoSearchService(photos, org.mockito.Mockito.mock(PhotoLabelService.class)));

        var found = knox.answer(ask(false, "himalaya", "manali"));
        assertEquals("PHOTOS", found.action());
        assertEquals("Manali", found.photos().get(0).title());
        assertFalse(found.reply().toLowerCase().contains("manali"), "names stay on the cards");

        var show = knox.answer(new PhotoAsk(List.of("manali"), true, false, false, "storm-rising", 8, "Here we go."));
        assertTrue(show.slideshow().start(), "one album starts at once");
        assertEquals("storm-rising", show.slideshow().music());
        assertEquals(8, show.slideshow().seconds());
        assertEquals("Here we go.", show.reply());

        var odd = knox.answer(new PhotoAsk(List.of("manali"), true, false, false, "loud", 99, ""));
        assertEquals("", odd.slideshow().music(), "unknown choices are ignored");
        assertNull(odd.slideshow().seconds());

        assertTrue(knox.answer(ask(true, "family")).photos().stream().allMatch(c -> c.slideshow()),
                "a collection becomes its albums");
        assertEquals(1, knox.answer(new PhotoAsk(List.of(), true, true, false, "", null, "")).photos().size());
        assertTrue(knox.answer(new PhotoAsk(List.of(), false, false, true, "", null, "")).reply().startsWith("You have "));

        var missed = knox.answer(ask(true, "nothing-like-this"));
        assertNull(missed.slideshow(), "nothing starts by itself on a miss");
        assertFalse(missed.photos().isEmpty());

        collection.setFolder(collection.getFolder() + "-away");
        for (PhotoAsk any : List.of(ask(false, "manali"), ask(true), ask(false),
                new PhotoAsk(List.of(), false, true, true, "", null, ""))) {
            assertTrue(knox.answer(any).photos().isEmpty());
        }
    }

    // ---- preferences ----

    @Test
    void preferencesHaveDefaultsAreValidatedAndSavedForEachPerson() {
        Map<String, ApplicationSetting> shared = new HashMap<>();
        shared.put("photos.slideshowVolume", new ApplicationSetting("photos.slideshowVolume", "60"));
        ApplicationSettingRepository repo = mock(ApplicationSettingRepository.class);
        when(repo.findById(anyString())).thenAnswer(i -> Optional.ofNullable(shared.get(i.<String>getArgument(0))));

        Map<String, UserSetting> own = new HashMap<>();
        UserSettingRepository users = mock(UserSettingRepository.class);
        when(users.findByUserIdAndKey(anyString(), anyString())).thenAnswer(i ->
                Optional.ofNullable(own.get(i.getArgument(0) + "|" + i.getArgument(1))));
        when(users.saveAll(anyIterable())).thenAnswer(i -> {
            Iterable<UserSetting> rows = i.getArgument(0);
            rows.forEach(row -> own.put(row.getUserId() + "|" + row.getKey(), row));
            return List.copyOf(own.values());
        });
        PhotoSettingsService service = new PhotoSettingsService(repo, users, new CurrentUser());

        PhotoSettingsDTO defaults = service.get();
        assertEquals(5, defaults.slideshowSeconds());
        assertEquals("soft-dawn", defaults.slideshowMusic());
        assertEquals(60, defaults.slideshowVolume());
        assertEquals("medium", defaults.density());
        assertTrue(defaults.showOnHome());

        PhotoSettingsDTO saved = service.update(new PhotoSettingsDTO(8, "off", 30, "large", false));
        assertEquals(8, saved.slideshowSeconds());
        assertEquals("off", saved.slideshowMusic());
        assertEquals(30, saved.slideshowVolume());
        assertEquals("large", saved.density());
        assertFalse(saved.showOnHome());
        assertTrue(own.keySet().stream().allMatch(key -> key.startsWith("local|photos.")));
        assertEquals("60", shared.get("photos.slideshowVolume").getValue(), "the shared row is left alone");

        SignedIn.member(java.util.Set.of(), java.util.Set.of());
        assertEquals("medium", service.get().density(), "one person's choice is not another's");
        SignedIn.admin();

        PhotoSettingsDTO partial = service.update(new PhotoSettingsDTO(null, null, null, "small", null));
        assertEquals("small", partial.density());
        assertEquals(8, partial.slideshowSeconds(), "fields not sent are kept");

        assertThrows(ResponseStatusException.class, () -> service.update(new PhotoSettingsDTO(4, null, null, null, null)));
        assertThrows(ResponseStatusException.class, () -> service.update(new PhotoSettingsDTO(null, "rock", null, null, null)));
        assertThrows(ResponseStatusException.class, () -> service.update(new PhotoSettingsDTO(null, null, 101, null, null)));
        assertThrows(ResponseStatusException.class, () -> service.update(new PhotoSettingsDTO(null, null, null, "huge", null)));
    }
}
