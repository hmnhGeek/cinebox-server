package com.webvideoplayer.player.photos;

import com.webvideoplayer.player.entities.LinkedAlbum;
import com.webvideoplayer.player.photos.PhotoDtos.CoverDTO;
import com.webvideoplayer.player.repositories.LinkedAlbumRepository;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The photo albums linked to a movie. Only database rows are written: photos and folders are
 * never changed. A link whose folder cannot be reached is left out but kept, so it returns with
 * the drive.
 *
 * <p>Linking shares: whoever may open the movie sees the album's photos in its gallery. The album
 * itself, and its place in Photos, stay with those who may see the photo collection. Callers make
 * sure the viewer may open the movie.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class LinkedAlbumService {

    /** Marks a gallery picture that lives in a linked album; never occurs in the gallery's own ids. */
    private static final String PREFIX = "a~";
    /** How far below a linked folder its photos are looked for. */
    private static final int MAX_DEPTH = 6;

    public record Album(String collectionId, String collectionName, String path, String name,
            int photoCount, CoverDTO cover) {
    }

    /** One photo of a linked album. */
    public record Picture(String id, Path file) {
    }

    private final LinkedAlbumRepository links;
    private final MediaItemRepository mediaItems;
    private final PhotoService photos;

    @Transactional(readOnly = true)
    public List<Album> albums(String mediaItemId) {
        // Only for collections the viewer may browse, so others get no way into them.
        Map<String, PhotoService.Root> roots = byId(photos.availableRoots());
        List<Album> out = new ArrayList<>();
        for (LinkedAlbum link : links.findByMediaItemIdOrderByCreatedAtAsc(mediaItemId)) {
            PhotoService.Root root = roots.get(link.getCollectionId());
            if (root == null) {
                continue;
            }
            try {
                Path dir = photos.resolveDir(root.path(), link.getAlbumPath());
                List<Path> images = new ArrayList<>();
                collect(dir, 0, images);
                String name = link.getAlbumPath().isEmpty()
                        ? root.collection().getName()
                        : dir.getFileName().toString();
                CoverDTO cover = images.isEmpty() ? null
                        : new CoverDTO(link.getCollectionId(),
                                photos.relative(root.path(), images.get(0).getParent()),
                                PhotoService.encode(images.get(0).getFileName().toString()));
                out.add(new Album(link.getCollectionId(), root.collection().getName(),
                        link.getAlbumPath(), name, images.size(), cover));
            } catch (ResponseStatusException unreachable) {
                // Gone or unreadable just now: hidden, not forgotten.
            }
        }
        return out;
    }

    /** Every photo of the linked albums, album by album. A photo reached by two links is listed once. */
    @Transactional(readOnly = true)
    public List<Picture> pictures(String mediaItemId) {
        Map<String, PhotoService.Root> roots = byId(photos.allAvailableRoots());
        Map<String, Picture> out = new LinkedHashMap<>();
        for (LinkedAlbum link : links.findByMediaItemIdOrderByCreatedAtAsc(mediaItemId)) {
            PhotoService.Root root = roots.get(link.getCollectionId());
            if (root == null) {
                continue;
            }
            try {
                List<Path> images = new ArrayList<>();
                collect(photos.resolveDir(root.path(), link.getAlbumPath()), 0, images);
                for (Path file : images) {
                    String id = encodeId(link.getCollectionId(),
                            photos.relative(root.path(), file.getParent()), file.getFileName().toString());
                    out.putIfAbsent(id, new Picture(id, file));
                }
            } catch (ResponseStatusException unreachable) {
                // As above.
            }
        }
        return List.copyOf(out.values());
    }

    /**
     * One photo of a linked album: the original (size 0) or a thumbnail. Refused unless the photo
     * sits in a folder linked to this movie.
     */
    @Transactional(readOnly = true)
    public PhotoService.Served image(String mediaItemId, String imageId, int thumbSize) {
        String[] parts = decodeId(imageId);
        String collectionId = parts[0];
        String album = parts[1];
        boolean linked = links.findByMediaItemIdOrderByCreatedAtAsc(mediaItemId).stream()
                .anyMatch(link -> link.getCollectionId().equals(collectionId)
                        && within(link.getAlbumPath(), album));
        PhotoService.Root root = byId(photos.allAvailableRoots()).get(collectionId);
        if (!linked || root == null) {
            throw notFound();
        }
        return photos.served(root.path(), album, PhotoService.encode(parts[2]), thumbSize);
    }

    public boolean canShow(String mediaItemId, String imageId) {
        try {
            image(mediaItemId, imageId, 0);
            return true;
        } catch (ResponseStatusException hidden) {
            return false;
        }
    }

    /** Linking twice changes nothing. */
    public void link(String mediaItemId, String collectionId, String path) {
        if (!mediaItems.existsById(mediaItemId)) {
            throw notFound();
        }
        PhotoService.Root root = byId(photos.availableRoots()).get(collectionId);
        if (root == null) {
            throw notFound();
        }
        Path dir = photos.resolveDir(root.path(), path);
        String album = photos.relative(root.path(), dir);
        if (album.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Choose an album inside the collection, not the whole collection.");
        }
        List<Path> images = new ArrayList<>();
        collect(dir, 0, images);
        if (images.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "That folder has no photos.");
        }
        boolean present = links.findByMediaItemIdOrderByCreatedAtAsc(mediaItemId).stream()
                .anyMatch(link -> link.getCollectionId().equals(collectionId) && link.getAlbumPath().equals(album));
        if (!present) {
            LinkedAlbum link = new LinkedAlbum();
            link.setMediaItemId(mediaItemId);
            link.setCollectionId(collectionId);
            link.setAlbumPath(album);
            links.save(link);
        }
    }

    /** Works without the drive, so a link can always be removed. */
    public void unlink(String mediaItemId, String collectionId, String path) {
        String album = path == null ? "" : path;
        links.findByMediaItemIdOrderByCreatedAtAsc(mediaItemId).stream()
                .filter(link -> link.getCollectionId().equals(collectionId) && link.getAlbumPath().equals(album))
                .forEach(links::delete);
    }

    /** When a photo collection is removed from CineBox. */
    public void forget(String collectionId) {
        links.deleteByCollectionId(collectionId);
    }

    private static Map<String, PhotoService.Root> byId(List<PhotoService.Root> roots) {
        Map<String, PhotoService.Root> out = new HashMap<>();
        for (PhotoService.Root root : roots) {
            out.put(root.collection().getId(), root);
        }
        return out;
    }

    private void collect(Path dir, int depth, List<Path> into) {
        PhotoService.Scan scan;
        try {
            scan = photos.scan(dir);
        } catch (ResponseStatusException unreadable) {
            if (depth == 0) {
                throw unreadable;
            }
            return;
        }
        into.addAll(scan.images());
        if (depth < MAX_DEPTH) {
            for (Path folder : scan.folders()) {
                collect(folder, depth + 1, into);
            }
        }
    }

    private static boolean within(String linked, String album) {
        return linked.isEmpty() || album.equals(linked) || album.startsWith(linked + "/");
    }

    private static String encodeId(String collectionId, String album, String fileName) {
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(
                String.join("\n", collectionId, album, fileName).getBytes(StandardCharsets.UTF_8));
    }

    private static String[] decodeId(String imageId) {
        if (imageId == null || !imageId.startsWith(PREFIX)) {
            throw notFound();
        }
        try {
            String[] parts = new String(Base64.getUrlDecoder().decode(imageId.substring(PREFIX.length())),
                    StandardCharsets.UTF_8).split("\n", -1);
            if (parts.length != 3) {
                throw notFound();
            }
            return parts;
        } catch (IllegalArgumentException invalid) {
            throw notFound();
        }
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Not found");
    }
}
