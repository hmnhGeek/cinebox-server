package com.webvideoplayer.player.controllers;

import com.webvideoplayer.player.dto.StudioDetailsDTO;
import com.webvideoplayer.player.dto.StudioImportDTO;
import com.webvideoplayer.player.services.impl.ProfileImageCipher;
import com.webvideoplayer.player.services.impl.StudioBannerService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@RestController
@RequestMapping("/api/v1/studios/{studioId}")
@RequiredArgsConstructor
public class StudioBannerController {

    private final StudioBannerService studioBannerService;

    @GetMapping
    public StudioDetailsDTO getStudio(
            @PathVariable String studioId,
            @RequestParam(required = false) String after) {
        return studioBannerService.get(studioId, after);
    }

    public record FolderChoice(String folder) {
    }

    /** Choosing a folder on this computer is only for someone sitting at it. */
    @PutMapping("/banner/folder")
    public StudioImportDTO useFolder(
            @PathVariable String studioId,
            @RequestBody FolderChoice choice,
            HttpServletRequest request) {
        FolderController.requireThisComputer(request);
        return studioBannerService.importFolder(studioId, choice.folder());
    }

    @PutMapping("/banner/folder/use")
    public StudioDetailsDTO useImported(@PathVariable String studioId) {
        return studioBannerService.useImported(studioId);
    }

    @DeleteMapping("/banner/pictures")
    public StudioDetailsDTO removePictures(@PathVariable String studioId) {
        return studioBannerService.removePictures(studioId);
    }

    @DeleteMapping("/banner/folder")
    public StudioDetailsDTO stopUsingFolder(@PathVariable String studioId) {
        return studioBannerService.stopUsingFolder(studioId);
    }

    @GetMapping("/banner/pictures")
    public List<String> pictures(@PathVariable String studioId) {
        return studioBannerService.pictureIds(studioId);
    }

    @GetMapping("/banner/pictures/{pictureId}")
    public ResponseEntity<byte[]> picture(
            @PathVariable String studioId, @PathVariable String pictureId) {
        var picture = studioBannerService.picture(studioId, pictureId);
        return inline(picture.contentType(), picture.bytes());
    }

    @GetMapping("/banner/pictures/{pictureId}/position")
    public StudioBannerService.Position picturePosition(
            @PathVariable String studioId, @PathVariable String pictureId) {
        return studioBannerService.picturePosition(studioId, pictureId);
    }

    @PutMapping("/banner/pictures/{pictureId}/excluded")
    public StudioBannerService.Position excludePicture(
            @PathVariable String studioId,
            @PathVariable String pictureId,
            @RequestParam boolean excluded) {
        return studioBannerService.excludePicture(studioId, pictureId, excluded);
    }

    @PutMapping("/banner/pictures/{pictureId}/position")
    public StudioBannerService.Position repositionPicture(
            @PathVariable String studioId,
            @PathVariable String pictureId,
            @RequestParam Integer positionX,
            @RequestParam Integer positionY) {
        return studioBannerService.repositionPicture(studioId, pictureId, positionX, positionY);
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

    @PutMapping(value = "/thumbnail", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public StudioDetailsDTO uploadThumbnail(
            @PathVariable String studioId,
            @RequestParam("file") MultipartFile file) {
        return studioBannerService.uploadThumbnail(studioId, file);
    }

    @DeleteMapping("/thumbnail")
    public StudioDetailsDTO removeThumbnail(@PathVariable String studioId) {
        return studioBannerService.removeThumbnail(studioId);
    }

    @GetMapping("/thumbnail")
    public ResponseEntity<byte[]> getThumbnail(@PathVariable String studioId) {
        ProfileImageCipher.Decrypted image = studioBannerService.readThumbnail(studioId);

        return inline(image.contentType(), image.bytes());
    }

    @GetMapping("/banner")
    public ResponseEntity<byte[]> getBanner(@PathVariable String studioId) {
        ProfileImageCipher.Decrypted image = studioBannerService.read(studioId);

        return inline(image.contentType(), image.bytes());
    }

    private static ResponseEntity<byte[]> inline(String contentType, byte[] bytes) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(contentType))
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline")
                .body(bytes);
    }
}
