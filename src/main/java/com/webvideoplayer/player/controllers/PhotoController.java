package com.webvideoplayer.player.controllers;

import com.webvideoplayer.player.photos.PhotoDtos.BrowseDTO;
import com.webvideoplayer.player.photos.PhotoDtos.CollectionDTO;
import com.webvideoplayer.player.photos.PhotoDtos.CreateCollectionRequest;
import com.webvideoplayer.player.photos.PhotoDtos.ImagePageDTO;
import com.webvideoplayer.player.photos.PhotoDtos.NameRequest;
import com.webvideoplayer.player.photos.PhotoService;
import com.webvideoplayer.player.photos.PhotoDtos.PhotoSearchDTO;
import com.webvideoplayer.player.photos.PhotoDtos.PhotoSettingsDTO;
import com.webvideoplayer.player.photos.PhotoDtos.PhotoStatsDTO;
import com.webvideoplayer.player.photos.PhotoDtos.ThumbnailJobDTO;
import com.webvideoplayer.player.photos.PhotoSearchService;
import com.webvideoplayer.player.photos.PhotoSettingsService;
import com.webvideoplayer.player.photos.PhotoStatisticsService;
import com.webvideoplayer.player.photos.PhotoThumbnailService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import com.webvideoplayer.player.photos.PhotoDtos.AlbumListDTO;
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

import com.webvideoplayer.player.photos.PhotoLabelDtos.OneAlbum;
import com.webvideoplayer.player.photos.PhotoLabelDtos.CollectionLabels;
import com.webvideoplayer.player.photos.PhotoLabelDtos.LabelRequest;
import com.webvideoplayer.player.photos.PhotoLabelDtos.NameDecision;
import com.webvideoplayer.player.photos.PhotoLabelDtos.PersonAlbum;
import com.webvideoplayer.player.photos.PhotoLabelDtos.Suggestion;
import com.webvideoplayer.player.photos.PhotoLabelService;
import com.webvideoplayer.player.photos.PhotoTaggingService;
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
    private final PhotoStatisticsService statisticsService;
    private final PhotoThumbnailService thumbnailService;
    private final PhotoSearchService searchService;
    private final PhotoSettingsService settingsService;
    private final PhotoTaggingService taggingService;
    private final PhotoLabelService labelService;
    private final com.webvideoplayer.player.photos.PhotoFavoriteService favoriteService;
    private final com.webvideoplayer.player.photos.LinkedAlbumService linkedAlbumService;

    // ---- collections ----

    @GetMapping("/collections")
    @Operation(summary = "List the photo collections",
            description = "Returns every photo collection whose folder can be reached, with its album and "
                    + "photo counts and up to three cover photos. A collection whose folder is missing "
                    + "(for example an unplugged drive) is left out until the folder is back.")
    public List<CollectionDTO> collections() {
        return photoService.listCollections();
    }

    @PostMapping("/collections")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a photo collection",
            description = "A collection is one folder on the computer; every folder inside it becomes an "
                    + "album automatically. The name is optional (the folder name is used) and may be up "
                    + "to 80 characters. An optional description (up to 200 characters) can be added. Returns 400 for a folder that does not exist and 409 when that "
                    + "folder is already a collection. The photos are never changed.")
    public CollectionDTO createCollection(@RequestBody CreateCollectionRequest request) {
        return photoService.createCollection(request.name(), request.folder(), request.description());
    }

    @PutMapping("/collections/{id}")
    @Operation(summary = "Edit a photo collection",
            description = "Changes the display name and, when given, the description (up to 200 characters; "
                    + "an empty string removes it; leaving it out keeps it). The folder and the photos are untouched.")
    public CollectionDTO renameCollection(@PathVariable String id, @RequestBody NameRequest request) {
        return photoService.renameCollection(id, request.name(), request.description());
    }

    @DeleteMapping("/collections/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Remove a photo collection",
            description = "Removes the collection from CineBox only. The folder and the photos stay on disk.")
    public void deleteCollection(@PathVariable String id) {
        photoService.deleteCollection(id);
        labelService.forget(id);
        favoriteService.forget(id);
        linkedAlbumService.forget(id);
    }

    // ---- browsing ----

    @GetMapping("/collections/{id}/albums")
    @Operation(summary = "List every album of a collection",
            description = "All folders holding photos, at any depth, for choosing one by name. "
                    + "reading is true while the collection is still being read; ask again for the rest.")
    public AlbumListDTO albums(@PathVariable String id) {
        return searchService.albums(id);
    }

    /** The sub-folders and photo count of one folder inside a collection. */
    @GetMapping("/collections/{id}/browse")
    @Operation(summary = "Browse a folder of a collection",
            description = "Returns the albums (sub-folders that hold photos) of one folder, the number of "
                    + "photos in the folder itself, a breadcrumb, and a few cover photos for the page "
                    + "banner. Folders with no photos anywhere inside them are not listed.")
    public BrowseDTO browse(
            @Parameter(description = "Collection id (a UUID)") @PathVariable String id,
            @Parameter(description = "Folder inside the collection, relative to its root; empty for the root")
            @RequestParam(defaultValue = "") String path) {
        return photoService.browse(id, path);
    }

    @GetMapping("/collections/{id}/images")
    @Operation(summary = "List the photos of a folder",
            description = "Returns one page of the photos directly inside a folder, in natural name "
                    + "order (img2 before img10), with their sizes. Page size is 1 to 200.")
    public ImagePageDTO images(
            @PathVariable String id,
            @RequestParam(defaultValue = "") String path,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "60") int size) {
        return photoService.listImages(id, path, page, size);
    }

    /** One photo: the original, or a thumbnail when {@code size} is 320, 640 or 1600. */
    @GetMapping("/collections/{id}/image")
    @Operation(summary = "Get one photo",
            description = "Returns the original, or a JPEG thumbnail when size is 320, 640 or 1600 "
                    + "(cached in a hidden .cinebox-thumbs folder beside the photos). Photos are "
                    + "re-checked on every request, so a replaced photo shows at once. Paths outside "
                    + "the collection, hidden entries and links are refused.")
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

    // ---- statistics ----

    @GetMapping("/statistics")
    @Operation(summary = "Photo statistics",
            description = "Collections, albums, photos and size on disk over every reachable photo "
                    + "collection, with a per-collection table and the biggest albums. Counting walks the "
                    + "folders in the background: partial is true while a collection has never been "
                    + "counted, and counting is true while a count is under way.")
    public PhotoStatsDTO statistics() {
        return statisticsService.statistics();
    }

    // ---- thumbnails task ----

    @GetMapping("/thumbnails")
    @Operation(summary = "Thumbnail progress of every photo collection",
            description = "One entry per reachable collection: IDLE, QUEUED, RUNNING, DONE, CANCELLED or "
                    + "FAILED, with how many photos are done.")
    public List<ThumbnailJobDTO> thumbnails() {
        return thumbnailService.statuses();
    }

    @PostMapping("/collections/{id}/thumbnails")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(summary = "Prepare the thumbnails of a collection",
            description = "Starts building the grid thumbnails in the background, so big albums open "
                    + "quickly. It only writes small copies into the hidden cache folder beside the "
                    + "photos. Returns the running job if one already exists.")
    public ThumbnailJobDTO startThumbnails(@PathVariable String id) {
        return thumbnailService.start(id);
    }

    @DeleteMapping("/collections/{id}/thumbnails")
    @Operation(summary = "Stop preparing thumbnails",
            description = "Stops the background job after the current photo. Thumbnails already made are kept.")
    public ThumbnailJobDTO stopThumbnails(@PathVariable String id) {
        return thumbnailService.cancel(id);
    }

    @GetMapping("/collections/{id}/thumbnails")
    @Operation(summary = "Thumbnail progress of one collection")
    public ThumbnailJobDTO thumbnailStatus(@PathVariable String id) {
        return thumbnailService.status(id);
    }

    // ---- search ----

    @GetMapping("/search")
    @Operation(summary = "Search photos by name",
            description = "Finds collections, albums (folder names) and photos (file names) whose name "
                    + "contains the text, at least two characters. Names only; nothing inside a photo is "
                    + "read. The walk is capped, and truncated is true when it was cut short. reading is true while a collection is still "
                    + "being read for the first time; ask again for the rest.")
    public PhotoSearchDTO search(
            @Parameter(description = "Text to look for, at least 2 characters") @RequestParam("q") String query) {
        return searchService.searchSoon(query);
    }

    // ---- preferences ----

    @GetMapping("/settings")
    @Operation(summary = "Photo preferences",
            description = "Slideshow seconds and volume, the default photo size, and whether Photos "
                    + "shows on the home page.")
    public PhotoSettingsDTO settings() {
        return settingsService.get();
    }

    @PutMapping("/settings")
    @Operation(summary = "Change photo preferences",
            description = "Send only the fields to change. Seconds are 3, 5 or 8; volume is 0 to 100; "
                    + "size is small, medium or large. The slideshow picks its own music.")
    public PhotoSettingsDTO updateSettings(@RequestBody PhotoSettingsDTO request) {
        return settingsService.update(request);
    }

    /** The UI shows these messages, so they are returned in the body (the default error hides them). */
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> handle(ResponseStatusException ex) {
        String message = ex.getReason() == null ? "Request failed" : ex.getReason();
        return ResponseEntity.status(ex.getStatusCode()).body(Map.of("message", message));
    }

    // ---- people and tags ----

    @GetMapping("/collections/{id}/labels")
    @Operation(summary = "List the albums of a collection with their people and tags",
            description = "Also lists names that match no actor, and the actors and tags to choose from. "
                    + "Returns 404 when the folder cannot be reached.")
    public CollectionLabels labels(@PathVariable String id) {
        return taggingService.collection(id);
    }

    @GetMapping("/collections/{id}/album-labels")
    @Operation(summary = "The people and tags on one album")
    public OneAlbum albumLabels(@PathVariable String id, @RequestParam(defaultValue = "") String path) {
        return taggingService.album(id, path);
    }

    @PostMapping("/collections/{id}/labels")
    @Operation(summary = "Add or remove people and tags on one or more albums",
            description = "Stored in CineBox only; the photo folders are never changed.")
    public CollectionLabels changeLabels(@PathVariable String id, @RequestBody LabelRequest request) {
        return taggingService.change(id, request);
    }

    @GetMapping("/collections/{id}/label-suggestions")
    @Operation(summary = "Suggest actors from folder and file names")
    public List<Suggestion> labelSuggestions(@PathVariable String id) {
        return taggingService.suggestions(id);
    }

    @PostMapping("/collections/{id}/label-names")
    @Operation(summary = "Add an unrecognised name as an actor, or ignore it")
    public CollectionLabels resolveName(@PathVariable String id, @RequestBody NameDecision decision) {
        return taggingService.resolveName(id, decision.name(), decision.create());
    }

    @GetMapping("/people/{personId}/albums")
    @Operation(summary = "List the photo albums an actor is on")
    public List<PersonAlbum> personAlbums(@PathVariable String personId) {
        return taggingService.albumsOf(personId);
    }
}
