package com.webvideoplayer.player.photos;

import com.webvideoplayer.player.photos.PhotoDtos.AlbumStat;
import com.webvideoplayer.player.photos.PhotoDtos.CollectionStat;
import com.webvideoplayer.player.photos.PhotoDtos.PhotoStatsDTO;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Totals over the photo collections that can be reached. Counting means walking the folders, so it
 * happens in the background, once per collection however many ask. A visit waits {@link #PATIENCE}
 * for it, then is told what is still being counted. Only reads.
 */
@Service
public class PhotoStatisticsService {

    private static final long KEEP_MILLIS = 60_000;
    private static final Duration PATIENCE = Duration.ofSeconds(2);
    private static final int MAX_DEPTH = 12;
    private static final int BIGGEST = 5;

    private final PhotoService photos;

    private record Totals(long photos, long bytes) {
        Totals plus(Totals other) {
            return new Totals(photos + other.photos, bytes + other.bytes);
        }
    }

    private record Album(String path, String name, Totals totals) {
    }

    private record Count(long at, Totals totals, List<Album> albums) {
    }

    private final ConcurrentHashMap<String, Count> counts = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, CompletableFuture<Count>> counting = new ConcurrentHashMap<>();
    private final ExecutorService counter = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "photo-statistics");
        thread.setDaemon(true);
        return thread;
    });

    public PhotoStatisticsService(PhotoService photos) {
        this.photos = photos;
    }

    @PreDestroy
    void shutDown() {
        counter.shutdownNow();
    }

    public PhotoStatsDTO statistics() {
        return statistics(PATIENCE);
    }

    PhotoStatsDTO statistics(Duration patience) {
        List<PhotoService.Root> roots = photos.availableRoots();
        List<CompletableFuture<Count>> firstCounts = new ArrayList<>();
        boolean underWay = false;
        for (PhotoService.Root root : roots) {
            Count known = counts.get(key(root));
            if (known == null) {
                firstCounts.add(startCounting(root));
            } else if (System.currentTimeMillis() - known.at > KEEP_MILLIS) {
                // The last figures are shown while they are counted again.
                startCounting(root);
                underWay = true;
            }
        }
        await(firstCounts, patience);

        List<CollectionStat> perCollection = new ArrayList<>();
        List<AlbumStat> albums = new ArrayList<>();
        Totals all = new Totals(0, 0);
        boolean partial = false;
        for (PhotoService.Root root : roots) {
            Count count = counts.get(key(root));
            if (count == null) {
                partial = true;
                underWay |= counting.containsKey(key(root));
                continue;
            }
            String id = root.collection().getId();
            String name = root.collection().getName();
            for (Album album : count.albums) {
                albums.add(new AlbumStat(id, name, album.path, album.name,
                        album.totals.photos, album.totals.bytes));
            }
            perCollection.add(new CollectionStat(id, name, count.albums.size(),
                    count.totals.photos, count.totals.bytes));
            all = all.plus(count.totals);
        }
        int albumTotal = albums.size();
        albums.sort(Comparator.comparingLong(AlbumStat::photos).reversed());
        return new PhotoStatsDTO(roots.size(), albumTotal, all.photos, all.bytes,
                perCollection, List.copyOf(albums.subList(0, Math.min(BIGGEST, albums.size()))),
                underWay, partial);
    }

    private static String key(PhotoService.Root root) {
        return root.collection().getId() + "|" + root.collection().getName() + "|" + root.path();
    }

    private void await(List<CompletableFuture<Count>> counts, Duration patience) {
        try {
            CompletableFuture.allOf(counts.toArray(CompletableFuture[]::new))
                    .get(patience.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException | ExecutionException ex) {
            // Whatever is ready is shown.
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    /** The count of this collection that is under way, starting one if there is none. */
    private CompletableFuture<Count> startCounting(PhotoService.Root root) {
        String key = key(root);
        CompletableFuture<Count> fresh = new CompletableFuture<>();
        CompletableFuture<Count> running = counting.putIfAbsent(key, fresh);
        if (running != null) {
            return running;
        }
        try {
            counter.submit(() -> {
                try {
                    Count count = count(root);
                    counts.put(key, count);
                    fresh.complete(count);
                } catch (Throwable ex) {
                    fresh.completeExceptionally(ex);
                } finally {
                    counting.remove(key, fresh);
                }
            });
        } catch (RejectedExecutionException ex) {
            counting.remove(key, fresh);
            fresh.completeExceptionally(ex);
        }
        return fresh;
    }

    private Count count(PhotoService.Root root) {
        PhotoService.Scan top = scanSafely(root.path());
        Totals total = totalsOf(top);
        List<Album> albums = new ArrayList<>();
        for (Path folder : top.folders()) {
            Totals inside = deepTotals(folder, 0);
            if (inside.photos == 0) {
                continue; // not an album: no photos anywhere inside
            }
            total = total.plus(inside);
            albums.add(new Album(photos.relative(root.path(), folder),
                    folder.getFileName().toString(), inside));
        }
        return new Count(System.currentTimeMillis(), total, albums);
    }

    private Totals deepTotals(Path dir, int depth) {
        if (depth > MAX_DEPTH) {
            return new Totals(0, 0);
        }
        PhotoService.Scan scan = scanSafely(dir);
        Totals total = totalsOf(scan);
        for (Path folder : scan.folders()) {
            total = total.plus(deepTotals(folder, depth + 1));
        }
        return total;
    }

    private static Totals totalsOf(PhotoService.Scan scan) {
        return new Totals(scan.images().size(), scan.imageBytes());
    }

    private PhotoService.Scan scanSafely(Path dir) {
        try {
            return photos.scan(dir);
        } catch (ResponseStatusException ex) {
            return new PhotoService.Scan(List.of(), List.of()); // unreadable folder: nothing to count
        }
    }
}
