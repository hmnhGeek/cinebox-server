package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.dto.GalleryImagePageDTO;
import com.webvideoplayer.player.entities.MediaItem;
import com.webvideoplayer.player.photos.LinkedAlbumService;
import com.webvideoplayer.player.photos.PhotoService;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * A movie's gallery: the photos of the albums linked to it. Whoever may open the movie may see
 * them here, whether or not they can browse the photo collection they come from.
 */
@Service
@RequiredArgsConstructor
public class GalleryService {

    private static final int MAX_PAGE_SIZE = 100;

    private final MediaItemRepository mediaItemRepository;
    private final LinkedAlbumService linkedAlbums;

    @Transactional(readOnly = true)
    public GalleryImagePageDTO getGalleryImages(
            String collectionId,
            String mediaItemId,
            int page,
            int size
    ) {
        if (page < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Page must be zero or greater");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Page size must be between 1 and " + MAX_PAGE_SIZE);
        }
        requireInCollection(collectionId, mediaItemId);

        List<LinkedAlbumService.Picture> linked = linkedAlbums.pictures(mediaItemId);
        long total = linked.size();
        int totalPages = (int) ((total + size - 1) / size);
        long offset = (long) page * size;

        List<GalleryImagePageDTO.GalleryImageDTO> images = new ArrayList<>();
        for (long index = offset; index < Math.min(offset + size, total); index++) {
            LinkedAlbumService.Picture picture = linked.get((int) index);
            Path file = picture.file();
            String filename = file.getFileName().toString();
            String url = "/api/v1/collections/" + collectionId
                    + "/videos/" + mediaItemId
                    + "/gallery/" + picture.id();
            try {
                images.add(new GalleryImagePageDTO.GalleryImageDTO(
                        picture.id(),
                        filename,
                        contentType(filename),
                        Files.size(file),
                        url,
                        // Album photos can be large, so the strip asks for thumbnails.
                        url + "?size=640"));
            } catch (IOException e) {
                throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                        "Unable to read gallery image metadata", e);
            }
        }

        return new GalleryImagePageDTO(page, size, total, totalPages,
                page + 1 < totalPages, page > 0, images);
    }

    /** One gallery photo: the original (size 0) or a thumbnail. */
    @Transactional(readOnly = true)
    public GalleryImageFile getGalleryImage(
            String collectionId,
            String mediaItemId,
            String imageId,
            int thumbSize
    ) {
        requireInCollection(collectionId, mediaItemId);

        PhotoService.Served served = linkedAlbums.image(mediaItemId, imageId, thumbSize);
        Resource resource = served.bytes() != null
                ? new ByteArrayResource(served.bytes())
                : new FileSystemResource(served.file());
        try {
            return new GalleryImageFile(
                    resource,
                    MediaType.parseMediaType(served.contentType()),
                    resource.contentLength(),
                    served.file().getFileName().toString());
        } catch (IOException e) {
            throw notFound("Gallery image not found");
        }
    }

    public GalleryImageFile getGalleryImage(String collectionId, String mediaItemId, String imageId) {
        return getGalleryImage(collectionId, mediaItemId, imageId, 0);
    }

    /** Whether a picture picked earlier can still be shown. */
    public boolean canShow(String mediaItemId, String imageId) {
        return linkedAlbums.canShow(mediaItemId, imageId);
    }

    /** The media item must belong to the collection named in the address. */
    private void requireInCollection(String collectionId, String mediaItemId) {
        MediaItem item = mediaItemRepository.findById(mediaItemId)
                .orElseThrow(() -> notFound("Media item not found"));
        if (item.getCollection() == null
                || !Objects.equals(item.getCollection().getId(), collectionId)) {
            throw notFound("Media item not found in this collection");
        }
    }

    private static String contentType(String filename) {
        String name = filename.toLowerCase(Locale.ROOT);
        if (name.endsWith(".png")) return "image/png";
        if (name.endsWith(".webp")) return "image/webp";
        if (name.endsWith(".gif")) return "image/gif";
        if (name.endsWith(".bmp")) return "image/bmp";
        return "image/jpeg";
    }

    private static ResponseStatusException notFound(String message) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, message);
    }

    public record GalleryImageFile(
            Resource resource,
            MediaType contentType,
            long sizeBytes,
            String filename
    ) {
    }
}
