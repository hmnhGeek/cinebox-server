package com.webvideoplayer.player.controllers;

import com.webvideoplayer.player.photos.PhotoFavoriteService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** Favourite albums and photos. Leave {@code imageId} out to mean the album itself. */
@RestController
@RequestMapping("/api/v1/photos/favorites")
@RequiredArgsConstructor
public class PhotoFavoriteController {

    private final PhotoFavoriteService favorites;

    @GetMapping
    public PhotoFavoriteService.Listing list() {
        return favorites.list();
    }

    @GetMapping("/keys")
    public List<PhotoFavoriteService.Key> keys() {
        return favorites.keys();
    }

    @PutMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void add(@RequestParam String collectionId,
            @RequestParam(defaultValue = "") String path,
            @RequestParam(required = false) String imageId) {
        favorites.add(collectionId, path, imageId);
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@RequestParam String collectionId,
            @RequestParam(defaultValue = "") String path,
            @RequestParam(required = false) String imageId) {
        favorites.remove(collectionId, path, imageId);
    }
}
