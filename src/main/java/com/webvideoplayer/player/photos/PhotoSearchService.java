package com.webvideoplayer.player.photos;

import com.webvideoplayer.player.photos.PhotoDtos.AlbumListDTO;
import org.springframework.http.HttpStatus;
import java.util.Map;
import java.util.HashMap;
import java.util.Comparator;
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
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;

/**
 * Finds photo collections, albums and photos by name (collection name or description, folder name, file name),
 * and albums by the people and tags on them.
 * Only reads, and only looks at names, never inside a photo.
 *
 * <p>Walking a big photo library on every keystroke would be slow, so the names are kept in
 * memory: they are read once when the app starts and again in the background whenever they are
 * more than {@link #REFRESH_AFTER_MILLIS} old, and a search is a quick match over that list.
 *
 * <p>A collection is only ever being read once, however many searches ask for it. A search on
 * screen waits for that just {@link #PATIENCE} long, then answers with what has been read so far
 * and says it is still reading.
 */
@Service
@RequiredArgsConstructor
public class PhotoSearchService {

    static final int MIN_QUERY = 2;
    static final long REFRESH_AFTER_MILLIS = 30_000;
    static final Duration PATIENCE = Duration.ofSeconds(2);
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

    /** A read under way: the folders found so far, and the finished list once there is one. */
    private record Reading(Queue<Folder> soFar, CompletableFuture<Index> done) {
    }

    /** What one search gets to look at. */
    private record Known(List<Folder> folders, boolean stillReading) {
    }

    private final ConcurrentHashMap<String, Index> indexes = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Reading> readings = new ConcurrentHashMap<>();
    // Two, so that one very large collection does not hold up all the others.
    private final ExecutorService reader = Executors.newFixedThreadPool(2, runnable -> {
        Thread thread = new Thread(runnable, "photo-search-index");
        thread.setDaemon(true);
        return thread;
    });

    @EventListener(ApplicationReadyEvent.class)
    void warmUp() {
        for (PhotoService.Root root : photos.allAvailableRoots()) {
            startReading(root);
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

    /** The read of this collection that is under way, starting one if there is none. */
    private Reading startReading(PhotoService.Root root) {
        String key = signatureOf(root);
        Reading fresh = new Reading(new ConcurrentLinkedQueue<>(), new CompletableFuture<>());
        Reading running = readings.putIfAbsent(key, fresh);
        if (running != null) {
            return running;
        }
        try {
            reader.submit(() -> {
                try {
                    Index index = read(root, fresh.soFar);
                    indexes.put(root.collection().getId(), index);
                    fresh.done.complete(index);
                } catch (Throwable ex) {
                    // Tried again on a later search.
                    fresh.done.completeExceptionally(ex);
                } finally {
                    readings.remove(key, fresh);
                }
            });
        } catch (RejectedExecutionException ex) {
            readings.remove(key, fresh);
            fresh.done.completeExceptionally(ex);
        }
        return fresh;
    }

    /**
     * The folders of a collection. An older list is used at once and read again behind it.
     *
     * @param deadline when to stop waiting for a first read, by {@link System#nanoTime}; null to wait for all of it
     */
    private Known known(PhotoService.Root root, Long deadline) {
        Index index = indexes.get(root.collection().getId());
        if (index != null && index.signature.equals(signatureOf(root))) {
            if (System.currentTimeMillis() - index.at > REFRESH_AFTER_MILLIS) {
                startReading(root);
            }
            return new Known(index.folders, false);
        }
        Reading reading = startReading(root);
        try {
            Index read = deadline == null
                    ? reading.done.get()
                    : reading.done.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
            return new Known(read.folders, false);
        } catch (TimeoutException ex) {
            return new Known(List.copyOf(reading.soFar), true);
        } catch (ExecutionException ex) {
            return new Known(List.of(), false);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return new Known(List.of(), false);
        }
    }

    private Index read(PhotoService.Root root, Queue<Folder> soFar) {
        List<Folder> out = new ArrayList<>();
        int[] entries = {0};
        walk(root, root.path(), 0, out, entries, soFar);
        return new Index(signatureOf(root), System.currentTimeMillis(),
                out.stream().filter(Objects::nonNull).toList());
    }

    /** Reads one folder and below; returns true when a photo was found in it or beneath it. */
    private boolean walk(PhotoService.Root root, Path dir, int depth, List<Folder> out, int[] entries,
            Queue<Folder> soFar) {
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
            found |= walk(root, folder, depth + 1, out, entries, soFar);
        }
        if (!names.isEmpty()) {
            labels.importFile(root.collection().getId(), photos.relative(root.path(), dir), dir);
        }
        if (found) {
            Folder folder = new Folder(photos.relative(root.path(), dir),
                    depth == 0 ? root.collection().getName() : dir.getFileName().toString(),
                    depth == 0, names);
            out.set(slot, folder);
            soFar.add(folder);
        }
        return found;
    }

    /** All the folders of one collection, waiting for them to be read if they never were or have moved. */
    List<Folder> folders(PhotoService.Root root) {
        return known(root, null).folders;
    }

    /**
     * Every album of a collection the viewer may browse, for choosing one by name. The count
     * takes in the folders below, as an album brings them with it.
     */
    public AlbumListDTO albums(String collectionId) {
        PhotoService.Root root = photos.availableRoots().stream()
                .filter(candidate -> candidate.collection().getId().equals(collectionId))
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Not found"));
        Known known = known(root, System.nanoTime() + PATIENCE.toNanos());
        Map<String, Integer> totals = new HashMap<>();
        Map<String, CoverDTO> covers = new HashMap<>();
        // Parents come before their folders, so an album's own photo wins over one below it.
        for (Folder folder : known.folders) {
            CoverDTO cover = folder.photoNames.isEmpty() ? null
                    : new CoverDTO(collectionId, folder.path, PhotoService.encode(folder.photoNames.get(0)));
            for (String path = folder.path; !path.isEmpty(); path = parentOf(path)) {
                totals.merge(path, folder.photoNames.size(), Integer::sum);
                if (cover != null) {
                    covers.putIfAbsent(path, cover);
                }
            }
        }
        String collectionName = root.collection().getName();
        List<AlbumHit> albums = known.folders.stream()
                .filter(folder -> !folder.isRoot)
                .map(folder -> new AlbumHit(collectionId, collectionName, folder.path, folder.name,
                        totals.getOrDefault(folder.path, 0), covers.get(folder.path)))
                .sorted(Comparator.comparing(AlbumHit::path, String.CASE_INSENSITIVE_ORDER))
                .toList();
        return new AlbumListDTO(albums, known.stillReading);
    }

    private static String parentOf(String path) {
        return path.substring(0, Math.max(0, path.lastIndexOf('/')));
    }

    /** Looks through everything, however long reading it takes. */
    public PhotoSearchDTO search(String query) {
        return find(query, null);
    }

    /** For a search on screen: answers soon, with {@code reading} set when there is more to come. */
    public PhotoSearchDTO searchSoon(String query) {
        return find(query, PATIENCE);
    }

    private PhotoSearchDTO find(String query, Duration patience) {
        String text = query == null ? "" : query.trim();
        if (text.length() < MIN_QUERY) {
            return new PhotoSearchDTO(text, List.of(), List.of(), List.of(), false, false);
        }
        String needle = text.toLowerCase(Locale.ROOT);
        List<CollectionHit> collectionHits = new ArrayList<>();
        List<AlbumHit> albumHits = new ArrayList<>();
        List<PhotoHit> photoHits = new ArrayList<>();

        List<PhotoService.Root> roots = photos.availableRoots();
        // All are started before any is waited for, and they share the one wait.
        for (PhotoService.Root root : roots) {
            if (!indexes.containsKey(root.collection().getId())) {
                startReading(root);
            }
        }
        Long deadline = patience == null ? null : System.nanoTime() + patience.toNanos();
        boolean stillReading = false;

        for (PhotoService.Root root : roots) {
            String collectionId = root.collection().getId();
            String collectionName = root.collection().getName();

            Known known = known(root, deadline);
            List<Folder> folders = known.folders;
            stillReading |= known.stillReading;
            // Albums are also found by the people and tags on them.
            Set<String> labelled = labels.of(collectionId).stream()
                    .filter(label -> label.getLabelKey().contains(needle))
                    .map(label -> label.getAlbumPath())
                    .collect(Collectors.toSet());

            String description = root.collection().getDescription();
            boolean collectionMatches = collectionName.toLowerCase(Locale.ROOT).contains(needle)
                    || (description != null && description.toLowerCase(Locale.ROOT).contains(needle));
            if (collectionHits.size() < MAX_COLLECTIONS && collectionMatches) {
                collectionHits.add(collectionHit(root, folders));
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
        return new PhotoSearchDTO(text, collectionHits, albumHits, photoHits, false, stillReading);
    }

    /** The counts the collection list already keeps; never counted here, as that reads the disk. */
    private CollectionHit collectionHit(PhotoService.Root root, List<Folder> folders) {
        String id = root.collection().getId();
        CollectionDTO summary = photos.countedSummary(id).orElse(null);
        if (summary != null) {
            return new CollectionHit(id, summary.name(), summary.albumCount(), summary.photoCount(),
                    summary.covers().isEmpty() ? null : summary.covers().get(0));
        }
        int albums = (int) folders.stream().filter(f -> !f.isRoot).count();
        int count = folders.stream().mapToInt(f -> f.photoNames.size()).sum();
        CoverDTO cover = folders.stream().filter(f -> !f.photoNames.isEmpty()).findFirst()
                .map(f -> new CoverDTO(id, f.path, PhotoService.encode(f.photoNames.get(0))))
                .orElse(null);
        return new CollectionHit(id, root.collection().getName(), albums, count, cover);
    }
}
