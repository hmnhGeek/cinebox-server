package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.repositories.WatchProgressRepository;
import com.webvideoplayer.player.dto.ActorDTO;
import com.webvideoplayer.player.dto.GenreDTO;
import com.webvideoplayer.player.dto.PersonDTO;
import com.webvideoplayer.player.dto.StudioDTO;
import com.webvideoplayer.player.dto.TagDTO;
import com.webvideoplayer.player.dto.VideoMetadata;
import com.webvideoplayer.player.entities.Collection;
import com.webvideoplayer.player.entities.Genre;
import com.webvideoplayer.player.entities.MediaItem;
import com.webvideoplayer.player.entities.MediaItemPerson;
import com.webvideoplayer.player.entities.MediaItemTag;
import com.webvideoplayer.player.entities.MediaMetadata;
import com.webvideoplayer.player.entities.Person;
import com.webvideoplayer.player.entities.Studio;
import com.webvideoplayer.player.entities.Tag;
import com.webvideoplayer.player.repositories.CollectionRepository;
import com.webvideoplayer.player.repositories.FavoriteRepository;
import com.webvideoplayer.player.repositories.PlaylistItemRepository;
import com.webvideoplayer.player.repositories.GenreRepository;
import com.webvideoplayer.player.repositories.MediaItemNfoStatusRepository;
import com.webvideoplayer.player.repositories.MediaItemPersonRepository;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import com.webvideoplayer.player.repositories.MediaItemTagRepository;
import com.webvideoplayer.player.repositories.MediaMetadataRepository;
import com.webvideoplayer.player.repositories.MediaTechnicalInfoRepository;
import com.webvideoplayer.player.repositories.PlaybackProgressRepository;
import com.webvideoplayer.player.repositories.PersonRepository;
import com.webvideoplayer.player.repositories.StudioRepository;
import com.webvideoplayer.player.repositories.TagRepository;
import com.webvideoplayer.player.utils.VideoDurationUtils;
import com.webvideoplayer.player.utils.VideoFolders;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import com.webvideoplayer.player.db.WriteTurns;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.stream.Stream;

@Slf4j
@Service
@RequiredArgsConstructor
public class MediaCatalogSyncService {

    private static final Set<String> VIDEO_EXTENSIONS = Set.of(
            ".mp4", ".mkv", ".avi", ".mov",
            ".webm", ".m4v", ".ts"
    );

    private final CollectionRepository collectionRepository;
    private final MediaItemRepository mediaItemRepository;
    private final MediaMetadataRepository mediaMetadataRepository;
    private final MediaTechnicalInfoRepository mediaTechnicalInfoRepository;
    private final MediaItemPersonRepository mediaItemPersonRepository;
    private final MediaItemTagRepository mediaItemTagRepository;
    private final PlaybackProgressRepository playbackProgressRepository;
    private final WatchProgressRepository watchProgressRepository;
    private final FavoriteRepository favoriteRepository;
    private final PlaylistItemRepository playlistItemRepository;
    private final com.webvideoplayer.player.repositories.LinkedAlbumRepository linkedAlbumRepository;
    private final com.webvideoplayer.player.repositories.DiaryEntryRepository diaryEntryRepository;
    private final com.webvideoplayer.player.repositories.MediaRatingRepository mediaRatingRepository;
    private final com.webvideoplayer.player.repositories.MediaBookmarkRepository mediaBookmarkRepository;
    private final MediaItemNfoStatusRepository mediaItemNfoStatusRepository;

    private final PersonRepository personRepository;
    private final WishlistMemory wishlist;
    private final PersonResolver personResolver;
    private final GenreRepository genreRepository;
    private final StudioRepository studioRepository;
    private final TagRepository tagRepository;

    private final VideoScannerService videoScannerService;
    private final VideoThumbnailService videoThumbnails;
    private final PlatformTransactionManager transactions;
    private final WriteTurns turns;

    public void synchronizeCollection(String collectionId) throws IOException {
        synchronizeCollection(collectionId, (processed, total) -> {});
    }

    /**
     * Saves one movie folder at a time. One transaction for the whole scan would hold the
     * database for minutes, and nobody else could save anything meanwhile.
     */
    public void synchronizeCollection(
            String collectionId,
            BiConsumer<Integer, Integer> progressCallback
    ) throws IOException {

        Collection collection = collectionRepository.findById(collectionId)
                .orElseThrow(() ->
                        new IllegalArgumentException(
                                "Collection not found: " + collectionId
                        )
                );

        Path collectionPath = Path.of(collection.getFolder())
                .toAbsolutePath()
                .normalize();

        if (!Files.isDirectory(collectionPath)
                || !Files.isReadable(collectionPath)) {
            throw new IOException(
                    "Collection folder is unavailable: " + collectionPath
            );
        }

        switch (collection.kind()) {
            case MOVIES -> synchronizeMovies(collection, collectionPath, progressCallback);
            case VIDEOS -> synchronizeVideos(collection, collectionPath, progressCallback);
            // A kind this version does not know is left exactly as it is.
            case UNKNOWN -> log.warn("Collection {} is of an unknown kind, not scanned", collectionId);
        }
    }

    private void synchronizeMovies(
            Collection collection,
            Path collectionPath,
            BiConsumer<Integer, Integer> progressCallback
    ) throws IOException {

        String collectionId = collection.getId();

        List<MediaItem> existingItems =
                mediaItemRepository.findByCollection_IdOrderByTitleAsc(
                        collectionId
                );

        Map<String, MediaItem> existingByPath = new HashMap<>();

        for (MediaItem item : existingItems) {
            existingByPath.put(
                    normalizeRelativePath(item.getRelativePath()),
                    item
            );
        }

        Set<String> discoveredPaths = new HashSet<>();
        boolean scanComplete = true;

        List<Path> movieFolders;

        try (Stream<Path> stream = Files.list(collectionPath)) {
            movieFolders = stream
                    .filter(Files::isDirectory)
                    .sorted()
                    .toList();
        }

        int totalFolders = movieFolders.size();
        int processedFolders = 0;

        progressCallback.accept(0, totalFolders);

        for (Path movieFolder : movieFolders) {
            try {
                Path videoFile = findVideoFile(movieFolder);

                // Ignore folders without a supported video file.
                if (videoFile == null) {
                    continue;
                }

                String relativePath = normalizeRelativePath(
                        collectionPath.relativize(videoFile).toString()
                );

                discoveredPaths.add(relativePath);

                MediaItem known = existingByPath.get(relativePath);
                boolean newItem = known == null;

                FileTime fileTime = Files.getLastModifiedTime(videoFile);

                Instant modifiedAt = fileTime.toInstant();
                long fileSize = Files.size(videoFile);

                boolean videoChanged =
                        newItem
                                || known.getLastModifiedAt() == null
                                || known.getFileSizeBytes() == null
                                || !known.getLastModifiedAt().equals(modifiedAt)
                                || known.getFileSizeBytes() != fileSize;

                VideoMetadata metadata = null;

                /*
                 * Metadata import is deliberately limited to newly
                 * discovered movies.
                 *
                 * Existing SQLite metadata is authoritative during an
                 * ordinary collection sync. Changes to an existing NFO
                 * must be imported through an explicit re-import action.
                 * A movie without an NFO is still indexed.
                 */
                if (newItem
                        && videoScannerService.hasNfoFile(
                        collectionPath,
                        movieFolder
                )) {

                    metadata = videoScannerService.getVideoMetadata(
                            collectionPath,
                            movieFolder
                    );

                    if (metadata != null) {
                        metadata.setCollectionId(collection.getId());
                    }
                }

                // Read before taking a turn, as it can be slow.
                Long durationSeconds = null;
                boolean durationFailed = false;

                if (videoChanged || known.getDurationSeconds() == null) {
                    try {
                        double duration =
                                VideoDurationUtils.getDuration(videoFile);

                        if (Double.isFinite(duration) && duration > 0) {
                            durationSeconds = Math.round(duration);
                        }
                    } catch (IOException e) {
                        // The movie is still listed, without its length. The scan counts
                        // as incomplete, so it removes nothing.
                        durationFailed = true;
                        scanComplete = false;

                        System.err.println(
                                "Could not read the length of " + videoFile + ": "
                                        + e.getMessage()
                        );
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();

                        throw new IOException(
                                "Video duration detection was interrupted: "
                                        + videoFile,
                                e
                        );
                    }
                }

                VideoMetadata found = metadata;
                Long seconds = durationSeconds;
                // A changed file whose length could not be read is looked at again next time.
                boolean keepOldStamp = durationFailed && !newItem;

                boolean stillThere = write(collectionId, () -> {
                    MediaItem item;

                    if (newItem) {
                        item = new MediaItem();
                        item.setCollection(collection);
                        item.setRelativePath(relativePath);
                        item.setTitle(resolveTitle(found, movieFolder));
                    } else {
                        // Read again: it may have been edited since the scan began.
                        // Its title is never replaced from the NFO.
                        item = mediaItemRepository.findById(known.getId())
                                .orElse(null);

                        if (item == null) {
                            return;
                        }
                    }

                    if (!keepOldStamp) {
                        item.setFileSizeBytes(fileSize);
                        item.setLastModifiedAt(modifiedAt);
                    }
                    item.setLastScannedAt(Instant.now());

                    if (seconds != null) {
                        item.setDurationSeconds(seconds);
                    }

                    item = mediaItemRepository.save(item);

                    /*
                     * This is the only automatic NFO-to-SQLite import path.
                     * Existing movies are intentionally excluded.
                     */
                    if (newItem && found != null) {
                        synchronizeMetadata(item, found);
                    }
                });

                if (!stillThere) {
                    return;
                }

            } catch (IOException e) {
                if (Thread.currentThread().isInterrupted()) {
                    throw e;
                }

                scanComplete = false;

                System.err.println(
                        "Could not scan " + movieFolder + ": "
                                + e.getMessage()
                );

            } finally {
                processedFolders++;

                progressCallback.accept(
                        processedFolders,
                        totalFolders
                );
            }
        }

        /*
         * Only skip cleanup when scanning was incomplete.
         *
         * A successfully completed scan with zero discovered videos is valid.
         * In that case, stale database entries must be deleted.
         */
        if (!scanComplete) {
            return;
        }

        List<String> gone = existingItems.stream()
                .filter(existing -> !discoveredPaths.contains(
                        normalizeRelativePath(existing.getRelativePath())))
                .map(MediaItem::getId)
                .toList();

        if (!gone.isEmpty()) {
            write(collectionId, () -> gone.forEach(id ->
                    mediaItemRepository.findById(id)
                            .ifPresent(this::deleteIndexedItem)));
        }
    }

    /**
     * A videos collection lists every video file in the folder and its sub-folders. No NFO is
     * read, and a title once saved is never replaced by a scan.
     */
    private void synchronizeVideos(
            Collection collection,
            Path root,
            BiConsumer<Integer, Integer> progressCallback
    ) throws IOException {

        String collectionId = collection.getId();
        VideoFolders.Scan scan = VideoFolders.scan(root);

        Map<String, MediaItem> known = new HashMap<>();
        for (MediaItem item : mediaItemRepository.findByCollection_IdOrderByTitleAsc(collectionId)) {
            known.put(normalizeRelativePath(item.getRelativePath()), item);
        }

        Map<String, Path> found = new LinkedHashMap<>();
        for (Path video : scan.videos()) {
            found.put(normalizeRelativePath(root.relativize(video).toString()), video);
        }

        relocateMovedVideos(collectionId, root, known, found);

        boolean complete = scan.complete();
        int processed = 0;
        progressCallback.accept(0, found.size());

        for (Map.Entry<String, Path> entry : found.entrySet()) {
            Path video = entry.getValue();

            try {
                saveVideo(collection, entry.getKey(), video, known.get(entry.getKey()));
            } catch (IOException e) {
                if (Thread.currentThread().isInterrupted()) {
                    throw e;
                }
                complete = false;
                log.warn("Could not scan {}: {}", video, e.getMessage());
            }

            progressCallback.accept(++processed, found.size());
        }

        // An incomplete or empty-looking folder is no proof that anything was deleted.
        if (!complete || found.isEmpty()) {
            return;
        }

        List<String> gone = known.entrySet().stream()
                .filter(entry -> !found.containsKey(entry.getKey()))
                .filter(entry -> Files.notExists(root.resolve(entry.getKey())))
                .map(entry -> entry.getValue().getId())
                .toList();

        if (!gone.isEmpty()) {
            write(collectionId, () -> gone.forEach(id ->
                    mediaItemRepository.findById(id).ifPresent(this::deleteIndexedItem)));
        }
    }

    /**
     * A file that was renamed or moved keeps its record, so its title, progress and favourite
     * stay. It is recognised by size and date, and only when exactly one of each matches.
     */
    private void relocateMovedVideos(
            String collectionId,
            Path root,
            Map<String, MediaItem> known,
            Map<String, Path> found
    ) throws IOException {

        Map<String, List<String>> missing = new HashMap<>();
        for (Map.Entry<String, MediaItem> entry : known.entrySet()) {
            MediaItem item = entry.getValue();
            if (!found.containsKey(entry.getKey())
                    && Files.notExists(root.resolve(entry.getKey()))
                    && item.getFileSizeBytes() != null
                    && item.getLastModifiedAt() != null) {
                missing.computeIfAbsent(
                        stamp(item.getFileSizeBytes(), item.getLastModifiedAt()),
                        key -> new ArrayList<>()).add(entry.getKey());
            }
        }

        if (missing.isEmpty()) {
            return;
        }

        Map<String, List<String>> added = new HashMap<>();
        for (Map.Entry<String, Path> entry : found.entrySet()) {
            if (!known.containsKey(entry.getKey())) {
                Path video = entry.getValue();
                added.computeIfAbsent(
                        stamp(Files.size(video), Files.getLastModifiedTime(video).toInstant()),
                        key -> new ArrayList<>()).add(entry.getKey());
            }
        }

        for (Map.Entry<String, List<String>> entry : missing.entrySet()) {
            List<String> to = added.getOrDefault(entry.getKey(), List.of());
            if (entry.getValue().size() != 1 || to.size() != 1) {
                continue;
            }

            String oldPath = entry.getValue().getFirst();
            String newPath = to.getFirst();
            String id = known.get(oldPath).getId();

            write(collectionId, () -> mediaItemRepository.findById(id).ifPresent(item -> {
                // A title that still comes from the old file name follows the new one.
                if (item.getTitle().equals(VideoFolders.titleFor(fileName(oldPath)))) {
                    item.setTitle(VideoFolders.titleFor(fileName(newPath)));
                }
                item.setRelativePath(newPath);
                mediaItemRepository.save(item);
            }));

            videoThumbnails.follow(root.resolve(oldPath), root.resolve(newPath));

            mediaItemRepository.findById(id).ifPresent(item -> {
                known.remove(oldPath);
                known.put(newPath, item);
            });
        }
    }

    private void saveVideo(
            Collection collection,
            String relativePath,
            Path video,
            MediaItem known
    ) throws IOException {

        Instant modifiedAt = Files.getLastModifiedTime(video).toInstant();
        long fileSize = Files.size(video);

        boolean changed = known == null
                || known.getLastModifiedAt() == null
                || known.getFileSizeBytes() == null
                || known.getFileSizeBytes() != fileSize
                || !stamp(fileSize, known.getLastModifiedAt()).equals(stamp(fileSize, modifiedAt));

        if (!changed && known.getDurationSeconds() != null) {
            return;
        }

        Long seconds = null;
        try {
            double duration = VideoDurationUtils.getDuration(video);
            if (Double.isFinite(duration) && duration > 0) {
                seconds = Math.round(duration);
            }
        } catch (IOException e) {
            // Listed without a length, and read again at the next scan.
            log.warn("Could not read the length of {}: {}", video, e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Video duration detection was interrupted: " + video, e);
        }

        Long length = seconds;

        write(collection.getId(), () -> {
            MediaItem item;
            if (known == null) {
                item = new MediaItem();
                item.setCollection(collection);
                item.setRelativePath(relativePath);
                item.setTitle(VideoFolders.titleFor(fileName(relativePath)));
            } else {
                item = mediaItemRepository.findById(known.getId()).orElse(null);
                if (item == null) {
                    return;
                }
            }
            item.setFileSizeBytes(fileSize);
            item.setLastModifiedAt(modifiedAt);
            item.setLastScannedAt(Instant.now());
            if (length != null) {
                item.setDurationSeconds(length);
            }
            mediaItemRepository.save(item);
        });
    }

    private static String stamp(long size, Instant modifiedAt) {
        return size + "@" + modifiedAt.toEpochMilli();
    }

    private static String fileName(String relativePath) {
        return relativePath.substring(relativePath.lastIndexOf('/') + 1);
    }

    /**
     * One transaction, in turn with other writers. False, with nothing written, when the
     * collection has been removed since the scan began.
     */
    private boolean write(String collectionId, Runnable work) {
        for (int attempt = 1; ; attempt++) {
            turns.take();

            try {
                return Boolean.TRUE.equals(
                        new TransactionTemplate(transactions).execute(status -> {
                            if (!collectionRepository.existsById(collectionId)) {
                                return false;
                            }

                            work.run();
                            return true;
                        }));
            } catch (RuntimeException e) {
                // A writer outside the turns got there first; the attempt was rolled back.
                if (attempt >= 20 || !isBusy(e)) {
                    throw e;
                }
            } finally {
                turns.release();
            }

            try {
                Thread.sleep(250);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Collection scan was interrupted", e);
            }
        }
    }

    private static boolean isBusy(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (String.valueOf(cause.getMessage()).contains("SQLITE_BUSY")) {
                return true;
            }
        }

        return false;
    }

    private void synchronizeMetadata(
            MediaItem item,
            VideoMetadata source
    ) {

        if (source == null) {
            return;
        }

        MediaMetadata metadata = mediaMetadataRepository
                .findByMediaItem_Id(item.getId())
                .orElseGet(() -> {
                    MediaMetadata created = new MediaMetadata();
                    created.setMediaItem(item);
                    return created;
                });

        metadata.setOriginalTitle(source.getOriginalTitle());
        metadata.setSortTitle(source.getSortTitle());
        metadata.setPlot(source.getPlot());
        metadata.setOutline(source.getOutline());
        metadata.setYear(source.getYear());
        metadata.setPremiered(source.getPremiered());
        metadata.setReleaseDate(source.getReleaseDate());
        metadata.setRuntimeMinutes(source.getRuntime());
        metadata.setCountry(source.getCountry());
        metadata.setOriginalCountry(source.getOriginalCountry());
        metadata.setLanguage(source.getLanguage());
        metadata.setMpaa(source.getMpaa());
        metadata.setWebsite(source.getWebsite());

        if (source.getExtra() != null) {
            metadata.getExtra().clear();
            metadata.getExtra().addAll(source.getExtra());
        }

        // Genres: resolve DTO names to persistent database entities.
        Map<String, Genre> genres = new LinkedHashMap<>();

        if (source.getGenres() != null) {
            for (GenreDTO genreDTO : source.getGenres()) {
                if (genreDTO == null || !hasText(genreDTO.getName())) {
                    continue;
                }

                String name = genreDTO.getName().trim();

                genres.put(
                        normalizeName(name),
                        getOrCreateGenre(name)
                );
            }
        }

        metadata.setGenres(new HashSet<>(genres.values()));

        // Studios: include both singular and plural fields.
        Map<String, Studio> studios = new LinkedHashMap<>();

        addStudio(studios, source.getStudio());

        if (source.getStudios() != null) {
            for (StudioDTO studioDTO : source.getStudios()) {
                addStudio(studios, studioDTO);
            }
        }

        metadata.setStudios(new HashSet<>(studios.values()));

        mediaMetadataRepository.save(metadata);

        // Rebuild people relationships from the imported metadata.
        mediaItemPersonRepository.deleteByMediaItem_Id(item.getId());

        List<MediaItemPerson> people = new ArrayList<>();

        addPeople(people, item, source.getDirectors(), "DIRECTOR");
        addPeople(people, item, source.getWriters(), "WRITER");

        if (source.getActors() != null) {
            for (ActorDTO actor : source.getActors()) {
                if (actor == null || !hasText(actor.getName())) {
                    continue;
                }

                MediaItemPerson link = new MediaItemPerson();
                link.setMediaItem(item);
                link.setPerson(getOrCreatePerson(actor.getName()));
                link.setRole("ACTOR");
                link.setCharacterName(trimToNull(actor.getRole()));

                people.add(link);
            }
        }

        mediaItemPersonRepository.saveAll(people);

        // Rebuild tag relationships without duplicating global Tag records.
        mediaItemTagRepository.deleteByMediaItem_Id(item.getId());

        Map<String, Tag> tags = new LinkedHashMap<>();

        if (source.getTags() != null) {
            for (TagDTO tagDTO : source.getTags()) {
                if (tagDTO == null || !hasText(tagDTO.getName())) {
                    continue;
                }

                String name = tagDTO.getName().trim();

                tags.put(
                        normalizeName(name),
                        getOrCreateTag(name)
                );
            }
        }

        List<MediaItemTag> tagLinks = new ArrayList<>();

        for (Tag tag : tags.values()) {
            MediaItemTag link = new MediaItemTag();
            link.setMediaItem(item);
            link.setTag(tag);
            tagLinks.add(link);
        }

        mediaItemTagRepository.saveAll(tagLinks);
    }

    private void addPeople(
            List<MediaItemPerson> target,
            MediaItem item,
            List<PersonDTO> peopleDTOs,
            String role
    ) {

        if (peopleDTOs == null) {
            return;
        }

        Map<String, Person> uniquePeople = new LinkedHashMap<>();

        for (PersonDTO personDTO : peopleDTOs) {
            if (personDTO == null || !hasText(personDTO.getName())) {
                continue;
            }

            String name = personDTO.getName().trim();

            uniquePeople.put(
                    normalizeName(name),
                    getOrCreatePerson(name)
            );
        }

        for (Person person : uniquePeople.values()) {
            MediaItemPerson link = new MediaItemPerson();
            link.setMediaItem(item);
            link.setPerson(person);
            link.setRole(role);
            target.add(link);
        }
    }

    private void addStudio(
            Map<String, Studio> studios,
            StudioDTO studioDTO
    ) {

        if (studioDTO == null || !hasText(studioDTO.getName())) {
            return;
        }

        String name = studioDTO.getName().trim();

        studios.put(
                normalizeName(name),
                getOrCreateStudio(name)
        );
    }

    private Person getOrCreatePerson(String name) {
        String displayName = name.trim();
        String normalized = normalizeName(displayName);

        return personResolver.find(normalized)
                .orElseGet(() -> {
                    Person person = new Person();
                    person.setName(displayName);
                    person.setNormalizedName(normalized);
                    return personRepository.save(person);
                });
    }

    private Genre getOrCreateGenre(String name) {
        String displayName = name.trim();
        String normalized = normalizeName(displayName);

        return genreRepository.findByNormalizedName(normalized)
                .orElseGet(() -> {
                    Genre genre = new Genre();
                    genre.setName(displayName);
                    genre.setNormalizedName(normalized);
                    return genreRepository.save(genre);
                });
    }

    private Studio getOrCreateStudio(String name) {
        String displayName = name.trim();
        String normalized = normalizeName(displayName);

        return studioRepository.findByNormalizedName(normalized)
                .orElseGet(() -> {
                    Studio studio = new Studio();
                    studio.setName(displayName);
                    studio.setNormalizedName(normalized);
                    return studioRepository.save(studio);
                });
    }

    private Tag getOrCreateTag(String name) {
        String displayName = name.trim();
        String normalized = normalizeName(displayName);

        return tagRepository.findByNormalizedName(normalized)
                .orElseGet(() -> {
                    Tag tag = new Tag();
                    tag.setName(displayName);
                    tag.setNormalizedName(normalized);
                    return tagRepository.save(tag);
                });
    }

    private void deleteIndexedItem(MediaItem item) {

        String itemId = item.getId();
        wishlist.beforeRemoval(item);

        playbackProgressRepository.deleteByMediaItem_Id(itemId);
        watchProgressRepository.deleteByMediaItem_Id(itemId);
        favoriteRepository.deleteByMediaItem_Id(itemId);
        playlistItemRepository.deleteByMediaItem_Id(itemId);
        linkedAlbumRepository.deleteByMediaItemId(itemId);
        diaryEntryRepository.deleteByMediaItem_Id(itemId);
        mediaRatingRepository.deleteByMediaItem_Id(itemId);
        mediaBookmarkRepository.deleteByMediaItem_Id(itemId);

        mediaTechnicalInfoRepository.deleteByMediaItem_Id(itemId);

        mediaItemPersonRepository.deleteByMediaItem_Id(itemId);
        mediaItemTagRepository.deleteByMediaItem_Id(itemId);

        // Remove the NFO status record before deleting the media item.
        // The actual NFO file and movie folder remain untouched.
        mediaItemNfoStatusRepository.deleteByMediaItem_Id(itemId);

        mediaMetadataRepository.findByMediaItem_Id(itemId)
                .ifPresent(mediaMetadataRepository::delete);

        mediaItemRepository.delete(item);
    }

    private Path findVideoFile(Path movieFolder) throws IOException {

        List<Path> videos;

        try (Stream<Path> stream = Files.list(movieFolder)) {
            videos = stream
                    .filter(Files::isRegularFile)
                    .filter(this::isVideoFile)
                    .toList();
        }

        if (videos.isEmpty()) {
            return null;
        }

        String folderName = movieFolder.getFileName().toString();

        for (Path video : videos) {
            String fileName = video.getFileName().toString();
            int extensionIndex = fileName.lastIndexOf('.');

            if (extensionIndex <= 0) {
                continue;
            }

            String baseName = fileName.substring(0, extensionIndex);

            if (baseName.equalsIgnoreCase(folderName)) {
                return video;
            }
        }

        if (videos.size() == 1) {
            return videos.get(0);
        }

        throw new IOException(
                "Multiple video files found without a matching filename in "
                        + movieFolder
        );
    }

    private boolean isVideoFile(Path path) {
        String fileName = path.getFileName()
                .toString()
                .toLowerCase(Locale.ROOT);

        return VIDEO_EXTENSIONS.stream().anyMatch(fileName::endsWith);
    }

    private String resolveTitle(
            VideoMetadata metadata,
            Path movieFolder
    ) {

        if (metadata != null && hasText(metadata.getTitle())) {
            return metadata.getTitle().trim();
        }

        return movieFolder.getFileName().toString();
    }

    private String normalizeRelativePath(String path) {
        return path.replace('\\', '/');
    }

    private String normalizeName(String name) {
        return name.trim().toLowerCase(Locale.ROOT);
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private String trimToNull(String value) {
        return hasText(value) ? value.trim() : null;
    }
}