package com.webvideoplayer.player.controllers;

import com.webvideoplayer.player.photos.LinkedAlbumService;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/media-items/{mediaItemId}/albums")
@RequiredArgsConstructor
public class LinkedAlbumController {

    /** {@code path} is the folder inside the photo collection; empty for the collection itself. */
    public record LinkRequest(String collectionId, String path) {
    }

    private final LinkedAlbumService albums;

    @GetMapping
    @Operation(summary = "List the photo albums linked to a movie")
    public List<LinkedAlbumService.Album> list(@PathVariable String mediaItemId) {
        return albums.albums(mediaItemId);
    }

    @PutMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Link a photo album to a movie", description = "Nothing on disk is copied or changed.")
    public void link(@PathVariable String mediaItemId, @RequestBody LinkRequest request) {
        albums.link(mediaItemId, request.collectionId(), request.path());
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Unlink a photo album from a movie", description = "The album and its photos stay.")
    public void unlink(@PathVariable String mediaItemId,
                       @RequestParam String collectionId,
                       @RequestParam(defaultValue = "") String path) {
        albums.unlink(mediaItemId, collectionId, path);
    }
}
