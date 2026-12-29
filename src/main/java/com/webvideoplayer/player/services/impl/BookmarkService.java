package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.auth.CurrentUser;
import com.webvideoplayer.player.entities.MediaBookmark;
import com.webvideoplayer.player.entities.MediaItem;
import com.webvideoplayer.player.repositories.MediaBookmarkRepository;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/** Each person's saved moments. Only database rows; no file is touched. */
@Service
@RequiredArgsConstructor
@Transactional
public class BookmarkService {

    private static final int MAX_NOTE_CHARS = 100;
    private static final int MAX_PER_VIDEO = 40;
    private static final long MAX_SECONDS = 1_000_000;

    private final MediaBookmarkRepository bookmarks;
    private final MediaItemRepository mediaItems;
    private final CollectionService collectionService;
    private final CurrentUser currentUser;

    public record Bookmark(String id, long positionSeconds, String note) {
    }

    @Transactional(readOnly = true)
    public List<Bookmark> list(String mediaItemId) {
        return bookmarks.findByOwnerIdAndMediaItem_IdOrderByPositionSecondsAsc(currentUser.id(), mediaItemId)
                .stream()
                .map(BookmarkService::toBookmark)
                .toList();
    }

    public record Moment(String bookmarkId, String mediaItemId, long positionSeconds) {
    }

    /** Where one of this person's bookmarks points, if it is within reach now. */
    @Transactional(readOnly = true)
    public Moment moment(String bookmarkId) {
        MediaBookmark bookmark = require(bookmarkId);
        return new Moment(bookmark.getId(), bookmark.getMediaItem().getId(), bookmark.getPositionSeconds());
    }

    public Bookmark add(String mediaItemId, Long positionSeconds, String note) {
        if (positionSeconds == null || positionSeconds < 0 || positionSeconds > MAX_SECONDS) {
            throw badRequest("Choose a moment in the video.");
        }
        MediaItem item = mediaItems.findById(mediaItemId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Media item not found."));
        if (bookmarks.countByOwnerIdAndMediaItem_Id(currentUser.id(), mediaItemId) >= MAX_PER_VIDEO) {
            throw badRequest("A video can have up to " + MAX_PER_VIDEO + " bookmarks.");
        }
        MediaBookmark bookmark = new MediaBookmark();
        bookmark.setOwnerId(currentUser.id());
        bookmark.setMediaItem(item);
        bookmark.setPositionSeconds(positionSeconds);
        bookmark.setNote(clean(note));
        return toBookmark(bookmarks.save(bookmark));
    }

    public Bookmark rename(String bookmarkId, String note) {
        MediaBookmark bookmark = require(bookmarkId);
        bookmark.setNote(clean(note));
        return toBookmark(bookmarks.save(bookmark));
    }

    public void delete(String bookmarkId) {
        bookmarks.delete(require(bookmarkId));
    }

    /* Someone else's, or one in a collection now out of reach, is "not found". */
    private MediaBookmark require(String bookmarkId) {
        return bookmarks.findByIdAndOwnerId(bookmarkId, currentUser.id())
                .filter(bookmark -> collectionService.getAvailableCollectionIds()
                        .contains(bookmark.getMediaItem().getCollection().getId()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Bookmark not found."));
    }

    private static String clean(String note) {
        String text = note == null ? "" : note.strip();
        if (text.length() > MAX_NOTE_CHARS) {
            throw badRequest("A note can be up to " + MAX_NOTE_CHARS + " characters.");
        }
        return text.isEmpty() ? null : text;
    }

    private static Bookmark toBookmark(MediaBookmark bookmark) {
        return new Bookmark(bookmark.getId(), bookmark.getPositionSeconds(), bookmark.getNote());
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
