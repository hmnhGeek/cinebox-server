package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.config.PersonProfileStorageProperties;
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
        when(pictures.save(any())).thenAnswer(call -> {
            StudioBannerPicture picture = call.getArgument(0);
            saved.put(picture.getContentHash(), picture);
            return picture;
        });

        service = new StudioBannerService(studios, items, collections,
                new StudioBannerStorage(properties, new ProfileImageCipher(properties)),
                new StudioBannerFolder(), pictures);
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

    @Test
    void folderPicturesTakeTurnsAndKeepTheirOwnPosition() throws Exception {
        filmsAvailable(true);
        Path folder = pictureFolder();
        service.useFolder("s1", folder.toString());

        List<String> ids = service.pictureIds("s1");
        assertEquals(3, ids.size());
        String first = service.get("s1", null).pictureId();
        for (int i = 0; i < 20; i++) {
            String next = service.get("s1", first).pictureId();
            assertNotEquals(first, next);
            first = next;
        }

        // Listed by name: fake.jpg, one.png, two.png. The fake is never served.
        assertThrows(ResponseStatusException.class, () -> service.picture("s1", ids.get(0)));
        service.repositionPicture("s1", ids.get(1), 10, 20);
        assertEquals(10, service.picturePosition("s1", ids.get(1)).x());
        assertNull(service.picturePosition("s1", ids.get(2)).x());

        Files.move(folder.resolve("one.png"), folder.resolve("renamed.png"));
        String renamed = service.pictureIds("s1").get(1);
        assertEquals(20, service.picturePosition("s1", renamed).y());
        assertThrows(ResponseStatusException.class, () -> service.picture("s1", ids.get(1)));
        assertThrows(ResponseStatusException.class, () -> service.picture("s1", "../one.png"));
    }

    @Test
    void leftOutPicturesAreNotShown() throws Exception {
        filmsAvailable(true);
        service.useFolder("s1", pictureFolder().toString());
        List<String> ids = service.pictureIds("s1");

        assertTrue(service.excludePicture("s1", ids.get(1), true).excluded());
        for (int i = 0; i < 10; i++) {
            assertEquals(ids.get(2), service.get("s1", ids.get(2)).pictureId());
        }
        // Moving it does not put it back.
        assertTrue(service.repositionPicture("s1", ids.get(1), 1, 2).excluded());

        service.excludePicture("s1", ids.get(2), true);
        assertNull(service.get("s1", null).pictureId());

        service.excludePicture("s1", ids.get(1), false);
        assertEquals(ids.get(1), service.get("s1", null).pictureId());
        assertEquals(2, service.get("s1", null).bannerPositionY());
    }

    @Test
    void thumbnailIsSteadyAndSkipsLeftOutPictures() throws Exception {
        filmsAvailable(true);
        Studio studio = new Studio();
        studio.setId("s1");
        assertNull(service.thumbnail(studio));

        service.upload("s1", png(), null, null);
        assertEquals("/api/v1/studios/s1/banner", service.thumbnail(studio).url());

        Path folder = pictureFolder();
        service.useFolder("s1", folder.toString());
        studio.setBannerFolder(folder.toString());
        List<String> ids = service.pictureIds("s1");
        assertTrue(service.thumbnail(studio).url().endsWith(ids.get(1)));

        service.excludePicture("s1", ids.get(1), true);
        assertTrue(service.thumbnail(studio).url().endsWith(ids.get(2)));
        service.excludePicture("s1", ids.get(2), true);
        assertEquals("/api/v1/studios/s1/banner", service.thumbnail(studio).url());

        // A chosen picture is used even when left out, and keeps the choice when renamed.
        assertTrue(service.useAsThumbnail("s1", ids.get(2), true).thumbnail());
        studio.setBannerThumbnailHash(new StudioBannerFolder()
                .hashOf(folder.resolve("two.png")).orElseThrow());
        assertTrue(service.thumbnail(studio).url().endsWith(ids.get(2)));
        Files.move(folder.resolve("two.png"), folder.resolve("zzz.png"));
        assertTrue(service.thumbnail(studio).url().endsWith(service.pictureIds("s1").get(2)));
    }

    @Test
    void folderThatIsAwayLeavesTheSinglePicture() throws Exception {
        filmsAvailable(true);
        service.upload("s1", png(), null, null);
        Path folder = pictureFolder();
        assertNotNull(service.useFolder("s1", folder.toString()).pictureId());
        assertEquals("/api/v1/studios/s1/banner", service.get("s1", null).imageUrl());

        Files.move(folder, temp.resolve("away"));
        var away = service.get("s1", null);
        assertNull(away.pictureId());
        assertEquals("/api/v1/studios/s1/banner", away.bannerUrl());
        assertTrue(away.folderChosen());

        assertFalse(service.stopUsingFolder("s1").folderChosen());
        assertThrows(ResponseStatusException.class,
                () -> service.useFolder("s1", temp.resolve("nowhere").toString()));
    }

    @Test
    void studioWithoutAvailableFilmsIsNotFound() throws Exception {
        filmsAvailable(false);
        assertThrows(ResponseStatusException.class, () -> service.get("s1", null));
        assertThrows(ResponseStatusException.class, () -> service.read("s1"));
        assertThrows(ResponseStatusException.class,
                () -> service.useFolder("s1", temp.toString()));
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
