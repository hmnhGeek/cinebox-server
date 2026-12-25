package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.config.PersonProfileStorageProperties;
import com.webvideoplayer.player.entities.MediaItem;
import com.webvideoplayer.player.entities.Studio;
import com.webvideoplayer.player.repositories.MediaItemRepository;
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
import java.util.List;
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

        service = new StudioBannerService(studios, items, collections,
                new StudioBannerStorage(properties, new ProfileImageCipher(properties)));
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
        assertNull(service.get("s1").bannerUrl());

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
        assertEquals(20, service.get("s1").bannerPositionY());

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

    @Test
    void studioWithoutAvailableFilmsIsNotFound() throws Exception {
        filmsAvailable(false);
        assertThrows(ResponseStatusException.class, () -> service.get("s1"));
        assertThrows(ResponseStatusException.class, () -> service.read("s1"));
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
