package com.webvideoplayer.player.controllers;

import com.webvideoplayer.player.dto.PersonProfileDTO;
import com.webvideoplayer.player.dto.UpdatePersonProfileRequest;
import com.webvideoplayer.player.services.impl.PersonProfileService;
import com.webvideoplayer.player.services.impl.ProfileImageCipher;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/people/{personId}/profile")
@RequiredArgsConstructor
public class PersonProfileController {

    private final PersonProfileService personProfileService;

    @GetMapping
    public PersonProfileDTO getProfile(@PathVariable String personId) {
        return personProfileService.getProfile(personId);
    }

    @PutMapping
    public PersonProfileDTO updateProfile(
            @PathVariable String personId,
            @RequestBody UpdatePersonProfileRequest request) {
        return personProfileService.updateProfile(personId, request);
    }

    @DeleteMapping
    public PersonProfileDTO removeProfile(@PathVariable String personId) {
        return personProfileService.removeProfile(personId);
    }

    @PutMapping(value = "/image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public PersonProfileDTO uploadProfileImage(
            @PathVariable String personId,
            @RequestParam("file") MultipartFile file) {
        return personProfileService.uploadImage(personId, "profile", file);
    }

    @PutMapping(value = "/hero-image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public PersonProfileDTO uploadHeroImage(
            @PathVariable String personId,
            @RequestParam("file") MultipartFile file) {
        return personProfileService.uploadImage(personId, "hero", file);
    }

    /** Where a photo is: its collection, album and image id. */
    public record AlbumPhoto(String collectionId, String path, String imageId) {
    }

    @PutMapping("/{imageType:image|hero-image}/from-album")
    public PersonProfileDTO chooseFromAlbum(
            @PathVariable String personId,
            @PathVariable String imageType,
            @RequestBody AlbumPhoto photo) {
        return personProfileService.chooseFromAlbum(
                personId, "image".equals(imageType) ? "profile" : "hero",
                photo.collectionId(), photo.path(), photo.imageId());
    }

    @GetMapping("/image")
    public ResponseEntity<byte[]> getProfileImage(
            @PathVariable String personId) {
        return imageResponse(
                personProfileService.readImage(personId, "profile"));
    }

    @GetMapping("/hero-image")
    public ResponseEntity<byte[]> getHeroImage(
            @PathVariable String personId) {
        return imageResponse(
                personProfileService.readImage(personId, "hero"));
    }

    private ResponseEntity<byte[]> imageResponse(
            ProfileImageCipher.Decrypted image) {

        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(image.contentType()))
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline")
                .body(image.bytes());
    }
}
