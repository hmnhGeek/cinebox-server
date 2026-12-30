package com.webvideoplayer.player.controllers;

import com.webvideoplayer.player.services.impl.SubtitlePreferenceService;
import com.webvideoplayer.player.services.impl.SubtitlePreferenceService.Preferences;
import com.webvideoplayer.player.services.impl.SubtitleService;
import com.webvideoplayer.player.services.impl.SubtitleService.Track;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/** A video's subtitle files, and how the signed-in person likes subtitles shown. */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class SubtitleController {

    private static final MediaType WEB_VTT = new MediaType("text", "vtt", StandardCharsets.UTF_8);

    private final SubtitleService subtitles;
    private final SubtitlePreferenceService preferences;

    @GetMapping("/media-items/{mediaItemId}/subtitles")
    public List<Track> tracks(@PathVariable String mediaItemId) {
        return subtitles.tracks(mediaItemId);
    }

    @GetMapping("/media-items/{mediaItemId}/subtitles/{trackId}")
    public ResponseEntity<byte[]> track(@PathVariable String mediaItemId, @PathVariable String trackId) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .contentType(WEB_VTT)
                .body(subtitles.webVtt(mediaItemId, trackId));
    }

    /** Saves an uploaded subtitle beside the video. */
    @PostMapping(value = "/media-items/{mediaItemId}/subtitles", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Track add(@PathVariable String mediaItemId,
                     @RequestParam("file") MultipartFile file,
                     @RequestParam(value = "language", required = false) String language) throws IOException {
        return subtitles.add(mediaItemId, file.getOriginalFilename(), file.getBytes(),
                language == null || language.isBlank() ? null : language);
    }

    /* The messages are written for the person adding the file. */
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, Object>> refused(ResponseStatusException e) {
        return ResponseEntity.status(e.getStatusCode())
                .body(Map.of("message", e.getReason() == null ? "" : e.getReason()));
    }

    @GetMapping("/playback/subtitle-preferences")
    public Preferences preferences() {
        return preferences.get();
    }

    @PutMapping("/playback/subtitle-preferences")
    public Preferences save(@RequestBody Preferences wanted) {
        return preferences.save(wanted);
    }
}
