package com.webvideoplayer.player.photos;

import com.webvideoplayer.player.photos.PhotoDtos.AlbumStat;
import com.webvideoplayer.player.photos.PhotoDtos.CollectionStat;
import com.webvideoplayer.player.photos.PhotoDtos.PhotoStatsDTO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Totals over the photo collections that can be reached. Counting means walking the folders,
 * so the answer is reused for a minute (and recomputed at once when a collection is added,
 * renamed or removed). Only reads.
 */
@Service
@RequiredArgsConstructor
public class PhotoStatisticsService {

    private static final long KEEP_MILLIS = 60_000;
    private static final int MAX_DEPTH = 12;
    private static final int BIGGEST = 5;

    private final PhotoService photos;

    private record Cached(String signature, long at, PhotoStatsDTO stats) {
    }

    private volatile Cached cached;

    private record Totals(long photos, long bytes) {
        Totals plus(Totals other) {
            return new Totals(photos + other.photos, bytes + other.bytes);
        }
    }

    public PhotoStatsDTO statistics() {
        List<PhotoService.Root> roots = photos.availableRoots();
        StringBuilder signature = new StringBuilder();
        for (PhotoService.Root root : roots) {
            signature.append(root.collection().getId()).append('|')
                    .append(root.collection().getName()).append('|')
                    .append(root.path()).append(';');
        }
        Cached current = cached;
        long now = System.currentTimeMillis();
        if (current != null && current.signature.contentEquals(signature)
                && now - current.at < KEEP_MILLIS) {
            return current.stats;
        }

        List<CollectionStat> perCollection = new ArrayList<>();
        List<AlbumStat> albums = new ArrayList<>();
        long photoTotal = 0;
        long byteTotal = 0;
        int albumTotal = 0;

        for (PhotoService.Root root : roots) {
            PhotoService.Scan top = scanSafely(root.path());
            Totals total = totalsOf(top.images());
            int albumCount = 0;
            for (Path folder : top.folders()) {
                Totals inside = deepTotals(folder, 0);
                if (inside.photos == 0) {
                    continue; // not an album: no photos anywhere inside
                }
                albumCount++;
                total = total.plus(inside);
                albums.add(new AlbumStat(root.collection().getId(), root.collection().getName(),
                        photos.relative(root.path(), folder), folder.getFileName().toString(),
                        inside.photos, inside.bytes));
            }
            perCollection.add(new CollectionStat(root.collection().getId(), root.collection().getName(),
                    albumCount, total.photos, total.bytes));
            photoTotal += total.photos;
            byteTotal += total.bytes;
            albumTotal += albumCount;
        }

        albums.sort(Comparator.comparingLong(AlbumStat::photos).reversed());
        PhotoStatsDTO stats = new PhotoStatsDTO(roots.size(), albumTotal, photoTotal, byteTotal,
                perCollection, albums.subList(0, Math.min(BIGGEST, albums.size())));
        cached = new Cached(signature.toString(), now, stats);
        return stats;
    }

    private Totals deepTotals(Path dir, int depth) {
        if (depth > MAX_DEPTH) {
            return new Totals(0, 0);
        }
        PhotoService.Scan scan = scanSafely(dir);
        Totals total = totalsOf(scan.images());
        for (Path folder : scan.folders()) {
            total = total.plus(deepTotals(folder, depth + 1));
        }
        return total;
    }

    private Totals totalsOf(List<Path> images) {
        long bytes = 0;
        for (Path image : images) {
            bytes += PhotoService.size(image);
        }
        return new Totals(images.size(), bytes);
    }

    private PhotoService.Scan scanSafely(Path dir) {
        try {
            return photos.scan(dir);
        } catch (ResponseStatusException ex) {
            return new PhotoService.Scan(List.of(), List.of()); // unreadable folder: nothing to count
        }
    }
}
