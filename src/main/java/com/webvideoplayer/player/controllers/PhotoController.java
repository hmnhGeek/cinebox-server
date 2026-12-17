package com.webvideoplayer.player.controllers;

import com.webvideoplayer.player.photos.PhotoDtos.BrowseDTO;
import com.webvideoplayer.player.photos.PhotoDtos.CollectionDTO;
import com.webvideoplayer.player.photos.PhotoDtos.CreateCollectionRequest;
import com.webvideoplayer.player.photos.PhotoDtos.ImagePageDTO;
import com.webvideoplayer.player.photos.PhotoDtos.NameRequest;
import com.webvideoplayer.player.photos.PhotoService;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

/**
 * Photo collections. A collection is a folder anywhere on disk and its sub-folders are its albums,
 * found automatically. Apart from adding, renaming and removing collections, everything here only
 * reads: photos are never changed.
 */
@RestController
@RequestMapping("/api/v1/photos")
@RequiredArgsConstructor
public class PhotoController {

    private final PhotoService photoService;

    // ---- collections ----

    @GetMapping("/collections")
    public List<CollectionDTO> collections() {
        return photoService.listCollections();
    }

    @PostMapping("/collections")
    @ResponseStatus(HttpStatus.CREATED)
    public CollectionDTO createCollection(@RequestBody CreateCollectionRequest request) {
        return photoService.createCollection(request.name(), request.folder());
    }

    @PutMapping("/collections/{id}")
    public CollectionDTO renameCollection(@PathVariable String id, @RequestBody NameRequest request) {
        return photoService.renameCollection(id, request.name());
    }

    @DeleteMapping("/collections/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteCollection(@PathVariable String id) {
        photoService.deleteCollection(id);
    }

    // ---- browsing ----

    /** The sub-folders and photo count of one folder inside a collection. */
    @GetMapping("/collections/{id}/browse")
    public BrowseDTO browse(@PathVariable String id, @RequestParam(defaultValue = "") String path) {
        return photoService.browse(id, path);
    }

    @GetMapping("/collections/{id}/images")
    public ImagePageDTO images(
            @PathVariable String id,
            @RequestParam(defaultValue = "") String path,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "60") int size) {
        return photoService.listImages(id, path, page, size);
    }

    /** One photo: the original, or a thumbnail when {@code size} is 320, 640 or 1600. */
    @GetMapping("/collections/{id}/image")
    public ResponseEntity<?> image(
            @PathVariable String id,
            @RequestParam(defaultValue = "") String path,
            @RequestParam String imageId,
            @RequestParam(defaultValue = "0") int size) {
        PhotoService.Served served = photoService.image(id, path, imageId, size);
        ResponseEntity.BodyBuilder response = ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(served.contentType()))
                .lastModified(served.modifiedAt())
                // Revalidate every time: an unchanged photo costs only a 304, and a replaced one shows at once.
                .cacheControl(CacheControl.noCache().cachePrivate())
                .header("X-Content-Type-Options", "nosniff");
        if (served.bytes() != null) {
            return response.contentLength(served.bytes().length).body(new ByteArrayResource(served.bytes()));
        }
        return response.body(new FileSystemResource(served.file()));
    }

    /** The UI shows these messages, so they are returned in the body (the default error hides them). */
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> handle(ResponseStatusException ex) {
        String message = ex.getReason() == null ? "Request failed" : ex.getReason();
        return ResponseEntity.status(ex.getStatusCode()).body(Map.of("message", message));
    }
}
