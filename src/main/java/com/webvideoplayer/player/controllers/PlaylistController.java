package com.webvideoplayer.player.controllers;

import com.webvideoplayer.player.dto.PlaylistCoverDTO;
import com.webvideoplayer.player.dto.PlaylistDTO;
import com.webvideoplayer.player.dto.PlaylistNameDTO;
import com.webvideoplayer.player.dto.PlaylistStoryDTO;
import com.webvideoplayer.player.dto.PlaylistSummaryDTO;
import com.webvideoplayer.player.services.impl.PlaylistService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/playlists")
@RequiredArgsConstructor
public class PlaylistController {

    private final PlaylistService playlistService;

    @GetMapping
    public List<PlaylistSummaryDTO> list() {
        return playlistService.list();
    }

    @PostMapping
    public PlaylistSummaryDTO create(@RequestBody PlaylistNameDTO body) {
        return playlistService.create(body.name(), body.description());
    }

    @GetMapping("/{playlistId}")
    public PlaylistDTO get(@PathVariable String playlistId) {
        return playlistService.get(playlistId);
    }

    @PutMapping("/{playlistId}")
    public PlaylistSummaryDTO update(@PathVariable String playlistId,
                                     @RequestBody PlaylistNameDTO body) {
        return playlistService.update(playlistId, body.name(), body.description());
    }

    @PutMapping("/{playlistId}/story")
    public ResponseEntity<Void> story(@PathVariable String playlistId,
                                      @RequestBody PlaylistStoryDTO body) {
        playlistService.saveStory(playlistId, body.title(), body.tagline(), body.story(), body.mood());
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/{playlistId}/cover")
    public ResponseEntity<Void> cover(@PathVariable String playlistId,
                                      @RequestBody PlaylistCoverDTO body) {
        playlistService.setCover(playlistId, body.picks());
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/{playlistId}/star")
    public ResponseEntity<Void> star(@PathVariable String playlistId) {
        playlistService.setStar(playlistId, true);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/{playlistId}/star")
    public ResponseEntity<Void> unstar(@PathVariable String playlistId) {
        playlistService.setStar(playlistId, false);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/{playlistId}")
    public ResponseEntity<Void> delete(@PathVariable String playlistId) {
        playlistService.delete(playlistId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/media-items/{mediaItemId}")
    public List<String> holding(@PathVariable String mediaItemId) {
        return playlistService.holding(mediaItemId);
    }

    @PutMapping("/{playlistId}/media-items/{mediaItemId}")
    public ResponseEntity<Void> add(@PathVariable String playlistId,
                                    @PathVariable String mediaItemId) {
        playlistService.add(playlistId, mediaItemId);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/{playlistId}/media-items/{mediaItemId}")
    public ResponseEntity<Void> remove(@PathVariable String playlistId,
                                       @PathVariable String mediaItemId) {
        playlistService.remove(playlistId, mediaItemId);
        return ResponseEntity.noContent().build();
    }
}
