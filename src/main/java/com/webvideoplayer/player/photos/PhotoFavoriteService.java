package com.webvideoplayer.player.photos;

import com.webvideoplayer.player.entities.PhotoFavorite;
import com.webvideoplayer.player.photos.PhotoDtos.CoverDTO;
import com.webvideoplayer.player.repositories.PhotoFavoriteRepository;
import com.webvideoplayer.player.services.impl.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Favourite albums and photos, kept per owner. Only database rows are written: photos and
 * folders are never changed. An entry whose folder or file cannot be reached is left out of the
 * list but kept, so it returns with the drive.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class PhotoFavoriteService {

    public record FavoriteAlbum(String collectionId, String collectionName, String path, String name,
            int photoCount, List<CoverDTO> covers) {
    }

    public record FavoritePhoto(String collectionId, String collectionName, String path, String albumName, String imageId,
            String name, int width, int height, long sizeBytes, long modifiedAt) {
    }

    public record Listing(List<FavoriteAlbum> albums, List<FavoritePhoto> photos) {
    }

    /** Identifies a favourite, so controls can show whether they are on. */
    public record Key(String kind, String collectionId, String path, String imageId) {
    }

    private final PhotoFavoriteRepository favorites;
    private final PhotoService photos;
    private final CurrentUser currentUser;

    @Transactional(readOnly = true)
    public List<Key> keys() {
        return favorites.findByOwnerIdOrderByCreatedAtDesc(currentUser.id()).stream()
                .map(f -> new Key(f.getKind(), f.getCollectionId(), f.getAlbumPath(),
                        f.getFileName().isEmpty() ? "" : PhotoService.encode(f.getFileName())))
                .toList();
    }

    @Transactional(readOnly = true)
    public Listing list() {
        Map<String, PhotoService.Root> roots = new HashMap<>();
        for (PhotoService.Root root : photos.availableRoots()) {
            roots.put(root.collection().getId(), root);
        }
        List<FavoriteAlbum> albums = new ArrayList<>();
        List<FavoritePhoto> pictures = new ArrayList<>();
        for (PhotoFavorite favorite : favorites.findByOwnerIdOrderByCreatedAtDesc(currentUser.id())) {
            PhotoService.Root root = roots.get(favorite.getCollectionId());
            if (root == null) {
                continue;
            }
            try {
                Path dir = photos.resolveDir(root.path(), favorite.getAlbumPath());
                String name = favorite.getAlbumPath().isEmpty()
                        ? root.collection().getName()
                        : dir.getFileName().toString();
                if (PhotoFavorite.ALBUM.equals(favorite.getKind())) {
                    albums.add(new FavoriteAlbum(favorite.getCollectionId(), root.collection().getName(),
                            favorite.getAlbumPath(), name, photos.scan(dir).images().size(),
                            photos.covers(favorite.getCollectionId(), root.path(), favorite.getAlbumPath())));
                } else if (PhotoFavorite.PHOTO.equals(favorite.getKind())) {
                    Path file = photos.resolveFile(dir, favorite.getFileName());
                    int[] size = PhotoService.dimensions(file);
                    pictures.add(new FavoritePhoto(favorite.getCollectionId(), root.collection().getName(),
                            favorite.getAlbumPath(), name,
                            PhotoService.encode(favorite.getFileName()), favorite.getFileName(),
                            size[0], size[1], PhotoService.size(file), PhotoService.modified(file)));
                }
            } catch (ResponseStatusException unreachable) {
                // Gone or unreadable just now: hidden, not forgotten.
            }
        }
        return new Listing(albums, pictures);
    }

    /** Adds an album (no image id) or a photo. Adding twice changes nothing. */
    public void add(String collectionId, String path, String imageId) {
        PhotoService.Root root = photos.availableRoots().stream()
                .filter(r -> r.collection().getId().equals(collectionId))
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(
                        org.springframework.http.HttpStatus.NOT_FOUND, "Collection not found"));
        Path dir = photos.resolveDir(root.path(), path);
        String album = photos.relative(root.path(), dir);
        String fileName = "";
        if (imageId != null && !imageId.isEmpty()) {
            fileName = photos.resolveFile(dir, PhotoService.decode(imageId)).getFileName().toString();
        }
        String kind = fileName.isEmpty() ? PhotoFavorite.ALBUM : PhotoFavorite.PHOTO;
        if (find(collectionId, kind, album, fileName).isEmpty()) {
            PhotoFavorite favorite = new PhotoFavorite();
            favorite.setOwnerId(currentUser.id());
            favorite.setCollectionId(collectionId);
            favorite.setKind(kind);
            favorite.setAlbumPath(album);
            favorite.setFileName(fileName);
            favorites.save(favorite);
        }
    }

    /** Works without the drive, so an entry can always be removed. */
    public void remove(String collectionId, String path, String imageId) {
        String fileName = imageId == null || imageId.isEmpty() ? "" : PhotoService.decode(imageId);
        String kind = fileName.isEmpty() ? PhotoFavorite.ALBUM : PhotoFavorite.PHOTO;
        find(collectionId, kind, path == null ? "" : path, fileName).ifPresent(favorites::delete);
    }

    /** When a collection is removed from CineBox. */
    public void forget(String collectionId) {
        favorites.deleteByCollectionId(collectionId);
    }

    private java.util.Optional<PhotoFavorite> find(String collectionId, String kind, String album,
            String fileName) {
        return favorites.findByOwnerIdAndCollectionIdAndKindAndAlbumPathAndFileName(
                currentUser.id(), collectionId, kind, album, fileName);
    }
}
