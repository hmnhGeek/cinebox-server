package com.webvideoplayer.player.photos;

import com.webvideoplayer.player.auth.CollectionGrantRepository;
import com.webvideoplayer.player.auth.CurrentUser;
import com.webvideoplayer.player.auth.SignedIn;
import com.webvideoplayer.player.entities.LinkedAlbum;
import com.webvideoplayer.player.entities.PhotoCollection;
import com.webvideoplayer.player.repositories.LinkedAlbumRepository;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import com.webvideoplayer.player.repositories.PhotoCollectionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.server.ResponseStatusException;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import javax.imageio.ImageIO;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LinkedAlbumServiceTest {

    @TempDir
    Path temp;

    private final List<LinkedAlbum> rows = new ArrayList<>();
    private LinkedAlbumService service;
    private Path library;

    @BeforeEach
    void setUp() throws IOException {
        SignedIn.admin();
        library = temp.resolve("lib");
        picture("Film One/a.png");
        picture("Film One/Sets/b.png");
        picture("Film Two/c.png");
        Files.createDirectories(library.resolve("Empty"));

        PhotoCollection collection = new PhotoCollection();
        collection.setId("c1");
        collection.setName("Stills");
        collection.setFolder(library.toString());
        PhotoCollectionRepository collections = mock(PhotoCollectionRepository.class);
        when(collections.findAllByOrderByNameAsc()).thenReturn(List.of(collection));
        when(collections.findById("c1")).thenReturn(java.util.Optional.of(collection));

        LinkedAlbumRepository links = mock(LinkedAlbumRepository.class);
        when(links.findByMediaItemIdOrderByCreatedAtAsc(anyString())).thenAnswer(call -> rows.stream()
                .filter(row -> row.getMediaItemId().equals(call.getArgument(0))).toList());
        when(links.save(any(LinkedAlbum.class))).thenAnswer(call -> {
            rows.add(call.getArgument(0));
            return call.getArgument(0);
        });
        doAnswer(call -> rows.remove((LinkedAlbum) call.getArgument(0))).when(links).delete(any(LinkedAlbum.class));
        MediaItemRepository items = mock(MediaItemRepository.class);
        when(items.existsById(anyString())).thenReturn(true);

        PhotoService photos = new PhotoService(collections, new CurrentUser(), mock(CollectionGrantRepository.class));
        service = new LinkedAlbumService(links, items, photos);
    }

    private void picture(String name) throws IOException {
        Path file = library.resolve(name);
        Files.createDirectories(file.getParent());
        ImageIO.write(new BufferedImage(8, 4, BufferedImage.TYPE_INT_RGB), "png", file.toFile());
    }

    @Test
    void aLinkedAlbumShowsItsPhotosAndItsSubAlbums() {
        service.link("m1", "c1", "Film One");
        service.link("m1", "c1", "Film One");

        assertEquals(1, rows.size());
        assertEquals(2, service.albums("m1").get(0).photoCount());
        assertEquals(2, service.pictures("m1").size());
        assertTrue(service.pictures("m2").isEmpty());
    }

    @Test
    void aPhotoIsServedOnlyThroughAMovieItsFolderIsLinkedTo() {
        service.link("m1", "c1", "Film One");
        service.link("m2", "c1", "Film Two");
        String other = service.pictures("m2").get(0).id();

        assertEquals("c.png", service.image("m2", other, 0).file().getFileName().toString());
        assertThrows(ResponseStatusException.class, () -> service.image("m1", other, 0));
    }

    @Test
    void anUnreachableFolderHidesButKeepsTheLink() throws IOException {
        service.link("m1", "c1", "Film One");
        Files.move(library, temp.resolve("away"));

        assertTrue(service.albums("m1").isEmpty());
        assertTrue(service.pictures("m1").isEmpty());
        assertEquals(1, rows.size());
        service.unlink("m1", "c1", "Film One");
        assertTrue(rows.isEmpty());
    }

    @Test
    void aMemberWithoutTheCollectionSeesTheStillsButNotTheAlbums() {
        service.link("m1", "c1", "Film One");
        String id = service.pictures("m1").get(0).id();
        SignedIn.member(java.util.Set.of(), java.util.Set.of());

        assertTrue(service.albums("m1").isEmpty());
        assertEquals(2, service.pictures("m1").size());
        assertTrue(service.canShow("m1", id));
        assertThrows(ResponseStatusException.class, () -> service.image("m2", id, 0));
        assertThrows(ResponseStatusException.class, () -> service.link("m1", "c1", "Film Two"));
    }

    @Test
    void foldersWithoutPhotosOrOutsideTheCollectionAreRefused() {
        assertThrows(ResponseStatusException.class, () -> service.link("m1", "c1", "Empty"));
        assertThrows(ResponseStatusException.class, () -> service.link("m1", "c1", ".."));
        assertThrows(ResponseStatusException.class, () -> service.link("m1", "c1", ""));
        assertThrows(ResponseStatusException.class, () -> service.link("m1", "nope", ""));
        assertTrue(rows.isEmpty());
    }
}
