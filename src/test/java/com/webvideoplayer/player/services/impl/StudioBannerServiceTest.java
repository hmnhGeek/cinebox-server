package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.config.PersonProfileStorageProperties;
import com.webvideoplayer.player.db.WriteTurns;
import com.webvideoplayer.player.dto.StudioDetailsDTO;
import com.webvideoplayer.player.entities.MediaItem;
import com.webvideoplayer.player.entities.Studio;
import com.webvideoplayer.player.entities.StudioBannerPicture;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import com.webvideoplayer.player.repositories.StudioBannerPictureRepository;
import com.webvideoplayer.player.repositories.StudioRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.data.domain.PageImpl;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.server.ResponseStatusException;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class StudioBannerServiceTest {

    @TempDir
    Path temp;

    private final MediaItemRepository items = mock(MediaItemRepository.class);
    private final CollectionService collections = mock(CollectionService.class);
    private StudioBannerService service;
    private Path root;
    private StudioBannerImports imports;

    @BeforeEach
    void setUp() throws Exception {
        root = Files.createDirectory(temp.resolve("profiles"));
        Files.writeString(root.resolve(".cinebox-profile-storage"), "x");
        PersonProfileStorageProperties properties = new PersonProfileStorageProperties();
        properties.setRoot(root);
        properties.setKeyFile(temp.resolve("keys").resolve("k.key"));

        Studio studio = new Studio();
        studio.setId("s1");
        studio.setName("Aurora");
        StudioRepository studios = mock(StudioRepository.class);
        when(studios.findById("s1")).thenReturn(Optional.of(studio));

        Map<String, StudioBannerPicture> saved = new HashMap<>();
        StudioBannerPictureRepository pictures = mock(StudioBannerPictureRepository.class);
        when(pictures.findByStudioIdAndContentHash(any(), any()))
                .thenAnswer(call -> Optional.ofNullable(saved.get(call.<String>getArgument(1))));
        when(pictures.findByStudioId(any()))
                .thenAnswer(call -> List.copyOf(saved.values()));
        when(pictures.save(any())).thenAnswer(call -> {
            StudioBannerPicture picture = call.getArgument(0);
            saved.put(picture.getContentHash(), picture);
            return picture;
        });

        StudioBannerStorage storage =
                new StudioBannerStorage(properties, new ProfileImageCipher(properties));
        StudioBannerFolder folders = new StudioBannerFolder();
        imports = new StudioBannerImports(storage, folders, pictures, studios, new WriteTurns());
        service = new StudioBannerService(studios, items, collections,
                storage, folders, pictures, imports);
    }

    private void filmsAvailable(boolean available) {
        when(collections.getAvailableCollectionIds()).thenReturn(List.of("c1"));
        when(items.findVideosByStudio(any(), any(), any())).thenReturn(
                new PageImpl<>(available ? List.of(new MediaItem()) : List.<MediaItem>of()));
    }

    private static MockMultipartFile png() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), "png", out);
        return new MockMultipartFile("file", "a.png", "image/png", out.toByteArray());
    }

    private Path studios() {
        return temp.resolve("studio-profiles");
    }

    private static Path onlyFolder(Path in) throws Exception {
        try (var entries = Files.list(in)) {
            return entries.filter(Files::isDirectory).findFirst().orElse(null);
        }
    }

    @Test
    void uploadedBannerCanBeReadAndRemoved() throws Exception {
        filmsAvailable(true);
        assertNull(service.get("s1", null).bannerUrl());

        assertEquals("/api/v1/studios/s1/banner", service.upload("s1", png(), null, null).bannerUrl());
        assertEquals("image/png", service.read("s1").contentType());

        // On disk: its own folder, an opaque ID inside, nothing in the actor storage.
        assertNull(onlyFolder(root));
        Path folder = onlyFolder(studios());
        assertTrue(folder.getFileName().toString()
                .matches("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[0-9a-f]{4}-[0-9a-f]{12}"));
        assertTrue(Files.isRegularFile(folder.resolve("hero.cbx")));

        assertNull(service.remove("s1").bannerUrl());
        assertFalse(Files.exists(folder));
    }

    @Test
    void positionIsSavedAndResetWithThePicture() throws Exception {
        filmsAvailable(true);
        assertThrows(ResponseStatusException.class, () -> service.reposition("s1", 10, 20));

        service.upload("s1", png(), 10, 20);
        assertEquals(20, service.get("s1", null).bannerPositionY());

        byte[] stored = Files.readAllBytes(onlyFolder(studios()).resolve("hero.cbx"));
        assertEquals(80, service.reposition("s1", 80, 0).bannerPositionX());
        assertArrayEquals(stored, Files.readAllBytes(onlyFolder(studios()).resolve("hero.cbx")));

        assertThrows(ResponseStatusException.class, () -> service.reposition("s1", 101, 0));
        assertThrows(ResponseStatusException.class, () -> service.reposition("s1", 5, null));

        assertNull(service.upload("s1", png(), null, null).bannerPositionX());
        service.reposition("s1", 1, 2);
        service.remove("s1");
        assertNull(service.upload("s1", png(), null, null).bannerPositionY());
    }

    private Path pictureFolder() throws Exception {
        Path folder = Files.createDirectory(temp.resolve("wallpapers"));
        Files.write(folder.resolve("one.png"), png().getBytes());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(9, 8, BufferedImage.TYPE_INT_RGB), "png", out);
        Files.write(folder.resolve("two.png"), out.toByteArray());
        Files.writeString(folder.resolve("notes.txt"), "not a picture");
        Files.writeString(folder.resolve("fake.jpg"), "not a picture either");
        Files.write(folder.resolve(".hidden.png"), png().getBytes());
        return folder;
    }

    /** Imports and waits for it to finish. */
    private StudioDetailsDTO importAndWait(Path folder) {
        service.importFolder("s1", folder.toString());
        imports.await();
        return service.get("s1", null);
    }

    @Test
    void importReportsItsProgressAndCanBeForgotten() throws Exception {
        filmsAvailable(true);
        var started = service.importFolder("s1", pictureFolder().toString());
        assertEquals(3, started.total());
        imports.await();

        var finished = imports.statuses().get(0);
        assertEquals("DONE", finished.state());
        assertEquals(3, finished.done());
        assertEquals(1, finished.skipped());
        imports.dismiss("s1");
        assertTrue(imports.statuses().isEmpty());

        Path empty = Files.createDirectory(temp.resolve("empty"));
        assertThrows(ResponseStatusException.class,
                () -> service.importFolder("s1", empty.toString()));
    }

    @Test
    void importedPicturesAreEncryptedAndOutliveTheFolder() throws Exception {
        filmsAvailable(true);
        Path folder = pictureFolder();
        byte[] original = Files.readAllBytes(folder.resolve("one.png"));
        assertNotNull(importAndWait(folder).pictureId());

        // The fake and the hidden file are passed over; the originals are untouched.
        List<String> ids = service.pictureIds("s1");
        assertEquals(2, ids.size());
        assertArrayEquals(original, Files.readAllBytes(folder.resolve("one.png")));
        try (var files = Files.walk(studios())) {
            List<Path> stored = files.filter(Files::isRegularFile)
                    .filter(file -> !file.getFileName().toString().startsWith(".")).toList();
            assertEquals(2, stored.size());
            for (Path file : stored) {
                assertEquals("hero.cbx", file.getFileName().toString());
                assertEquals('C', Files.readAllBytes(file)[0]);
            }
        }

        // Without the folder they are still shown, each in turn.
        Files.move(folder, temp.resolve("away"));
        String first = service.get("s1", null).pictureId();
        for (int i = 0; i < 20; i++) {
            String next = service.get("s1", first).pictureId();
            assertNotEquals(first, next);
            first = next;
        }
        assertEquals("image/png", service.picture("s1", ids.get(0)).contentType());
        assertThrows(ResponseStatusException.class, () -> service.picture("s1", "../one.png"));
    }

    @Test
    void leftOutPicturesAreNotShown() throws Exception {
        filmsAvailable(true);
        importAndWait(pictureFolder());
        List<String> ids = service.pictureIds("s1");

        assertTrue(service.excludePicture("s1", ids.get(0), true).excluded());
        for (int i = 0; i < 10; i++) {
            assertEquals(ids.get(1), service.get("s1", ids.get(1)).pictureId());
        }
        assertTrue(service.repositionPicture("s1", ids.get(0), 1, 2).excluded());

        service.excludePicture("s1", ids.get(1), true);
        assertNull(service.get("s1", null).pictureId());

        service.excludePicture("s1", ids.get(0), false);
        assertEquals(2, service.get("s1", null).bannerPositionY());
    }

    @Test
    void onlyRemovingPicturesDeletesTheCopies() throws Exception {
        filmsAvailable(true);
        Path folder = pictureFolder();
        importAndWait(folder);
        List<String> ids = service.pictureIds("s1");
        service.repositionPicture("s1", ids.get(0), 3, 4);

        // A single picture takes over, and the imported ones wait.
        var single = service.upload("s1", png(), null, null);
        assertFalse(single.folderChosen());
        assertTrue(single.hasPictures());
        assertEquals(2, service.pictureIds("s1").size());
        assertNotNull(service.useImported("s1").pictureId());

        var removed = service.removePictures("s1");
        assertFalse(removed.hasPictures());
        assertEquals("/api/v1/studios/s1/banner", removed.bannerUrl());
        assertThrows(ResponseStatusException.class, () -> service.picture("s1", ids.get(0)));

        importAndWait(folder);
        assertEquals(3, service.picturePosition("s1", ids.get(0)).x());
        assertThrows(ResponseStatusException.class,
                () -> service.importFolder("s1", temp.resolve("nowhere").toString()));
    }

    @Test
    void studioWithoutAvailableFilmsIsNotFound() throws Exception {
        filmsAvailable(false);
        assertThrows(ResponseStatusException.class, () -> service.get("s1", null));
        assertThrows(ResponseStatusException.class, () -> service.read("s1"));
        assertThrows(ResponseStatusException.class,
                () -> service.importFolder("s1", temp.toString()));
        assertThrows(ResponseStatusException.class, () -> service.pictureIds("s1"));
        assertThrows(ResponseStatusException.class, () -> service.upload("s1", png(), null, null));
        assertFalse(Files.exists(studios()));
    }

    @Test
    void missingKeyIsNotReplacedWhileActorPicturesNeedIt() throws Exception {
        filmsAvailable(true);
        Files.createDirectory(root.resolve("actor-1"));
        Files.writeString(root.resolve("actor-1/profile.cbx"), "x");

        assertThrows(ResponseStatusException.class, () -> service.upload("s1", png(), null, null));
        assertFalse(Files.exists(temp.resolve("keys").resolve("k.key")));
    }
}
