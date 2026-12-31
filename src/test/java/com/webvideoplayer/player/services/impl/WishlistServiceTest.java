package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.auth.CurrentUser;
import com.webvideoplayer.player.auth.SignedIn;
import com.webvideoplayer.player.dto.WishlistDtos.Entry;
import com.webvideoplayer.player.dto.WishlistDtos.Query;
import com.webvideoplayer.player.entities.Collection;
import com.webvideoplayer.player.entities.MediaItem;
import com.webvideoplayer.player.entities.MediaRating;
import com.webvideoplayer.player.repositories.*;
import com.webvideoplayer.player.services.impl.TmdbSettingsService;
import com.webvideoplayer.player.tmdb.TmdbClient;
import com.webvideoplayer.player.tmdb.TmdbMovie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@SpringBootTest
class WishlistServiceTest {

    private static final Path DIR;

    static {
        try {
            DIR = Files.createTempDirectory("cinebox-wishlist-test");
            Files.createDirectory(DIR.resolve("profiles"));
            Files.writeString(DIR.resolve("profiles").resolve(".cinebox-profile-storage"), "test");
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
        r.add("cinebox.providers.root", () -> DIR.resolve("providers").toString());
    }

    @MockitoBean TmdbClient tmdb;
    @MockitoBean TmdbSettingsService tmdbSettings;

    @Autowired WishlistService wishlist;
    @Autowired WishlistMemory memory;
    @Autowired WishlistEntryRepository entries;
    @Autowired CollectionRepository collections;
    @Autowired MediaItemRepository items;
    @Autowired MediaRatingRepository ratings;
    @Autowired TransactionTemplate transaction;

    @BeforeEach
    void signIn() {
        SignedIn.admin();
    }

    @AfterEach
    void clean() {
        CurrentUser.clear();
        entries.deleteAll();
        ratings.deleteAll();
        items.deleteAll();
        collections.deleteAll();
    }

    @Test
    void picturesAreStoredEncryptedAndGoWithTheEntry() throws IOException {
        byte[] picture = png();
        Entry added = wishlist.addByHand("Harbour of Glass", "1998", "https://example.org/film", "A note",
                new MockMultipartFile("poster", picture), new MockMultipartFile("backdrop", picture));

        Path folder = DIR.resolve("wishlist-profiles").resolve(added.id());
        byte[] stored = Files.readAllBytes(folder.resolve("profile.cbx"));
        assertFalse(contains(stored, picture), "the poster must not be readable on disk");
        assertTrue(Files.exists(folder.resolve("hero.cbx")));
        assertArrayEquals(picture, wishlist.picture(added.id(), WishlistPictures.POSTER).bytes());

        wishlist.remove(added.id());
        assertFalse(Files.exists(folder));
    }

    @Test
    void anotherAccountSeesNothing() throws IOException {
        Entry mine = wishlist.addByHand("Nine Lanterns", null, null, null,
                new MockMultipartFile("poster", png()), null);

        SignedIn.member(Set.of(), Set.of());

        assertTrue(wishlist.list().entries().isEmpty());
        assertThrows(ResponseStatusException.class, () -> wishlist.get(mine.id()));
        assertThrows(ResponseStatusException.class, () -> wishlist.picture(mine.id(), WishlistPictures.POSTER));
        assertThrows(ResponseStatusException.class, () -> wishlist.remove(mine.id()));
    }

    @Test
    void onlyWebAddressesAreSavedAsLinks() {
        for (String bad : new String[]{"javascript:alert(1)", "file:///c:/x.mp4", "data:text/html,x", "example.org"}) {
            assertThrows(ResponseStatusException.class,
                    () -> wishlist.addByHand("A Film", null, bad, null, null, null), bad);
        }
        assertTrue(wishlist.list().entries().isEmpty());
    }

    @Test
    void theRatingOutlivesAFilmThatLeavesTheLibrary() {
        Entry wanted = wishlist.addByHand("The Glass Season", null, null, null, null, null);
        MediaItem item = film("The Glass Season");
        assertEquals(1, wishlist.list().arrived().size());
        rate(item, 4);

        transaction.executeWithoutResult(status -> {
            memory.beforeRemoval(items.findById(item.getId()).orElseThrow());
            ratings.deleteByMediaItem_Id(item.getId());
            items.deleteById(item.getId());
        });

        Entry after = wishlist.get(wanted.id());
        assertTrue(after.got());
        assertTrue(after.removed());
        assertFalse(after.inLibrary());
        assertEquals(4, after.halfStars());
    }

    @Test
    void aFilmNeverWatchedStaysWanted() {
        wishlist.addByHand("Salt Road", null, null, null, null, null);
        MediaItem item = film("Salt Road");

        transaction.executeWithoutResult(status ->
                memory.beforeRemoval(items.findById(item.getId()).orElseThrow()));

        assertFalse(wishlist.list().entries().getFirst().got());
    }

    @Test
    void movingBackDoesNotOfferTheSameFilmAgain() {
        Entry wanted = wishlist.addByHand("Paper Satellites", null, null, null, null, null);
        MediaItem item = film("Paper Satellites");

        assertTrue(wishlist.got(wanted.id(), item.getId()).inLibrary());
        assertFalse(wishlist.wantAgain(wanted.id()).got());
        assertTrue(wishlist.list().arrived().isEmpty());
    }

    @Test
    void picturesThatCouldNotBeSavedArriveOnceStorageIsBack() throws IOException {
        TmdbMovie movie = mock(TmdbMovie.class);
        when(movie.title()).thenReturn("Stone Harbour");
        when(movie.posterPath()).thenReturn("/poster.png");
        when(tmdbSettings.getApiKey()).thenReturn(Optional.of("key"));
        when(tmdb.search(any(), any(), any()))
                .thenReturn(List.of(new TmdbMovie.Summary(5, "Stone Harbour", 2001, "x", "/poster.png", "en")));
        when(tmdb.details(any(), eq(5L))).thenReturn(movie);
        when(tmdb.downloadImage(any(), any())).thenReturn(png());

        var matches = wishlist.search(Query.titled("stone"));
        assertTrue(matches.results().getFirst().hasPoster(), "TMDB results carry their poster");

        Path marker = DIR.resolve("profiles").resolve(".cinebox-profile-storage");
        Files.delete(marker);
        Entry added;
        try {
            added = wishlist.add(matches.token(), 0, "https://youtu.be/abc");
            assertEquals("https://youtu.be/abc", added.link());
            assertNull(added.poster());
        } finally {
            Files.writeString(marker, "test");
        }

        assertNotNull(wishlist.get(added.id()).poster());
        wishlist.remove(added.id());
    }

    @Test
    void markingAnywayDoesNotGuessALibraryFilm() {
        Entry wanted = wishlist.addByHand("Iron Meadow", null, null, null, null, null);
        MediaItem item = film("Iron Meadow");
        MediaItem other = film("Iron Meadow: The Return");

        assertEquals(List.of(item.getId()),
                wishlist.owned(wanted.id(), null).stream().map(o -> o.mediaItemId()).toList());
        assertTrue(wishlist.owned(wanted.id(), "return").stream()
                .anyMatch(o -> o.mediaItemId().equals(other.getId())));

        Entry got = wishlist.got(wanted.id(), null);
        assertTrue(got.got());
        assertFalse(got.inLibrary());
    }

    @Test
    void searchNarrowsByActorDirectorYearAndLanguage() {
        when(tmdbSettings.getApiKey()).thenReturn(Optional.of("key"));
        when(tmdb.findPerson(any(), eq("Ana Roy"))).thenReturn(Optional.of(1L));
        when(tmdb.findPerson(any(), eq("Vik Das"))).thenReturn(Optional.of(2L));
        var shared = new TmdbMovie.Summary(10, "Blue Kite", 2004, "x", null, "hi");
        when(tmdb.filmsOf(any(), eq(1L), eq(false))).thenReturn(List.of(shared,
                new TmdbMovie.Summary(11, "Red Kite", 2004, "x", null, "en"),
                new TmdbMovie.Summary(12, "Old Tide", 1990, "x", null, "hi")));
        when(tmdb.filmsOf(any(), eq(2L), eq(true))).thenReturn(List.of(shared));

        assertEquals(List.of("Blue Kite", "Red Kite"), titles(new Query(null, "2004", "Ana Roy", null, null)));
        assertEquals(List.of("Blue Kite"), titles(new Query("kite", null, "Ana Roy", null, "hi")));
        assertEquals(List.of("Blue Kite"), titles(new Query(null, null, "Ana Roy", "Vik Das", null)));
        assertTrue(titles(new Query(null, null, "Nobody", null, null)).isEmpty());
        assertThrows(ResponseStatusException.class, () -> wishlist.search(new Query(" ", "2004", null, null, "hi")));
    }

    private List<String> titles(Query query) {
        return wishlist.search(query).results().stream().map(match -> match.title()).toList();
    }

    private MediaItem film(String title) {
        Collection collection = new Collection();
        collection.setTitle("Films");
        collection.setFolder(DIR.toString());
        collections.save(collection);
        MediaItem item = new MediaItem();
        item.setCollection(collection);
        item.setRelativePath(title);
        item.setTitle(title);
        return items.save(item);
    }

    private void rate(MediaItem item, int halfStars) {
        MediaRating rating = new MediaRating();
        rating.setOwnerId(CurrentUser.FIRST_ADMIN_ID);
        rating.setMediaItem(item);
        rating.setHalfStars(halfStars);
        ratings.save(rating);
    }

    private static byte[] png() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(4, 6, BufferedImage.TYPE_INT_RGB), "png", out);
        return out.toByteArray();
    }

    private static boolean contains(byte[] haystack, byte[] needle) {
        return new String(haystack, java.nio.charset.StandardCharsets.ISO_8859_1)
                .contains(new String(needle, 0, 24, java.nio.charset.StandardCharsets.ISO_8859_1));
    }
}
