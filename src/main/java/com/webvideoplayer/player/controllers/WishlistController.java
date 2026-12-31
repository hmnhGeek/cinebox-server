package com.webvideoplayer.player.controllers;

import com.webvideoplayer.player.dto.WishlistDtos.*;
import com.webvideoplayer.player.services.impl.ProfileImageCipher;
import com.webvideoplayer.player.services.impl.WishlistPictures;
import com.webvideoplayer.player.services.impl.WishlistService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/wishlist")
@RequiredArgsConstructor
public class WishlistController {

    private final WishlistService wishlist;

    public record SearchRequest(String title) {
    }

    public record PickRequest(String token, Integer index, String link) {
    }

    public record ChangeRequest(String link, String note) {
    }

    public record FilmRequest(String mediaItemId) {
    }

    @GetMapping
    public Page list() {
        return wishlist.list();
    }

    @PostMapping("/search")
    public Matches search(@RequestBody SearchRequest request) {
        return wishlist.search(request.title());
    }

    @GetMapping("/search/{token}/{index}/picture")
    public ResponseEntity<byte[]> matchPicture(@PathVariable String token, @PathVariable int index) {
        byte[] bytes = wishlist.matchPicture(token, index);
        return image((bytes[0] & 0xFF) == 0x89 ? "image/png" : "image/jpeg", bytes);
    }

    @PostMapping("/from-search")
    public Entry add(@RequestBody PickRequest request) {
        return wishlist.add(request.token(), request.index() == null ? -1 : request.index(), request.link());
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Entry addByHand(@RequestParam String title,
                           @RequestParam(required = false) String year,
                           @RequestParam(required = false) String link,
                           @RequestParam(required = false) String note,
                           @RequestParam(required = false) MultipartFile poster,
                           @RequestParam(required = false) MultipartFile backdrop) {
        return wishlist.addByHand(title, year, link, note, poster, backdrop);
    }

    @GetMapping("/{entryId}")
    public Entry get(@PathVariable String entryId) {
        return wishlist.get(entryId);
    }

    @PutMapping("/{entryId}")
    public Entry update(@PathVariable String entryId, @RequestBody ChangeRequest request) {
        return wishlist.update(entryId, request.link(), request.note());
    }

    @GetMapping("/{entryId}/library")
    public List<Owned> owned(@PathVariable String entryId,
                             @RequestParam(required = false) String q) {
        return wishlist.owned(entryId, q);
    }

    @PutMapping("/{entryId}/got")
    public Entry got(@PathVariable String entryId, @RequestBody(required = false) FilmRequest request) {
        return wishlist.got(entryId, request == null ? null : request.mediaItemId());
    }

    @DeleteMapping("/{entryId}/got")
    public Entry wantAgain(@PathVariable String entryId) {
        return wishlist.wantAgain(entryId);
    }

    @PostMapping("/{entryId}/dismiss")
    public ResponseEntity<Void> dismiss(@PathVariable String entryId, @RequestBody FilmRequest request) {
        wishlist.dismiss(entryId, request.mediaItemId());
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/{entryId}")
    public ResponseEntity<Void> remove(@PathVariable String entryId) {
        wishlist.remove(entryId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{entryId}/poster")
    public ResponseEntity<byte[]> poster(@PathVariable String entryId) {
        ProfileImageCipher.Decrypted picture = wishlist.picture(entryId, WishlistPictures.POSTER);
        return image(picture.contentType(), picture.bytes());
    }

    @GetMapping("/{entryId}/backdrop")
    public ResponseEntity<byte[]> backdrop(@PathVariable String entryId) {
        ProfileImageCipher.Decrypted picture = wishlist.picture(entryId, WishlistPictures.BACKDROP);
        return image(picture.contentType(), picture.bytes());
    }

    /** These messages are written for users, so they are passed on. */
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, Object>> handleStatus(ResponseStatusException e) {
        return ResponseEntity.status(e.getStatusCode()).body(Map.of(
                "status", e.getStatusCode().value(),
                "message", e.getReason() == null ? "" : e.getReason()));
    }

    private static ResponseEntity<byte[]> image(String type, byte[] bytes) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(type))
                .header("X-Content-Type-Options", "nosniff")
                .cacheControl(CacheControl.noStore())
                .body(bytes);
    }
}
