package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.entities.DiaryEntry;
import com.webvideoplayer.player.entities.MediaItem;
import com.webvideoplayer.player.entities.MediaMetadata;
import com.webvideoplayer.player.entities.WatchProgress;
import com.webvideoplayer.player.entities.WishlistEntry;
import com.webvideoplayer.player.repositories.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;

/**
 * Ties wishlist entries to library films, and keeps what their owner thought of a film before
 * the library forgets it. Database rows only.
 */
@Component
@RequiredArgsConstructor
public class WishlistMemory {

    private final WishlistEntryRepository entries;
    private final MediaMetadataRepository metadata;
    private final MediaRatingRepository ratings;
    private final DiaryEntryRepository diary;
    private final WatchProgressRepository progress;

    /** Call before a library film's rows are removed. */
    public void beforeRemoval(MediaItem item) {
        if (!item.getCollection().kind().hasFilmFeatures()) {
            return;
        }
        for (WishlistEntry entry : entries.findByLibraryItemIdOrGotAtIsNull(item.getId())) {
            boolean linked = item.getId().equals(entry.getLibraryItemId());
            if (!linked && (item.getId().equals(entry.getDismissedItemId()) || !sameFilm(entry, item))) {
                continue;
            }
            boolean seen = remember(entry, item);
            // A film never matched and never watched stays wanted.
            if (linked || seen) {
                link(entry, item.getId());
                entries.save(entry);
            }
        }
    }

    public void link(WishlistEntry entry, String mediaItemId) {
        entry.setLibraryItemId(mediaItemId);
        if (entry.getGotAt() == null) {
            entry.setGotAt(Instant.now());
        }
    }

    /** Copies the owner's rating and last viewing onto the entry; true when there was either. */
    public boolean remember(WishlistEntry entry, MediaItem item) {
        String owner = entry.getOwnerId();
        Integer stars = ratings.findByOwnerIdAndMediaItem_Id(owner, item.getId())
                .map(rating -> rating.getHalfStars())
                .orElse(null);
        String watched = diary.findByOwnerIdAndMediaItem_IdOrderByWatchedOnDescCreatedAtDesc(owner, item.getId())
                .stream()
                .map(DiaryEntry::getWatchedOn)
                .findFirst()
                .orElseGet(() -> progress.findByOwnerIdAndMediaItem_Id(owner, item.getId())
                        .filter(WatchProgress::isCompleted)
                        .map(p -> p.getLastPlayedAt().atZone(ZoneId.systemDefault()).toLocalDate().toString())
                        .orElse(null));
        if (stars != null) {
            entry.setHalfStars(stars);
        }
        if (watched != null) {
            entry.setWatchedOn(watched);
        }
        return stars != null || watched != null;
    }

    /** Same title, ignoring case and punctuation, and years no more than one apart when both are known. */
    public boolean sameFilm(WishlistEntry entry, MediaItem item) {
        String wanted = plain(entry.getTitle());
        if (wanted.isEmpty() || !wanted.equals(plain(item.getTitle()))) {
            return false;
        }
        Integer year = entry.getYear() == null ? null : metadata.findByMediaItem_Id(item.getId())
                .map(MediaMetadata::getYear)
                .orElse(null);
        return year == null || Math.abs(year - entry.getYear()) <= 1;
    }

    static String plain(String title) {
        return title == null ? "" : title.toLowerCase(Locale.ROOT)
                .replaceAll("\\(\\d{4}\\)", "")
                .replaceAll("[^\\p{L}\\p{N}]+", "");
    }
}
