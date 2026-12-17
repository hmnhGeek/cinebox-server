package com.webvideoplayer.player.photos;

import com.webvideoplayer.player.photos.PhotoDtos.AlbumHit;
import com.webvideoplayer.player.photos.PhotoDtos.CollectionDTO;
import com.webvideoplayer.player.photos.PhotoDtos.CollectionHit;
import com.webvideoplayer.player.photos.PhotoDtos.CoverDTO;
import com.webvideoplayer.player.photos.PhotoDtos.PhotoHit;
import com.webvideoplayer.player.photos.PhotoDtos.PhotoSearchDTO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Finds photo collections, albums and photos by name (collection name, folder name, file name).
 * Only reads, and only looks at names, never inside a photo. The walk is capped in time and in
 * the number of entries looked at, so a very large or slow drive cannot hold the search up; the
 * answer then says it was cut short.
 */
@Service
@RequiredArgsConstructor
public class PhotoSearchService {

    static final int MIN_QUERY = 2;
    private static final int MAX_COLLECTIONS = 6;
    private static final int MAX_ALBUMS = 12;
    private static final int MAX_PHOTOS = 24;
    private static final int MAX_ENTRIES = 40_000;
    private static final long MAX_MILLIS = 2_000;
    private static final int MAX_DEPTH = 12;

    private final PhotoService photos;

    private static final class Walk {
        final String needle;
        final long started = System.currentTimeMillis();
        int entries;
        boolean truncated;
        final List<AlbumHit> albums = new ArrayList<>();
        final List<PhotoHit> found = new ArrayList<>();

        Walk(String needle) {
            this.needle = needle;
        }

        boolean full() {
            return albums.size() >= MAX_ALBUMS && found.size() >= MAX_PHOTOS;
        }

        boolean outOfBudget() {
            if (entries > MAX_ENTRIES || System.currentTimeMillis() - started > MAX_MILLIS) {
                truncated = true;
            }
            return truncated;
        }
    }

    public PhotoSearchDTO search(String query) {
        String text = query == null ? "" : query.trim();
        if (text.length() < MIN_QUERY) {
            return new PhotoSearchDTO(text, List.of(), List.of(), List.of(), false);
        }
        String needle = text.toLowerCase(Locale.ROOT);
        Walk walk = new Walk(needle);
        List<CollectionHit> collectionHits = new ArrayList<>();

        for (PhotoService.Root root : photos.availableRoots()) {
            if (collectionHits.size() < MAX_COLLECTIONS
                    && root.collection().getName().toLowerCase(Locale.ROOT).contains(needle)) {
                CollectionDTO summary = photos.summary(root.collection());
                collectionHits.add(new CollectionHit(summary.id(), summary.name(), summary.albumCount(),
                        summary.photoCount(), summary.covers().isEmpty() ? null : summary.covers().get(0)));
            }
            if (!walk.full() && !walk.outOfBudget()) {
                visit(root, root.path(), 0, walk);
            }
        }
        return new PhotoSearchDTO(text, collectionHits, walk.albums, walk.found, walk.truncated);
    }

    private void visit(PhotoService.Root root, Path dir, int depth, Walk walk) {
        if (depth > MAX_DEPTH || walk.full() || walk.outOfBudget()) {
            return;
        }
        PhotoService.Scan scan;
        try {
            scan = photos.scan(dir);
        } catch (ResponseStatusException ex) {
            return;
        }
        String rel = photos.relative(root.path(), dir);
        String collectionId = root.collection().getId();
        String albumName = depth == 0 ? root.collection().getName() : dir.getFileName().toString();

        for (Path image : scan.images()) {
            walk.entries++;
            String name = image.getFileName().toString();
            if (walk.found.size() < MAX_PHOTOS && name.toLowerCase(Locale.ROOT).contains(walk.needle)) {
                walk.found.add(new PhotoHit(collectionId, root.collection().getName(), rel, albumName,
                        PhotoService.encode(name), name));
            }
        }
        for (Path folder : scan.folders()) {
            walk.entries++;
            String name = folder.getFileName().toString();
            if (walk.albums.size() < MAX_ALBUMS && name.toLowerCase(Locale.ROOT).contains(walk.needle)
                    && photos.containsPhotos(folder, 0)) {
                String folderRel = photos.relative(root.path(), folder);
                List<CoverDTO> covers = photos.covers(collectionId, root.path(), folderRel);
                Path inside = folder;
                walk.albums.add(new AlbumHit(collectionId, root.collection().getName(), folderRel, name,
                        photos.scan(inside).images().size(), covers.isEmpty() ? null : covers.get(0)));
            }
            visit(root, folder, depth + 1, walk);
            if (walk.full() || walk.outOfBudget()) {
                return;
            }
        }
    }
}
