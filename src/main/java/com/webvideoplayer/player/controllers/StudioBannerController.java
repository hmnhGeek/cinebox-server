package com.webvideoplayer.player.controllers;

import com.webvideoplayer.player.dto.StudioDetailsDTO;
import com.webvideoplayer.player.services.impl.ProfileImageCipher;
import com.webvideoplayer.player.services.impl.StudioBannerService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/studios/{studioId}")
@RequiredArgsConstructor
public class StudioBannerController {

    private final StudioBannerService studioBannerService;

    @GetMapping
    public StudioDetailsDTO getStudio(@PathVariable String studioId) {
        return studioBannerService.get(studioId);
    }

    @PutMapping(value = "/banner", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public StudioDetailsDTO uploadBanner(
            @PathVariable String studioId,
            @RequestParam("file") MultipartFile file,
            @RequestParam(required = false) Integer positionX,
            @RequestParam(required = false) Integer positionY) {
        return studioBannerService.upload(studioId, file, positionX, positionY);
    }

    @PutMapping("/banner/position")
    public StudioDetailsDTO repositionBanner(
            @PathVariable String studioId,
            @RequestParam Integer positionX,
            @RequestParam Integer positionY) {
        return studioBannerService.reposition(studioId, positionX, positionY);
    }

    @DeleteMapping("/banner")
    public StudioDetailsDTO removeBanner(@PathVariable String studioId) {
        return studioBannerService.remove(studioId);
    }

    @GetMapping("/banner")
    public ResponseEntity<byte[]> getBanner(@PathVariable String studioId) {
        ProfileImageCipher.Decrypted image = studioBannerService.read(studioId);

        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(image.contentType()))
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline")
                .body(image.bytes());
    }
}
