package com.webvideoplayer.player.photos;

import com.webvideoplayer.player.auth.SignedIn;
import com.webvideoplayer.player.auth.CurrentUser;
import com.webvideoplayer.player.auth.CollectionGrantRepository;
import com.webvideoplayer.player.entities.PhotoCollection;
import com.webvideoplayer.player.photos.PhotoDtos.BrowseDTO;
import com.webvideoplayer.player.photos.PhotoDtos.CollectionDTO;
import com.webvideoplayer.player.photos.PhotoDtos.ImagePageDTO;
import com.webvideoplayer.player.repositories.PhotoCollectionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.server.ResponseStatusException;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PhotoServiceTest {

    @TempDir
    Path root;

    PhotoCollectionRepository collectionRepo;
    PhotoService service;
    final PhotoCollection collection = new PhotoCollection("col1", "Holidays", null);
    final List<PhotoCollection> stored = new ArrayList<>();

    @BeforeEach
    void setUp() throws IOException {
        SignedIn.admin();
        collection.setFolder(root.toString());
        stored.clear();
        collectionRepo = mock(PhotoCollectionRepository.class);
        when(collectionRepo.findById(anyString())).thenAnswer(i -> "col1".equals(i.getArgument(0))
                ? Optional.of(collection)
                : stored.stream().filter(c -> c.getId().equals(i.getArgument(0))).findFirst());
        when(collectionRepo.save(any(PhotoCollection.class))).thenAnswer(i -> {
            PhotoCollection saved = i.getArgument(0);
            if (saved.getId() == null) {
                saved.setId("new" + stored.size());
                stored.add(saved);
            }
            return saved;
        });
        when(collectionRepo.existsByFolder(anyString())).thenAnswer(i ->
                collection.getFolder().equals(i.getArgument(0))
                        || stored.stream().anyMatch(c -> c.getFolder().equals(i.getArgument(0))));
        when(collectionRepo.findAllByOrderByNameAsc()).thenAnswer(i -> {
            List<PhotoCollection> all = new ArrayList<>(stored);
            all.add(0, collection);
            return all;
        });
        service = new PhotoService(collectionRepo, new CurrentUser(), mock(CollectionGrantRepository.class));
        Files.createDirectories(root.resolve("Goa"));
        Files.createDirectories(root.resolve("Goa/Beach"));
        Files.createDirectories(root.resolve("Hills"));
        write(root.resolve("Hills/h1.jpg"), 300, 300, 1);
        write(root.resolve("Goa/img10.jpg"), 400, 200, 1);
        write(root.resolve("Goa/img2.jpg"), 400, 200, 1);
        write(root.resolve("Goa/Beach/b1.png"), 100, 100, 1);
        Files.writeString(root.resolve("Goa/notes.txt"), "not a photo");
    }

    @Test
    void subFoldersAreFoundAutomaticallyAsAlbumsWithCoversAndNaturalPhotoOrder() {
        BrowseDTO top = service.browse("col1", "");
        assertEquals(List.of("Goa", "Hills"), top.albums().stream().map(a -> a.name()).toList());
        assertEquals(2, top.albums().get(0).photoCount());
        assertEquals(1, top.albums().get(0).subAlbumCount());
        assertFalse(top.albums().get(0).covers().isEmpty());
        assertEquals("Holidays", top.name());

        ImagePageDTO page = service.listImages("col1", "Goa", 0, 60);
        assertEquals(2, page.totalImages());
        assertEquals("img2.jpg", page.images().get(0).name());
        assertEquals("img10.jpg", page.images().get(1).name());
        assertEquals(400, page.images().get(0).width());
    }

    @Test
    void pathsOutsideTheCollectionAreRefused() throws IOException {
        Path outside = Files.createTempDirectory("outside");
        write(outside.resolve("secret.jpg"), 50, 50, 1);
        for (String bad : List.of("..", "../x", "Goa/../..", "/etc", "C:/Windows", "Goa\\..\\..")) {
            assertThrows(ResponseStatusException.class, () -> service.browse("col1", bad), bad);
        }
        String id = PhotoService.encode("../secret.jpg");
        assertThrows(ResponseStatusException.class, () -> service.image("col1", "Goa", id, 0));
        assertThrows(ResponseStatusException.class,
                () -> service.image("col1", "Goa", PhotoService.encode("notes.txt"), 0));
        assertThrows(ResponseStatusException.class, () -> service.browse("nope", ""));
    }

    @Test
    void symbolicLinksAreNotFollowed() throws IOException {
        Path outside = Files.createTempDirectory("outside");
        write(outside.resolve("secret.jpg"), 50, 50, 1);
        try {
            Files.createSymbolicLink(root.resolve("Link"), outside);
        } catch (IOException | UnsupportedOperationException ex) {
            return; // symlinks need a privilege on Windows; nothing to check then
        }
        assertTrue(service.browse("col1", "").albums().stream().noneMatch(a -> a.name().equals("Link")));
        assertThrows(ResponseStatusException.class, () -> service.browse("col1", "Link"));
    }

    @Test
    void thumbnailIsCachedNextToThePhotoAndTheOriginalIsUntouched() throws Exception {
        Path photo = root.resolve("Goa/img2.jpg");
        String before = hash(photo);
        long modified = Files.getLastModifiedTime(photo).toMillis();

        byte[] thumb = service.image("col1", "Goa", PhotoService.encode("img2.jpg"), 320).bytes();
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(thumb));
        assertEquals(320, img.getWidth());
        assertEquals(160, img.getHeight());
        assertTrue(Files.isRegularFile(root.resolve("Goa/.cinebox-thumbs/img2.jpg.320.jpg")));

        byte[] again = service.image("col1", "Goa", PhotoService.encode("img2.jpg"), 320).bytes();
        assertArrayEquals(thumb, again);
        assertEquals(before, hash(photo));
        assertEquals(modified, Files.getLastModifiedTime(photo).toMillis());

        // The cache folder is hidden from albums and photo lists.
        assertEquals(2, service.listImages("col1", "Goa", 0, 60).totalImages());
        assertThrows(ResponseStatusException.class, () -> service.browse("col1", "Goa/.cinebox-thumbs"));
    }

    @Test
    void phonePhotosStoredSidewaysAreTurnedUpright() throws Exception {
        write(root.resolve("Goa/phone.jpg"), 400, 200, 6); // stored landscape, meant to be portrait
        ImagePageDTO page = service.listImages("col1", "Goa", 0, 60);
        var phone = page.images().stream().filter(i -> i.name().equals("phone.jpg")).findFirst().orElseThrow();
        assertEquals(200, phone.width());
        assertEquals(400, phone.height());

        byte[] thumb = service.image("col1", "Goa", PhotoService.encode("phone.jpg"), 320).bytes();
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(thumb));
        assertTrue(img.getHeight() > img.getWidth(), "thumbnail should be portrait");
    }

    @Test
    void unsupportedThumbnailSizeIsRefused() {
        assertThrows(ResponseStatusException.class,
                () -> service.image("col1", "Goa", PhotoService.encode("img2.jpg"), 99999));
    }

    @Test
    void aCollectionCanBeAnyFolderOnDiskAndTheSameFolderIsNotAddedTwice() throws IOException {
        Path elsewhere = Files.createTempDirectory("elsewhere");
        Files.createDirectories(elsewhere.resolve("Day 1"));
        write(elsewhere.resolve("Day 1/a.jpg"), 100, 100, 1);

        CollectionDTO created = service.createCollection(null, elsewhere.toString(), null);
        assertEquals(elsewhere.getFileName().toString(), created.name());
        assertTrue(created.available());
        assertEquals(1, created.albumCount());
        assertEquals(1, created.photoCount());

        var again = assertThrows(ResponseStatusException.class,
                () -> service.createCollection("Other", elsewhere.toString(), null));
        assertEquals(409, again.getStatusCode().value());

        assertThrows(ResponseStatusException.class, () -> service.createCollection("x", root.resolve("missing").toString(), null));
        assertThrows(ResponseStatusException.class, () -> service.createCollection("x", " ", null));
        assertThrows(ResponseStatusException.class, () -> service.createCollection("x".repeat(81), elsewhere.toString(), null));
    }

    @Test
    void aDescriptionIsOptionalTrimmedLimitedAndShownEverywhere() throws IOException {
        assertNull(service.listCollections().get(0).description());

        service.renameCollection("col1", "Holidays", "  Summer in the hills  ");
        assertEquals("Summer in the hills", service.listCollections().get(0).description());
        assertEquals("Summer in the hills", service.browse("col1", "").collectionDescription());

        service.renameCollection("col1", "Holidays", null);
        assertEquals("Summer in the hills", service.listCollections().get(0).description(), "left out keeps it");

        assertThrows(ResponseStatusException.class,
                () -> service.renameCollection("col1", "Holidays", "x".repeat(201)));

        service.renameCollection("col1", "Holidays", "   ");
        assertNull(service.listCollections().get(0).description(), "empty removes it");
        assertNull(service.browse("col1", "").collectionDescription());
    }

    @Test
    void newSubFoldersShowUpWithoutAnySync() throws IOException {
        assertEquals(2, service.browse("col1", "").albums().size());
        Files.createDirectories(root.resolve("Mumbai"));
        write(root.resolve("Mumbai/m1.jpg"), 100, 100, 1);
        assertEquals(2, service.browse("col1", "").albums().size(), "the last count is shown at once");
        service.forgetCounts(); // stands in for the background recount after a few seconds
        assertEquals(3, service.browse("col1", "").albums().size());
        assertEquals(3, service.listCollections().get(0).albumCount());
        assertEquals(collection.getFolder(), service.listCollections().get(0).folder());
    }

    @Test
    void collectionListingShowsAlbumsCountsAndAMixOfCovers() {
        CollectionDTO listed = service.renameCollection("col1", "  Family  ", null);
        assertEquals("Family", listed.name());
        assertEquals(2, listed.albumCount());
        assertEquals(3, listed.photoCount()); // Goa 2 + Hills 1
        assertFalse(listed.covers().isEmpty());
        assertTrue(listed.covers().size() <= 3);
        assertThrows(ResponseStatusException.class, () -> service.renameCollection("col1", "   ", null));
    }

    @Test
    void aCollectionWhoseFolderIsGoneIsHiddenAndComesBackWithTheFolder() throws IOException {
        Path folder = root.resolve("Goa");
        collection.setFolder(root.resolve("gone").toString());

        assertTrue(service.listCollections().isEmpty(), "an unreachable collection is not listed");
        assertThrows(ResponseStatusException.class, () -> service.browse("col1", ""));

        Files.createDirectories(root.resolve("gone"));
        assertEquals(1, service.listCollections().size(), "it returns once the folder is back");
        assertTrue(Files.isDirectory(folder));
    }

    @Test
    void removingACollectionNeverTouchesThePhotos() throws Exception {
        Path photo = root.resolve("Goa/img2.jpg");
        String before = hash(photo);
        service.deleteCollection("col1");
        verify(collectionRepo).deleteById("col1");
        assertEquals(before, hash(photo));
        assertTrue(Files.isDirectory(root.resolve("Goa")));
        assertThrows(ResponseStatusException.class, () -> service.deleteCollection("missing"));
    }

    @Test
    void theCollectionListIsAnsweredFromTheLastCountAndRenamesShowAtOnce() throws IOException {
        assertEquals(3, service.listCollections().get(0).photoCount(), "counted the first time");

        write(root.resolve("Hills/h2.jpg"), 300, 300, 1);
        assertEquals(3, service.listCollections().get(0).photoCount(),
                "a recent count is reused instead of walking the folders again");

        service.forgetCounts();
        assertEquals(4, service.listCollections().get(0).photoCount(), "a fresh count sees the new photo");

        collection.setName("Renamed");
        assertEquals("Renamed", service.listCollections().get(0).name(), "a rename shows at once");
    }

    @Test
    void aLinkInTheMiddleOfAPathCannotLeadOutOfTheCollection() throws IOException {
        Path outside = Files.createTempDirectory("outside");
        Files.createDirectories(outside.resolve("inner"));
        write(outside.resolve("inner/secret.jpg"), 50, 50, 1);
        try {
            Files.createSymbolicLink(root.resolve("Link"), outside);
        } catch (IOException | UnsupportedOperationException ex) {
            return; // symlinks need a privilege on Windows; nothing to check then
        }
        assertThrows(ResponseStatusException.class, () -> service.browse("col1", "Link/inner"));
        assertThrows(ResponseStatusException.class,
                () -> service.listImages("col1", "Link/inner", 0, 60));
        assertThrows(ResponseStatusException.class,
                () -> service.image("col1", "Link/inner", PhotoService.encode("secret.jpg"), 0));
    }

    @Test
    void anAlbumThatLooksEmptyKeepsItsThumbnailCache() throws Exception {
        service.image("col1", "Goa/Beach", PhotoService.encode("b1.png"), 320);
        Path cached = root.resolve("Goa/Beach/.cinebox-thumbs/b1.png.320.jpg");
        assertTrue(Files.exists(cached));

        Files.delete(root.resolve("Goa/Beach/b1.png"));
        service.listImages("col1", "Goa/Beach", 0, 60);

        assertTrue(Files.exists(cached), "nothing is cleaned when the album shows no photos at all");
    }

    @Test
    void thumbnailsOfDeletedPhotosAreCleanedUpAndNothingElseIsTouched() throws Exception {
        service.image("col1", "Goa", PhotoService.encode("img2.jpg"), 320);
        service.image("col1", "Goa", PhotoService.encode("img10.jpg"), 320);
        service.image("col1", "Goa", PhotoService.encode("img10.jpg"), 640);
        Path cache = root.resolve("Goa/.cinebox-thumbs");
        Files.writeString(cache.resolve("my-notes.txt"), "not ours");
        Files.writeString(cache.resolve("odd.jpg"), "not our naming");
        Path keep = root.resolve("Goa/img2.jpg");
        String before = hash(keep);

        Files.delete(root.resolve("Goa/img10.jpg"));
        service.listImages("col1", "Goa", 0, 60);

        assertFalse(Files.exists(cache.resolve("img10.jpg.320.jpg")));
        assertFalse(Files.exists(cache.resolve("img10.jpg.640.jpg")));
        assertTrue(Files.exists(cache.resolve("img2.jpg.320.jpg")), "thumbnail of a photo that is still there stays");
        assertTrue(Files.exists(cache.resolve("my-notes.txt")), "files CineBox did not write stay");
        assertTrue(Files.exists(cache.resolve("odd.jpg")));
        assertEquals(before, hash(keep));
        assertTrue(Files.exists(root.resolve("Goa/notes.txt")));
    }

    @Test
    void cacheFileNamesAreRecognisedOnlyInTheShapeCineBoxWrites() {
        assertEquals("a.jpg", PhotoService.originalOf("a.jpg.320.jpg"));
        assertEquals("my.photo.png", PhotoService.originalOf("my.photo.png.1600.jpg"));
        assertNull(PhotoService.originalOf("a.jpg.999.jpg"));
        assertNull(PhotoService.originalOf("a.jpg"));
        assertNull(PhotoService.originalOf("notes.txt"));
        assertNull(PhotoService.originalOf(".320.jpg"));
        assertNull(PhotoService.originalOf("../a.jpg.320.jpg"));
    }

    @Test
    void foldersWithoutPhotosAreNotListedAsAlbums() throws Exception {
        Files.createDirectories(root.resolve("Blank"));
        Files.createDirectories(root.resolve("OnlyNotes"));
        Files.writeString(root.resolve("OnlyNotes/readme.txt"), "no photos here");
        Files.createDirectories(root.resolve("EmptyShell/Inner/Deeper"));
        Files.createDirectories(root.resolve("Trips/Spain"));
        Files.copy(root.resolve("Goa/img2.jpg"), root.resolve("Trips/Spain/a.jpg"));
        Files.createDirectories(root.resolve("Trips/Unused"));

        List<String> names = service.browse("col1", "").albums().stream()
                .map(PhotoDtos.SubAlbumDTO::name).toList();

        assertFalse(names.contains("Blank"));
        assertFalse(names.contains("OnlyNotes"));
        assertFalse(names.contains("EmptyShell"));
        assertTrue(names.contains("Goa"));
        assertTrue(names.contains("Trips"), "a folder whose photos are further down still counts");

        PhotoDtos.SubAlbumDTO trips = service.browse("col1", "").albums().stream()
                .filter(a -> a.name().equals("Trips")).findFirst().orElseThrow();
        assertEquals(1, trips.subAlbumCount(), "empty sub-folders are not counted either");
        assertEquals(List.of("Spain"), service.browse("col1", "Trips").albums().stream()
                .map(PhotoDtos.SubAlbumDTO::name).toList());

        assertEquals(names.size(), service.listCollections().get(0).albumCount(),
                "the collection card counts only albums that have photos");
        assertTrue(Files.isDirectory(root.resolve("Blank")), "nothing is deleted");
    }

    @Test
    void browsingGivesAFewPhotosToDressThePageHeader() {
        PhotoDtos.BrowseDTO top = service.browse("col1", "");

        assertFalse(top.covers().isEmpty());
        assertTrue(top.covers().size() <= 3);
        assertFalse(service.browse("col1", "Goa").covers().isEmpty());
    }

    @Test
    void naturalOrderPutsTwoBeforeTen() {
        assertTrue(PhotoService.naturalCompare("img2", "img10") < 0);
        assertTrue(PhotoService.naturalCompare("IMG_001", "img_2") < 0);
        assertEquals(0, PhotoService.naturalCompare("a1", "A1"));
    }

    // ---- helpers ----

    private static void write(Path file, int w, int h, int orientation) throws IOException {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        var g = img.createGraphics();
        g.setColor(new Color(180, 120, 60));
        g.fillRect(0, 0, w, h);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        String name = file.getFileName().toString().toLowerCase();
        ImageIO.write(img, name.endsWith(".png") ? "png" : "jpg", out);
        byte[] bytes = out.toByteArray();
        if (orientation != 1 && name.endsWith(".jpg")) {
            byte[] exif = {
                    (byte) 0xFF, (byte) 0xE1, 0, 30, 'E', 'x', 'i', 'f', 0, 0,
                    'M', 'M', 0, 42, 0, 0, 0, 8,
                    0, 1, 0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, (byte) orientation, 0, 0, 0, 0, 0, 0};
            exif[3] = (byte) (exif.length - 2);
            ByteArrayOutputStream withExif = new ByteArrayOutputStream();
            withExif.write(bytes, 0, 2);
            withExif.write(exif);
            withExif.write(bytes, 2, bytes.length - 2);
            bytes = withExif.toByteArray();
        }
        Files.write(file, bytes);
    }

    private static String hash(Path file) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
    }
}
