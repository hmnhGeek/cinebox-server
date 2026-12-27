package com.webvideoplayer.player.controllers;

import com.webvideoplayer.player.services.impl.BookmarkService;
import com.webvideoplayer.player.services.impl.BookmarkService.Bookmark;
import com.webvideoplayer.player.services.impl.ChapterService;
import com.webvideoplayer.player.services.impl.FFprobeService.Chapter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** A video's chapters, and the signed-in person's bookmarks in it. */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class SceneController {

    private final ChapterService chapterService;
    private final BookmarkService bookmarkService;

    public record BookmarkRequest(Long positionSeconds, String note) {
    }

    @GetMapping("/media-items/{mediaItemId}/chapters")
    public List<Chapter> chapters(@PathVariable String mediaItemId) {
        return chapterService.chapters(mediaItemId);
    }

    @GetMapping("/media-items/{mediaItemId}/bookmarks")
    public List<Bookmark> bookmarks(@PathVariable String mediaItemId) {
        return bookmarkService.list(mediaItemId);
    }

    @PostMapping("/media-items/{mediaItemId}/bookmarks")
    public Bookmark add(@PathVariable String mediaItemId, @RequestBody BookmarkRequest request) {
        return bookmarkService.add(mediaItemId, request.positionSeconds(), request.note());
    }

    @PutMapping("/bookmarks/{bookmarkId}")
    public Bookmark rename(@PathVariable String bookmarkId, @RequestBody BookmarkRequest request) {
        return bookmarkService.rename(bookmarkId, request.note());
    }

    @DeleteMapping("/bookmarks/{bookmarkId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable String bookmarkId) {
        bookmarkService.delete(bookmarkId);
    }
}
