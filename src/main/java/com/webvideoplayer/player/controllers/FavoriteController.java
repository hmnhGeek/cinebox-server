package com.webvideoplayer.player.controllers;

import com.webvideoplayer.player.dto.FavoriteCollectionDTO;
import com.webvideoplayer.player.dto.FavoriteDTO;
import com.webvideoplayer.player.dto.FavoriteStatusDTO;
import com.webvideoplayer.player.services.impl.FavoriteService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/favorites")
@RequiredArgsConstructor
public class FavoriteController {

    private static final int MAX_PAGE_SIZE = 200;

    private final FavoriteService favoriteService;

    /** Favourites of the current owner, newest first. */
    @GetMapping
    public ResponseEntity<Page<FavoriteDTO>> list(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "60") int size,
            @RequestParam(required = false) String collectionId,
            @RequestParam(required = false) String type
    ) {
        return ResponseEntity.ok(favoriteService.list(
                PageRequest.of(
                        Math.max(page, 0),
                        Math.min(Math.max(size, 1), MAX_PAGE_SIZE)
                ),
                collectionId,
                type
        ));
    }

    /** Collections that hold favourites, for the filter. */
    @GetMapping("/collections")
    public ResponseEntity<List<FavoriteCollectionDTO>> collections() {
        return ResponseEntity.ok(favoriteService.collections());
    }

    /** Ids of every favourite, for showing hearts on cards. */
    @GetMapping("/ids")
    public ResponseEntity<List<String>> ids() {
        return ResponseEntity.ok(favoriteService.listIds());
    }

    @GetMapping("/media-items/{mediaItemId}")
    public ResponseEntity<FavoriteStatusDTO> status(
            @PathVariable String mediaItemId
    ) {
        return ResponseEntity.ok(favoriteService.status(mediaItemId));
    }

    @PutMapping("/media-items/{mediaItemId}")
    public ResponseEntity<FavoriteStatusDTO> add(
            @PathVariable String mediaItemId
    ) {
        return ResponseEntity.ok(favoriteService.add(mediaItemId));
    }

    @DeleteMapping("/media-items/{mediaItemId}")
    public ResponseEntity<FavoriteStatusDTO> remove(
            @PathVariable String mediaItemId
    ) {
        return ResponseEntity.ok(favoriteService.remove(mediaItemId));
    }
}
