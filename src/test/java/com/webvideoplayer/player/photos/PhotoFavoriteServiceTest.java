package com.webvideoplayer.player.photos;

import com.webvideoplayer.player.auth.SignedIn;
import com.webvideoplayer.player.auth.CollectionGrantRepository;
import com.webvideoplayer.player.entities.PhotoCollection;
import com.webvideoplayer.player.entities.PhotoFavorite;
import com.webvideoplayer.player.repositories.PhotoCollectionRepository;
import com.webvideoplayer.player.repositories.PhotoFavoriteRepository;
import com.webvideoplayer.player.auth.CurrentUser;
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
import java.util.Optional;

import javax.imageio.ImageIO;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PhotoFavoriteServiceTest {

    @TempDir
    Path temp;

    private final List<PhotoFavorite> rows = new ArrayList<>();
    private PhotoFavoriteService service;
    private Path library;

    @BeforeEach
    void setUp() throws IOException {
        SignedIn.admin();
        library = temp.resolve("lib");
        Files.createDirectories(library.resolve("Goa"));
        ImageIO.write(new BufferedImage(8, 4, BufferedImage.TYPE_INT_RGB), "png",
                library.resolve("Goa/beach.png").toFile());

        PhotoCollection collection = new PhotoCollection();
        collection.setId("c1");
        collection.setName("Trips");
        collection.setFolder(library.toString());
        PhotoCollectionRepository collections = mock(PhotoCollectionRepository.class);
        when(collections.findAllByOrderByNameAsc()).thenReturn(List.of(collection));

        PhotoFavoriteRepository repository = mock(PhotoFavoriteRepository.class);
        when(repository.findByOwnerIdOrderByCreatedAtDesc("local")).thenReturn(rows);
        when(repository.findByOwnerIdAndCollectionIdAndKindAndAlbumPathAndFileName(
                any(), any(), any(), any(), any())).thenAnswer(call -> Optional.ofNullable(rows.stream()
                .filter(f -> f.getKind().equals(call.getArgument(2))
                        && f.getAlbumPath().equals(call.getArgument(3))
                        && f.getFileName().equals(call.getArgument(4)))
                .findFirst().orElse(null)));
        when(repository.save(any(PhotoFavorite.class))).thenAnswer(call -> {
            rows.add(call.getArgument(0));
            return call.getArgument(0);
        });

        service = new PhotoFavoriteService(repository, new PhotoService(collections, new CurrentUser(), mock(CollectionGrantRepository.class)), new CurrentUser());
    }

    @Test
    void albumsAndPhotosAreListedSeparatelyAndNotDuplicated() {
        service.add("c1", "Goa", null);
        service.add("c1", "Goa", PhotoService.encode("beach.png"));
        service.add("c1", "Goa", PhotoService.encode("beach.png"));

        assertEquals(2, rows.size());
        assertEquals("Goa", service.list().albums().get(0).name());
        assertEquals("beach.png", service.list().photos().get(0).name());
        assertEquals(8, service.list().photos().get(0).width());
    }

    @Test
    void anUnreachableDriveHidesButKeepsFavourites() throws IOException {
        service.add("c1", "Goa", null);
        Files.move(library, temp.resolve("away"));

        assertTrue(service.list().albums().isEmpty());
        assertEquals(1, rows.size());

        Files.move(temp.resolve("away"), library);
        assertEquals(1, service.list().albums().size());
    }

    @Test
    void pathsOutsideTheCollectionAreRefused() {
        assertThrows(ResponseStatusException.class, () -> service.add("c1", "../", null));
        assertThrows(ResponseStatusException.class,
                () -> service.add("c1", "Goa", PhotoService.encode("../../secret.png")));
        assertTrue(rows.isEmpty());
    }
}
