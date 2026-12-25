
package com.webvideoplayer.player.controllers;

import com.webvideoplayer.player.auth.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import com.webvideoplayer.player.dto.CatalogSyncProgress;
import com.webvideoplayer.player.dto.CreateCollectionRequest;
import com.webvideoplayer.player.dto.FolderDTO;
import com.webvideoplayer.player.dto.PreviewStatusDTO;
import com.webvideoplayer.player.dto.VideoMetadata;
import com.webvideoplayer.player.entities.Collection;
import com.webvideoplayer.player.services.impl.CollectionService;
import com.webvideoplayer.player.services.impl.MediaBarService;
import com.webvideoplayer.player.dto.SyncJobDTO;
import com.webvideoplayer.player.services.impl.CollectionSyncService;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.data.domain.Page;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

@RestController
@RequestMapping("/api/v1/collections")
@RequiredArgsConstructor
public class CollectionController {

    private final CollectionService collectionService;
    private final CurrentUser currentUser;
    private final MediaBarService mediaBarService;
    private final CollectionSyncService collectionSyncService;

    /*
     * 1. Add collection
     */
    @PostMapping
    public ResponseEntity<Collection> addCollection(
            @RequestBody CreateCollectionRequest request
    ) {

        Collection collection = collectionService.addCollection(
                request.getTitle(),
                request.getFolder(),
                request.getTagline(),
                request.getType()
        );

        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(collection);
    }

    /*
     * 2. Delete collection
     */
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteCollection(
            @PathVariable String id
    ) {

        Collection deleted = collectionService.getCollectionById(id);
        if (!deleted.kind().hasFolderPerMovie()) {
            // A running preview job would write into the folder being cleared.
            collectionService.cancelPreviews(id);
        }

        collectionService.deleteCollection(id);
        collectionService.removeGeneratedFiles(deleted);

        return ResponseEntity.noContent().build();
    }

    /*
     * 3. Get paginated videos in a collection.
     *
     * Supports database-level pagination and sorting.
     */
    @GetMapping("/{id}/videos")
    @Operation(summary = "List the videos of a collection",
            description = "Returns one page of the collection's videos. Movies with no value for the "
                    + "chosen sort field are listed last in either direction, and ties fall back to the "
                    + "title. Quality orders by video height, then video bitrate.")
    public ResponseEntity<Page<VideoMetadata>> getVideos(
            @Parameter(description = "Collection id (a UUID)") @PathVariable String id,
            @Parameter(description = "Zero-based page number") @RequestParam(defaultValue = "0") int page,
            @Parameter(description = "Page size, 1 to 100") @RequestParam(defaultValue = "24") int size,
            @Parameter(description = "Field to sort by",
                    schema = @Schema(allowableValues = {"title", "fileSizeBytes", "durationSeconds",
                            "lastModifiedAt", "year", "releaseDate", "quality", "frameRate",
                            "lastWatched", "watched"}))
            @RequestParam(defaultValue = "title") String sortBy,
            @Parameter(description = "Sort direction", schema = @Schema(allowableValues = {"asc", "desc"}))
            @RequestParam(defaultValue = "asc") String direction,
            @Parameter(description = "Videos collections: only those directly in this sub-folder")
            @RequestParam(required = false) String folder
    ) {

        Page<VideoMetadata> videos = collectionService.getVideos(
                id,
                page,
                size,
                sortBy,
                direction,
                folder
        );

        return ResponseEntity.ok(videos);
    }

    @GetMapping("/{id}/folders")
    public ResponseEntity<List<FolderDTO>> getFolders(@PathVariable String id) {
        return ResponseEntity.ok(collectionService.getFolders(id));
    }

    /*
     * Get all collections
     */
    @GetMapping
    public ResponseEntity<List<Collection>> getAllCollections() {

        List<Collection> collections =
                collectionService.getAllCollections();

        return ResponseEntity.ok(collections.stream().map(this::forViewer).toList());
    }

    @GetMapping("/thumbnail")
    public ResponseEntity<Resource> getThumbnail(
            @RequestParam("mediaItemId") String mediaItemId
    ) throws IOException {

        Resource resource =
                collectionService.getThumbnail(mediaItemId);

        File file = resource.getFile();
        String contentType = Files.probeContentType(file.toPath());

        // A video's picture can be changed, so the browser asks again each time.
        boolean changeable = file.getParentFile().getName().equals(".cinebox-thumbs");

        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(
                        contentType != null
                                ? contentType
                                : MediaType.APPLICATION_OCTET_STREAM_VALUE
                ))
                .cacheControl(changeable ? CacheControl.noCache().cachePrivate() : CacheControl.empty())
                .body(resource);
    }

    public record ThumbnailChoice(Double seconds) {
    }

    @PutMapping("/thumbnail")
    public ResponseEntity<Void> chooseThumbnail(
            @RequestParam("mediaItemId") String mediaItemId,
            @RequestBody ThumbnailChoice choice
    ) throws IOException {
        collectionService.chooseThumbnail(mediaItemId, choice.seconds());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/preview")
    public ResponseEntity<Resource> getPreview(
            @RequestParam("mediaItemId") String mediaItemId
    ) throws IOException {

        Resource resource =
                collectionService.getPreview(mediaItemId);

        File file = resource.getFile();
        String contentType = Files.probeContentType(file.toPath());

        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(
                        contentType != null
                                ? contentType
                                : MediaType.APPLICATION_OCTET_STREAM_VALUE
                ))
                .body(resource);
    }

    @GetMapping("/poster")
    public ResponseEntity<Resource> getPoster(
            @RequestParam("mediaItemId") String mediaItemId
    ) throws IOException {

        Resource resource =
                collectionService.getPoster(mediaItemId);

        File file = resource.getFile();
        String contentType = Files.probeContentType(file.toPath());

        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(
                        contentType != null
                                ? contentType
                                : MediaType.APPLICATION_OCTET_STREAM_VALUE
                ))
                .body(resource);
    }

    @GetMapping("/video")
    public ResponseEntity<Resource> getVideo(
            @RequestParam("mediaItemId") String mediaItemId
    ) throws IOException {

        Resource resource =
                collectionService.getVideo(mediaItemId);

        File file = resource.getFile();
        String contentType = Files.probeContentType(file.toPath());

        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(
                        contentType != null
                                ? contentType
                                : MediaType.APPLICATION_OCTET_STREAM_VALUE
                ))
                .body(resource);
    }

    @GetMapping("/metadata")
    public ResponseEntity<VideoMetadata> getVideoMetadata(
            @RequestParam("mediaItemId") String mediaItemId
    ) {

        VideoMetadata videoMetadata =
                collectionService.getVideoMetadata(mediaItemId);

        return ResponseEntity.ok(videoMetadata);
    }

    /** Starts a sync on the server, or returns the one this collection already has. */
    @PostMapping("/sync")
    public SyncJobDTO sync(
            @RequestParam String collectionId
    ) {

        return collectionSyncService.start(collectionId);
    }

    /** What each collection's latest sync is doing, so a reloaded page can pick it up. */
    @GetMapping("/sync-jobs")
    public List<SyncJobDTO> getSyncJobs() {

        return collectionSyncService.jobs();
    }

    /**
     * Older entry point, kept for compatibility. Use
     * {@code POST /{collectionId}/previews}.
     */
    @PostMapping("/previews/generate")
    public ResponseEntity<PreviewStatusDTO> generatePreviews(
            @RequestParam String collectionId
    ) {

        return ResponseEntity.accepted()
                .body(collectionService.generatePreviews(collectionId));
    }

    /** Starts previews for every collection that is missing some. */
    @PostMapping("/previews/start-all")
    public ResponseEntity<List<PreviewStatusDTO>> startAllPreviews() {

        return ResponseEntity.accepted()
                .body(collectionService.startAllPreviews());
    }

    /** Preview status of every collection, for the Tasks menu. */
    @GetMapping("/previews")
    public ResponseEntity<List<PreviewStatusDTO>> getAllPreviewStatuses() {

        return ResponseEntity.ok(collectionService.getAllPreviewStatuses());
    }

    /**
     * Preview status: coverage of the collection plus the running or
     * last finished job.
     */
    @GetMapping("/{collectionId}/previews")
    public ResponseEntity<PreviewStatusDTO> getPreviewStatus(
            @PathVariable String collectionId
    ) {

        return ResponseEntity.ok(
                collectionService.getPreviewStatus(collectionId)
        );
    }

    /**
     * Starts creating the missing previews. Returns the running job if
     * one is already in progress.
     */
    @PostMapping("/{collectionId}/previews")
    public ResponseEntity<PreviewStatusDTO> startPreviews(
            @PathVariable String collectionId
    ) {

        return ResponseEntity.accepted()
                .body(collectionService.generatePreviews(collectionId));
    }

    /** Stops the running job. Previews already created are kept. */
    @PostMapping("/{collectionId}/previews/cancel")
    public ResponseEntity<PreviewStatusDTO> cancelPreviews(
            @PathVariable String collectionId
    ) {

        return ResponseEntity.ok(
                collectionService.cancelPreviews(collectionId)
        );
    }

    @GetMapping("/{id}")
    public ResponseEntity<Collection> getCollectionById(
            @PathVariable String id
    ) {

        Collection collection =
                collectionService.getCollectionById(id);

        return ResponseEntity.ok(forViewer(collection));
    }

    @GetMapping("/hero-image")
    public ResponseEntity<Resource> getHeroImage(
            @RequestParam("collectionId") String collectionId
    ) {

        try {
            Resource resource =
                    collectionService.getHeroImage(collectionId);

            File file = resource.getFile();

            String contentType = Files.probeContentType(file.toPath());

            return ResponseEntity.ok()
                    .contentType(MediaType.parseMediaType(
                            contentType != null
                                    ? contentType
                                    : MediaType.APPLICATION_OCTET_STREAM_VALUE
                    ))
                    .body(resource);

        } catch (Exception e) {
            e.printStackTrace();

            return ResponseEntity
                    .status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .build();
        }
    }

    @GetMapping("/backdrop")
    public ResponseEntity<Resource> getBackdrop(
            @RequestParam("mediaItemId") String mediaItemId
    ) throws IOException {

        Path backdropPath =
                mediaBarService.getBackdropPath(mediaItemId);

        String contentType = Files.probeContentType(backdropPath);

        if (contentType == null) {
            contentType = MediaType.IMAGE_JPEG_VALUE;
        }

        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(contentType))
                .cacheControl(
                        CacheControl.noCache().cachePrivate()
                                .cachePrivate()
                )
                .header("X-Content-Type-Options", "nosniff")
                .body(new FileSystemResource(backdropPath));
    }

    @GetMapping("/sync-status")
    public CatalogSyncProgress getSyncStatus(
            @RequestParam String collectionId
    ) {

        return collectionService.getCatalogSyncProgress(collectionId);
    }

    /** Where a collection is on disk is the administrator's business. */
    private Collection forViewer(Collection collection) {
        return currentUser.isAdmin() ? collection
                : new Collection(collection.getId(), collection.getTitle(), null,
                        collection.getTagline(), collection.getType());
    }
}
