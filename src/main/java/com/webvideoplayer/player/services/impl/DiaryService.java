package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.auth.CurrentUser;
import com.webvideoplayer.player.dto.DiaryDtos.DiaryLine;
import com.webvideoplayer.player.dto.DiaryDtos.Entry;
import com.webvideoplayer.player.dto.DiaryDtos.EntryRequest;
import com.webvideoplayer.player.dto.DiaryDtos.FilmDiary;
import com.webvideoplayer.player.dto.DiaryDtos.Year;
import com.webvideoplayer.player.entities.DiaryEntry;
import com.webvideoplayer.player.entities.MediaItem;
import com.webvideoplayer.player.entities.MediaRating;
import com.webvideoplayer.player.repositories.DiaryEntryRepository;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import com.webvideoplayer.player.repositories.MediaRatingRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Each person's ratings and watch diary, for films only. Only database rows are stored; no
 * media file, folder or NFO file is touched. Entries for a collection that is unavailable are
 * left out but kept.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class DiaryService {

    private static final int MAX_NOTE_CHARS = 500;
    private static final String POSTER_URL = "/api/v1/collections/poster?mediaItemId=";

    private final DiaryEntryRepository entries;
    private final MediaRatingRepository ratings;
    private final MediaItemRepository mediaItems;
    private final CollectionService collectionService;
    private final CurrentUser currentUser;

    @Transactional(readOnly = true)
    public Page<DiaryLine> list(String year, Pageable pageable) {
        if (!year.isEmpty() && !year.matches("\\d{4}")) {
            throw badRequest("Choose a year.");
        }
        List<String> available = collectionService.getAvailableCollectionIds();
        if (available.isEmpty()) {
            return Page.empty(pageable);
        }

        Page<DiaryEntry> page = entries
                .findByOwnerIdAndMediaItem_Collection_IdInAndWatchedOnStartingWithOrderByWatchedOnDescCreatedAtDesc(
                        currentUser.id(), available, year, pageable);

        Map<String, Integer> stars = ratings.findByOwnerIdAndMediaItem_IdIn(currentUser.id(),
                        page.getContent().stream().map(e -> e.getMediaItem().getId()).distinct().toList())
                .stream()
                .collect(Collectors.toMap(r -> r.getMediaItem().getId(), MediaRating::getHalfStars));

        return page.map(entry -> {
            MediaItem item = entry.getMediaItem();
            return new DiaryLine(entry.getId(), entry.getWatchedOn(), entry.getNote(), item.getId(),
                    item.getCollection().getId(), item.getTitle(), POSTER_URL + item.getId(),
                    stars.get(item.getId()));
        });
    }

    /** The years the viewer has entries in, for jumping to one. */
    @Transactional(readOnly = true)
    public List<Year> years() {
        List<String> available = collectionService.getAvailableCollectionIds();
        return available.isEmpty()
                ? List.of()
                : entries.countByYear(currentUser.id(), available).stream()
                .map(row -> new Year((String) row[0], (Long) row[1]))
                .toList();
    }

    @Transactional(readOnly = true)
    public FilmDiary film(String mediaItemId) {
        String owner = currentUser.id();
        return new FilmDiary(
                ratings.findByOwnerIdAndMediaItem_Id(owner, mediaItemId)
                        .map(MediaRating::getHalfStars)
                        .orElse(null),
                entries.findByOwnerIdAndMediaItem_IdOrderByWatchedOnDescCreatedAtDesc(owner, mediaItemId)
                        .stream()
                        .map(DiaryService::toEntry)
                        .toList());
    }

    public FilmDiary rate(String mediaItemId, Integer halfStars) {
        if (halfStars == null || halfStars < 1 || halfStars > 10) {
            throw badRequest("A rating is from half a star to five stars.");
        }
        MediaItem item = requireFilm(mediaItemId);
        MediaRating rating = ratings.findByOwnerIdAndMediaItem_Id(currentUser.id(), mediaItemId)
                .orElseGet(() -> {
                    MediaRating created = new MediaRating();
                    created.setOwnerId(currentUser.id());
                    created.setMediaItem(item);
                    return created;
                });
        rating.setHalfStars(halfStars);
        ratings.save(rating);
        return film(mediaItemId);
    }

    public FilmDiary clearRating(String mediaItemId) {
        ratings.findByOwnerIdAndMediaItem_Id(currentUser.id(), mediaItemId).ifPresent(ratings::delete);
        return film(mediaItemId);
    }

    public Entry add(String mediaItemId, EntryRequest request) {
        DiaryEntry entry = new DiaryEntry();
        entry.setOwnerId(currentUser.id());
        entry.setMediaItem(requireFilm(mediaItemId));
        apply(entry, request);
        return toEntry(entries.save(entry));
    }

    public Entry update(String entryId, EntryRequest request) {
        DiaryEntry entry = requireEntry(entryId);
        apply(entry, request);
        return toEntry(entries.save(entry));
    }

    public void delete(String entryId) {
        entries.delete(requireEntry(entryId));
    }

    /**
     * Called when playback reaches the end of a film. At most one entry a day, so replaying the
     * ending adds nothing.
     */
    public void recordFinished(String ownerId, MediaItem item) {
        if (!item.getCollection().kind().hasFolderPerMovie()) {
            return;
        }
        String today = LocalDate.now().toString();
        if (!entries.existsByOwnerIdAndMediaItem_IdAndWatchedOn(ownerId, item.getId(), today)) {
            DiaryEntry entry = new DiaryEntry();
            entry.setOwnerId(ownerId);
            entry.setMediaItem(item);
            entry.setWatchedOn(today);
            entries.save(entry);
        }
    }

    private void apply(DiaryEntry entry, EntryRequest request) {
        LocalDate day;
        try {
            day = LocalDate.parse(request.watchedOn() == null ? "" : request.watchedOn());
        } catch (DateTimeParseException e) {
            throw badRequest("Choose the day you watched it.");
        }
        if (day.getYear() < 1900 || day.isAfter(LocalDate.now().plusDays(1))) {
            throw badRequest("Choose a day up to today.");
        }
        String note = request.note() == null ? "" : request.note().strip();
        if (note.length() > MAX_NOTE_CHARS) {
            throw badRequest("A note can be up to " + MAX_NOTE_CHARS + " characters.");
        }
        entry.setWatchedOn(day.toString());
        entry.setNote(note.isEmpty() ? null : note);
    }

    /** Someone else's entry, or one in a collection now out of reach, is "not found". */
    private DiaryEntry requireEntry(String entryId) {
        return entries.findByIdAndOwnerId(entryId, currentUser.id())
                .filter(entry -> collectionService.getAvailableCollectionIds()
                        .contains(entry.getMediaItem().getCollection().getId()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Diary entry not found."));
    }

    private MediaItem requireFilm(String mediaItemId) {
        MediaItem item = mediaItems.findById(mediaItemId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Media item not found."));
        if (!item.getCollection().kind().hasFolderPerMovie()) {
            throw badRequest("Only films can be rated or added to the diary.");
        }
        return item;
    }

    private static Entry toEntry(DiaryEntry entry) {
        return new Entry(entry.getId(), entry.getWatchedOn(), entry.getNote());
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
