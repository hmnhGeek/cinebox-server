package com.webvideoplayer.player.photos;

import com.webvideoplayer.player.photos.PhotoDtos.AlbumHit;
import com.webvideoplayer.player.photos.PhotoDtos.CollectionDTO;
import com.webvideoplayer.player.photos.PhotoDtos.CollectionHit;
import com.webvideoplayer.player.photos.PhotoDtos.CoverDTO;
import com.webvideoplayer.player.photos.PhotoDtos.PhotoHit;
import com.webvideoplayer.player.photos.PhotoDtos.PhotoSearchDTO;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.stream.Collectors;

/**
 * Finds photo collections, albums and photos by name (collection name or description, folder name, file name),
 * and albums by the people and tags on them.
 * Only reads, and only looks at names, never inside a photo.
 *
 * <p>Walking a big photo library on every keystroke would be slow, so the names are kept in
 * memory: they are read once when the app starts and again in the background whenever they are
 * more than {@link #REFRESH_AFTER_MILLIS} old, and a search is a quick match over that list. A
 * collection that has not been read yet is read on the spot (the first time only).
 */
@Service
@RequiredArgsConstructor
public class PhotoSearchService {

    static final int MIN_QUERY = 2;
    static final long REFRESH_AFTER_MILLIS = 30_000;
    private static final int MAX_COLLECTIONS = 6;
    private static final int MAX_ALBUMS = 12;
    private static final int MAX_PHOTOS = 24;
    private static final int MAX_ENTRIES = 400_000;
    private static final int MAX_DEPTH = 12;

    private final PhotoService photos;
    private final PhotoLabelService labels;

    /** One folder that holds photos somewhere inside it. */
    record Folder(String path, String name, boolean isRoot, List<String> photoNames) {
    }

    private record Index(String signature, long at, List<Folder> folders) {
    }

    private final ConcurrentHashMap<String, Index> indexes = new ConcurrentHashMap<>();
    private final Set<String> refreshing = ConcurrentHashMap.newKeySet();
    private final ExecutorService reader = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "photo-search-index");
        thread.setDaemon(true);
        return thread;
    });

    @EventListener(ApplicationReadyEvent.class)
    void warmUp() {
        for (PhotoService.Root root : photos.allAvailableRoots()) {
            refreshLater(root);
        }
    }

    @PreDestroy
    void stop() {
        reader.shutdownNow();
    }

    /** Forgets the names read so far (used when a fresh read is needed straight away). */
    void forgetIndex() {
        indexes.clear();
    }

    private static String signatureOf(PhotoService.Root root) {
        return root.collection().getId() + "|" + root.path();
    }

    private void refreshLater(PhotoService.Root root) {
        String id = root.collection().getId();
        if (!refreshing.add(id)) {
            return;
        }
        try {
            reader.submit(() -> {
                try {
                    indexes.put(id, read(root));
                } catch (RuntimeException ex) {
                    // Tried again on a later search.
                } finally {
                    refreshing.remove(id);
                }
            });
        } catch (RejectedExecutionException ex) {
            refreshing.remove(id);
        }
    }

    private Index read(PhotoService.Root root) {
        List<Folder> out = new ArrayList<>();
        int[] entries = {0};
        walk(root, root.path(), 0, out, entries);
        return new Index(signatureOf(root), System.currentTimeMillis(), out);
    }

    /** Reads one folder and below; returns true when a photo was found in it or beneath it. */
    private boolean walk(PhotoService.Root root, Path dir, int depth, List<Folder> out, int[] entries) {
        if (depth > MAX_DEPTH || entries[0] > MAX_ENTRIES) {
            return false;
        }
        PhotoService.Scan scan;
        try {
            scan = photos.scan(dir);
        } catch (ResponseStatusException ex) {
            return false;
        }
        entries[0] += scan.images().size() + scan.folders().size();

        // Placed before its children so results keep the folder order.
        int slot = out.size();
        out.add(null);
        List<String> names = new ArrayList<>(scan.images().size());
        for (Path image : scan.images()) {
            names.add(image.getFileName().toString());
        }
        boolean found = !names.isEmpty();
        for (Path folder : scan.folders()) {
            found |= walk(root, folder, depth + 1, out, entries);
        }
        if (!names.isEmpty()) {
            labels.importFile(root.collection().getId(), photos.relative(root.path(), dir), dir);
        }
        if (found) {
            out.set(slot, new Folder(photos.relative(root.path(), dir),
                    depth == 0 ? root.collection().getName() : dir.getFileName().toString(),
                    depth == 0, names));
        }
        return found;
    }

    /** The folders of one collection as last read, reading it now if it never was or has moved. */
    List<Folder> folders(PhotoService.Root root) {
        String id = root.collection().getId();
        Index index = indexes.get(id);
        if (index == null || !index.signature.equals(signatureOf(root))) {
            index = read(root);
            indexes.put(id, index);
        } else if (System.currentTimeMillis() - index.at > REFRESH_AFTER_MILLIS) {
            refreshLater(root);
        }
        return index.folders.stream().filter(java.util.Objects::nonNull).toList();
    }

    public PhotoSearchDTO search(String query) {
        String text = query == null ? "" : query.trim();
        if (text.length() < MIN_QUERY) {
            return new PhotoSearchDTO(text, List.of(), List.of(), List.of(), false);
        }
        String needle = text.toLowerCase(Locale.ROOT);
        List<CollectionHit> collectionHits = new ArrayList<>();
        List<AlbumHit> albumHits = new ArrayList<>();
        List<PhotoHit> photoHits = new ArrayList<>();

        for (PhotoService.Root root : photos.availableRoots()) {
            String collectionId = root.collection().getId();
            String collectionName = root.collection().getName();

            List<Folder> folders = folders(root);
            // Albums are also found by the people and tags on them.
            Set<String> labelled = labels.of(collectionId).stream()
                    .filter(label -> label.getLabelKey().contains(needle))
                    .map(label -> label.getAlbumPath())
                    .collect(Collectors.toSet());

            String description = root.collection().getDescription();
            boolean collectionMatches = collectionName.toLowerCase(Locale.ROOT).contains(needle)
                    || (description != null && description.toLowerCase(Locale.ROOT).contains(needle));
            if (collectionHits.size() < MAX_COLLECTIONS && collectionMatches) {
                // The collection list already keeps its counts and covers, so reuse them.
                for (CollectionDTO summary : photos.listCollections()) {
                    if (summary.id().equals(collectionId)) {
                        collectionHits.add(new CollectionHit(summary.id(), summary.name(), summary.albumCount(),
                                summary.photoCount(), summary.covers().isEmpty() ? null : summary.covers().get(0)));
                        break;
                    }
                }
            }

            for (Folder folder : folders) {
                boolean tagged = !folder.photoNames.isEmpty() && labelled.contains(folder.path);
                if (albumHits.size() < MAX_ALBUMS
                        && (tagged || !folder.isRoot && folder.name.toLowerCase(Locale.ROOT).contains(needle))) {
                    // The first photo of the folder, picked from the names already in memory (no disk).
                    CoverDTO cover = folder.photoNames.isEmpty() ? null
                            : new CoverDTO(collectionId, folder.path, PhotoService.encode(folder.photoNames.get(0)));
                    albumHits.add(new AlbumHit(collectionId, collectionName, folder.path, folder.name,
                            folder.photoNames.size(), cover));
                }
                if (photoHits.size() < MAX_PHOTOS) {
                    for (String name : folder.photoNames) {
                        if (photoHits.size() >= MAX_PHOTOS) {
                            break;
                        }
                        if (name.toLowerCase(Locale.ROOT).contains(needle)) {
                            photoHits.add(new PhotoHit(collectionId, collectionName, folder.path, folder.name,
                                    PhotoService.encode(name), name));
                        }
                    }
                }
            }
        }
        return new PhotoSearchDTO(text, collectionHits, albumHits, photoHits, false);
    }
}
