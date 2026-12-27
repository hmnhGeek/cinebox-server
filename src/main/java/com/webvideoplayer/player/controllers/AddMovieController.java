package com.webvideoplayer.player.controllers;

import com.webvideoplayer.player.dto.AssistantDtos.ChatResponse;
import com.webvideoplayer.player.dto.AssistantDtos.ImportPlan;
import com.webvideoplayer.player.services.impl.CollectionService;
import com.webvideoplayer.player.services.impl.MovieImportService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

/**
 * Adds a film file to a movie collection with its details from TMDB, without the assistant
 * and so without an AI key. The safety rules are those of {@link MovieImportService}.
 */
@RestController
@RequestMapping("/api/v1/movies/add")
@RequiredArgsConstructor
public class AddMovieController {

    private static final int MAX_PATH_CHARS = 1000;
    private static final int MAX_TITLE_CHARS = 200;

    private final MovieImportService movieImportService;
    private final CollectionService collectionService;

    public record SearchRequest(String path, String collectionId, String title, Integer year) {
    }

    public record ConfirmRequest(String token, Long tmdbId) {
    }

    /** Step 1: check the file and offer TMDB matches. Nothing is touched on disk. */
    @PostMapping("/search")
    public ImportPlan search(@RequestBody SearchRequest request) {
        String path = request.path() == null ? "" : unquote(request.path().trim());
        if (path.isBlank() || path.length() > MAX_PATH_CHARS) {
            throw badRequest("Choose the video file to add.");
        }
        if (request.title() != null && request.title().length() > MAX_TITLE_CHARS) {
            throw badRequest("That title is too long.");
        }
        var collection = collectionService.getMovieCollections().stream()
                .filter(c -> c.getId().equals(request.collectionId()))
                .findFirst()
                .orElseThrow(() -> badRequest("That movie collection isn't available."));

        ChatResponse response = movieImportService.prepare(
                path, java.util.List.of(collection), null, request.title(), request.year());
        if (response.importPlan() == null) {
            throw badRequest(response.reply());
        }
        return response.importPlan();
    }

    /** Step 2: the user picked a match, so move the file and write its details. */
    @PostMapping("/confirm")
    public Map<String, String> confirm(@RequestBody ConfirmRequest request) {
        if (request.token() == null || request.tmdbId() == null) {
            throw badRequest("Choose a film first.");
        }
        MovieImportService.Outcome outcome = movieImportService.add(request.token(), request.tmdbId());
        if (!outcome.added()) {
            throw badRequest(outcome.message());
        }
        return Map.of("message", outcome.message());
    }

    /** These messages are written for users, so they are passed on. */
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, Object>> handleStatus(ResponseStatusException e) {
        return ResponseEntity.status(e.getStatusCode()).body(Map.of(
                "status", e.getStatusCode().value(),
                "message", e.getReason() == null ? "" : e.getReason()));
    }

    /** Windows' "Copy as path" wraps the path in quotes. */
    private static String unquote(String path) {
        return path.length() > 1 && path.startsWith("\"") && path.endsWith("\"")
                ? path.substring(1, path.length() - 1)
                : path;
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
