package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.entities.Collection;
import com.webvideoplayer.player.entities.MediaItem;
import com.webvideoplayer.player.repositories.CollectionRepository;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import com.webvideoplayer.player.utils.MediaFilePathResolver;
import com.webvideoplayer.player.utils.PreviewFiles;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Works out which movies of a collection need a preview.
 *
 * <p>Every path comes from the catalogue and is checked with
 * {@link MediaFilePathResolver}, so nothing outside the collection is
 * ever touched. A movie whose video sits directly in the collection
 * folder (not in a folder of its own) is not supported, because the
 * preview would be shared by every movie in that folder.</p>
 */
@Service
public class PreviewTargetService {

    public record Target(
            String mediaItemId,
            String title,
            Path videoFile,
            Path movieFolder,
            /* Set only for videos collections; movies use preview.mp4 in their folder. */
            Path ownPreview
    ) {
        public Target(String mediaItemId, String title, Path videoFile, Path movieFolder) {
            this(mediaItemId, title, videoFile, movieFolder, null);
        }
    }

    /** Videos shorter than this need no preview: the clip is as quick to watch. */
    private static final long SHORTEST_PREVIEWED_SECONDS = 30;

    public record Resolution(
            List<Target> toCreate,
            int totalMovies,
            int withPreview,
            int unavailable
    ) {
    }

    private record ItemRef(
            String id,
            String title,
            String relativePath,
            Long durationSeconds
    ) {
    }

    private record Catalogue(String collectionFolder, boolean folderPerMovie, List<ItemRef> items) {
    }

    private final CollectionRepository collectionRepository;
    private final MediaItemRepository mediaItemRepository;
    private final MediaFilePathResolver pathResolver;

    public PreviewTargetService(
            CollectionRepository collectionRepository,
            MediaItemRepository mediaItemRepository,
            MediaFilePathResolver pathResolver
    ) {
        this.collectionRepository = collectionRepository;
        this.mediaItemRepository = mediaItemRepository;
        this.pathResolver = pathResolver;
    }

    public List<String> collectionIds() {
        List<String> ids = new ArrayList<>();

        for (Collection collection : collectionRepository.findAll()) {
            // Movie previews are written as preview.mp4, which a videos folder cannot share.
            if (collection.kind().hasFolderPerMovie()) {
                ids.add(collection.getId());
            }
        }

        return ids;
    }

    public Resolution resolve(String collectionId) {

        Catalogue catalogue = readCatalogue(collectionId);

        Path root = Paths.get(catalogue.collectionFolder())
                .toAbsolutePath()
                .normalize();

        if (!Files.isDirectory(root)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "The collection folder is not available. "
                            + "Check that the drive or vault is connected."
            );
        }

        Path realRoot;

        try {
            realRoot = root.toRealPath();
        } catch (IOException e) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "The collection folder could not be opened."
            );
        }

        Map<Path, Target> byFolder = new LinkedHashMap<>();
        int unavailable = 0;

        for (ItemRef item : catalogue.items()) {

            Path video;

            try {
                video = pathResolver.resolve(
                        catalogue.collectionFolder(),
                        item.relativePath()
                );
            } catch (IOException e) {
                unavailable++;
                continue;
            }

            Path folder = video.getParent();

            if (!catalogue.folderPerMovie()) {
                if (item.durationSeconds() != null
                        && item.durationSeconds() >= SHORTEST_PREVIEWED_SECONDS) {
                    byFolder.putIfAbsent(video, new Target(item.id(), item.title(), video,
                            folder, PreviewFiles.videoPreviewPath(video)));
                }
                continue;
            }

            if (folder == null || folder.equals(realRoot)) {
                unavailable++;
                continue;
            }

            byFolder.putIfAbsent(
                    folder,
                    new Target(item.id(), item.title(), video, folder)
            );
        }

        List<Target> toCreate = new ArrayList<>();
        int withPreview = 0;

        for (Target target : byFolder.values()) {
            if (target.ownPreview() != null
                    ? PreviewFiles.isUsableFile(target.ownPreview())
                    : PreviewFiles.hasUsablePreview(target.movieFolder())) {
                withPreview++;
            } else {
                toCreate.add(target);
            }
        }

        return new Resolution(
                toCreate,
                byFolder.size(),
                withPreview,
                unavailable
        );
    }

    private Catalogue readCatalogue(String collectionId) {

        Collection collection = collectionRepository.findById(collectionId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Collection not found."
                ));

        List<ItemRef> items = new ArrayList<>();

        for (MediaItem item : mediaItemRepository
                .findByCollection_IdOrderByTitleAsc(collectionId)) {
            items.add(new ItemRef(
                    item.getId(),
                    item.getTitle(),
                    item.getRelativePath(),
                    item.getDurationSeconds()
            ));
        }

        return new Catalogue(
                collection.getFolder(), collection.kind().hasFolderPerMovie(), items);
    }
}
