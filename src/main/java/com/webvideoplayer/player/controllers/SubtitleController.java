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

import java.nio.charset.StandardCharsets;
import java.util.List;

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

    @GetMapping("/playback/subtitle-preferences")
    public Preferences preferences() {
        return preferences.get();
    }

    @PutMapping("/playback/subtitle-preferences")
    public Preferences save(@RequestBody Preferences wanted) {
        return preferences.save(wanted);
    }
}
