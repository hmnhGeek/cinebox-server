package com.webvideoplayer.player.controllers;

import com.webvideoplayer.player.dto.DiaryDtos.DiaryLine;
import com.webvideoplayer.player.dto.DiaryDtos.Entry;
import com.webvideoplayer.player.dto.DiaryDtos.EntryRequest;
import com.webvideoplayer.player.dto.DiaryDtos.FilmDiary;
import com.webvideoplayer.player.dto.DiaryDtos.RatingRequest;
import com.webvideoplayer.player.dto.DiaryDtos.Year;
import com.webvideoplayer.player.services.impl.DiaryService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** The signed-in person's ratings and watch diary. */
@RestController
@RequestMapping("/api/v1/diary")
@RequiredArgsConstructor
public class DiaryController {

    private static final int MAX_PAGE_SIZE = 100;

    private final DiaryService diary;

    @GetMapping
    public Page<DiaryLine> list(@RequestParam(defaultValue = "0") int page,
                                @RequestParam(defaultValue = "50") int size,
                                @RequestParam(defaultValue = "") String year) {
        return diary.list(year, PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), MAX_PAGE_SIZE)));
    }

    @GetMapping("/years")
    public List<Year> years() {
        return diary.years();
    }

    @GetMapping("/media-items/{mediaItemId}")
    public FilmDiary film(@PathVariable String mediaItemId) {
        return diary.film(mediaItemId);
    }

    @PutMapping("/media-items/{mediaItemId}/rating")
    public FilmDiary rate(@PathVariable String mediaItemId, @RequestBody RatingRequest request) {
        return diary.rate(mediaItemId, request.halfStars());
    }

    @DeleteMapping("/media-items/{mediaItemId}/rating")
    public FilmDiary clearRating(@PathVariable String mediaItemId) {
        return diary.clearRating(mediaItemId);
    }

    @PostMapping("/media-items/{mediaItemId}/entries")
    public Entry add(@PathVariable String mediaItemId, @RequestBody EntryRequest request) {
        return diary.add(mediaItemId, request);
    }

    @PutMapping("/entries/{entryId}")
    public Entry update(@PathVariable String entryId, @RequestBody EntryRequest request) {
        return diary.update(entryId, request);
    }

    @DeleteMapping("/entries/{entryId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable String entryId) {
        diary.delete(entryId);
    }
}
