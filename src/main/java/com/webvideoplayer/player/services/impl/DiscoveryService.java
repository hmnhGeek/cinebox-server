package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.dto.ActorBrowseDTO;
import com.webvideoplayer.player.dto.VideoMetadata;
import com.webvideoplayer.player.entities.Collection;
import com.webvideoplayer.player.entities.MediaItem;
import com.webvideoplayer.player.entities.Person;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class DiscoveryService {

    private final ActorDirectory actorDirectory;
    private final MediaItemRepository mediaItemRepository;
    private final CollectionService collectionService;

    /**
     * Returns all distinct actors associated with available collections.
     */
    public Page<ActorBrowseDTO> getAllActors(Pageable pageable) {
        return getAllActors(null, false, pageable);
    }

    /**
     * Returns distinct actors, optionally filtered by name and
     * the presence of a stored profile-image path.
     *
     * Filtering is performed by the repository before pagination,
     * ensuring that page totals reflect the applied filters.
     */
    public Page<ActorBrowseDTO> getAllActors(
            String query,
            boolean hasProfileImage,
            Pageable pageable
    ) {
        Page<Person> people = actorDirectory.find(
                // People tagged only in personal videos are not listed among film actors.
                query,
                collectionService.getMovieCollections().stream().map(c -> c.getId()).toList(),
                hasProfileImage, pageable);

        return people.map(person -> new ActorBrowseDTO(
                person.getId(),
                person.getName(),
                "/api/v1/people/"
                        + person.getId()
                        + "/profile/image"
        ));
    }

    public Page<VideoMetadata> getVideosByTag(
            String tagId,
            Pageable pageable
    ) {
        List<String> collectionIds = getAvailableCollectionIds();

        if (collectionIds.isEmpty()) {
            return Page.empty(pageable);
        }

        Page<MediaItem> videos = mediaItemRepository.findVideosByTag(
                tagId,
                collectionIds,
                pageable
        );

        return mapToVideoMetadata(videos);
    }

    public Page<VideoMetadata> getVideosByGenre(
            String genreId,
            Pageable pageable
    ) {
        List<String> collectionIds = getAvailableCollectionIds();

        if (collectionIds.isEmpty()) {
            return Page.empty(pageable);
        }

        Page<MediaItem> videos = mediaItemRepository.findVideosByGenre(
                genreId,
                collectionIds,
                pageable
        );

        return mapToVideoMetadata(videos);
    }

    public Page<VideoMetadata> getVideosByActor(
            String personId,
            Pageable pageable
    ) {
        List<String> collectionIds = getAvailableCollectionIds();

        if (collectionIds.isEmpty()) {
            return Page.empty(pageable);
        }

        Page<MediaItem> videos = mediaItemRepository.findVideosByActor(
                personId,
                collectionIds,
                pageable
        );

        return mapToVideoMetadata(videos);
    }

    public Page<VideoMetadata> getVideosByDirector(
            String personId,
            Pageable pageable
    ) {
        List<String> collectionIds = getAvailableCollectionIds();

        if (collectionIds.isEmpty()) {
            return Page.empty(pageable);
        }

        Page<MediaItem> videos = mediaItemRepository.findVideosByDirector(
                personId,
                collectionIds,
                pageable
        );

        return mapToVideoMetadata(videos);
    }

    public Page<VideoMetadata> getVideosByStudio(
            String studioId,
            Pageable pageable
    ) {
        List<String> collectionIds = getAvailableCollectionIds();

        if (collectionIds.isEmpty()) {
            return Page.empty(pageable);
        }

        Page<MediaItem> videos = mediaItemRepository.findVideosByStudio(
                studioId,
                collectionIds,
                pageable
        );

        return mapToVideoMetadata(videos);
    }

    private Page<VideoMetadata> mapToVideoMetadata(
            Page<MediaItem> videos
    ) {
        return collectionService.mapToVideoMetadata(videos);
    }

    private List<String> getAvailableCollectionIds() {
        return collectionService.getAllCollections()
                .stream()
                .map(Collection::getId)
                .distinct()
                .toList();
    }
}