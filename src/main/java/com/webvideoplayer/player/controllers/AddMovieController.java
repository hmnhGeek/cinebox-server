package com.webvideoplayer.player.controllers;

import com.webvideoplayer.player.dto.AssistantDtos.ChatResponse;
import com.webvideoplayer.player.dto.AssistantDtos.ImportPlan;
import com.webvideoplayer.player.metadata.SearchQuery;
import com.webvideoplayer.player.services.impl.CollectionService;
import com.webvideoplayer.player.services.impl.MovieImportService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Adds a film file to a movie collection with its details from a metadata provider, without the assistant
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

    public record SearchRequest(String path, String collectionId, String title, Integer year,
                                String providerId, Filters filters) {
    }

    /** The optional search fields. Lists are typed as comma-separated text. */
    public record Filters(String id, String code, String actors, String director, String studio,
                          String genres, String tags, String country, String language) {
    }

    public record ConfirmRequest(String token, String id) {
    }

    /** Step 1: check the file and offer matches. Nothing is touched on disk. */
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
                path, java.util.List.of(collection), null, request.title(), request.year(),
                request.providerId(), query(request.filters()));
        if (response.importPlan() == null) {
            throw badRequest(response.reply());
        }
        return response.importPlan();
    }

    /** Step 2: the user picked a match, so move the file and write its details. */
    @PostMapping("/confirm")
    public Map<String, String> confirm(@RequestBody ConfirmRequest request) {
        if (request.token() == null || request.id() == null) {
            throw badRequest("Choose a film first.");
        }
        MovieImportService.Outcome outcome = movieImportService.add(request.token(), request.id());
        if (!outcome.added()) {
            throw badRequest(outcome.message());
        }
        return Map.of("message", outcome.message());
    }

    /** The picture of one of the offered matches. */
    @GetMapping("/picture")
    public ResponseEntity<byte[]> picture(@RequestParam String token, @RequestParam String id) {
        byte[] bytes = movieImportService.picture(token, id).orElse(null);
        if (bytes == null || bytes.length == 0) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok()
                .contentType((bytes[0] & 0xFF) == 0x89 ? MediaType.IMAGE_PNG : MediaType.IMAGE_JPEG)
                .header("X-Content-Type-Options", "nosniff")
                .cacheControl(CacheControl.maxAge(Duration.ofMinutes(20)).cachePrivate())
                .body(bytes);
    }

    private static SearchQuery query(Filters f) {
        if (f == null) {
            return null;
        }
        return new SearchQuery(null, null, null, text(f.id()), text(f.code()),
                list(f.actors()), list(f.director()), text(f.studio()), list(f.genres()),
                list(f.tags()), text(f.country()), text(f.language()));
    }

    private static String text(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        if (value.length() > MAX_PATH_CHARS) {
            throw badRequest("One of the search fields is too long.");
        }
        return value.trim();
    }

    private static List<String> list(String value) {
        String text = text(value);
        return text == null ? List.of() : Arrays.stream(text.split(","))
                .map(String::trim)
                .filter(item -> !item.isEmpty())
                .limit(20)
                .toList();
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
