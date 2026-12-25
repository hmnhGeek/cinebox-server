package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.auth.CurrentUser;
import com.webvideoplayer.player.dto.FavoriteCollectionDTO;
import com.webvideoplayer.player.dto.FavoriteDTO;
import com.webvideoplayer.player.dto.FavoriteStatusDTO;
import com.webvideoplayer.player.entities.Favorite;
import com.webvideoplayer.player.entities.Genre;
import com.webvideoplayer.player.entities.MediaItem;
import com.webvideoplayer.player.entities.MediaMetadata;
import com.webvideoplayer.player.repositories.FavoriteRepository;
import com.webvideoplayer.player.repositories.MediaItemRepository;
import com.webvideoplayer.player.repositories.MediaMetadataRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Favourites: a personal, per-owner list of movies.
 *
 * <p>Only the database row is stored. Movie files, folders and NFO files are
 * never touched. Movies whose collection is unavailable (for example a locked
 * folder) are left out of the list but keep their favourite, so it returns
 * when the folder does.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class FavoriteService {

    private static final String THUMBNAIL_URL =
            "/api/v1/collections/thumbnail?mediaItemId=";

    private static final String POSTER_URL =
            "/api/v1/collections/poster?mediaItemId=";

    private static final int MAX_GENRES = 3;

    private final FavoriteRepository favoriteRepository;
    private final MediaItemRepository mediaItemRepository;
    private final MediaMetadataRepository mediaMetadataRepository;
    private final CollectionService collectionService;
    private final CurrentUser currentUser;

    @Transactional(readOnly = true)
    public Page<FavoriteDTO> list(Pageable pageable) {
        return list(pageable, null, null);
    }

    /** As {@link #list(Pageable)}, optionally for one collection or one kind of collection. */
    @Transactional(readOnly = true)
    public Page<FavoriteDTO> list(Pageable pageable, String collectionId, String type) {

        Set<String> ofType = type == null || type.isBlank()
                ? null
                : collectionService.getAllCollections()
                        .stream()
                        .filter(collection -> collection.kind().name().equalsIgnoreCase(type))
                        .map(com.webvideoplayer.player.entities.Collection::getId)
                        .collect(Collectors.toSet());


        List<String> availableCollectionIds =
                collectionService.getAvailableCollectionIds()
                        .stream()
                        .filter(id -> collectionId == null
                                || collectionId.isBlank()
                                || id.equals(collectionId))
                        .filter(id -> ofType == null || ofType.contains(id))
                        .toList();

        if (availableCollectionIds.isEmpty()) {
            return Page.empty(pageable);
        }

        Page<Favorite> page = favoriteRepository
                .findByOwnerIdAndMediaItem_Collection_IdInOrderByCreatedAtDesc(
                        currentUser.id(),
                        availableCollectionIds,
                        pageable
                );

        Map<String, MediaMetadata> metadataByItem = mediaMetadataRepository
                .findAllByMediaItem_IdIn(
                        page.getContent().stream()
                                .map(f -> f.getMediaItem().getId())
                                .toList()
                )
                .stream()
                .collect(Collectors.toMap(
                        m -> m.getMediaItem().getId(),
                        Function.identity(),
                        (first, second) -> first
                ));

        return page.map(favorite -> toDTO(
                favorite,
                metadataByItem.get(favorite.getMediaItem().getId())
        ));
    }

    /** The available collections that hold favourites, with how many. */
    @Transactional(readOnly = true)
    public List<FavoriteCollectionDTO> collections() {
        Map<String, Long> counts = favoriteRepository
                .countPerCollectionByOwnerId(currentUser.id())
                .stream()
                .collect(Collectors.toMap(
                        row -> (String) row[0],
                        row -> (Long) row[1]
                ));

        return collectionService.getAllCollections()
                .stream()
                .map(collection -> new FavoriteCollectionDTO(
                        collection.getId(),
                        collection.getTitle(),
                        counts.getOrDefault(collection.getId(), 0L),
                        collection.kind().name()
                ))
                .filter(entry -> entry.count() > 0)
                .sorted(Comparator.comparing(
                        FavoriteCollectionDTO::name,
                        String.CASE_INSENSITIVE_ORDER
                ))
                .toList();
    }

    /** Every favourite id of the current owner, so cards can show hearts. */
    @Transactional(readOnly = true)
    public List<String> listIds() {
        return favoriteRepository.findMediaItemIdsByOwnerId(currentUser.id());
    }

    @Transactional(readOnly = true)
    public FavoriteStatusDTO status(String mediaItemId) {
        return new FavoriteStatusDTO(
                mediaItemId,
                favoriteRepository.existsByOwnerIdAndMediaItem_Id(
                        currentUser.id(),
                        mediaItemId
                )
        );
    }

    /** Adds a favourite. Adding one that already exists changes nothing. */
    public FavoriteStatusDTO add(String mediaItemId) {

        MediaItem mediaItem = mediaItemRepository
                .findById(mediaItemId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Media item not found."
                ));

        String owner = currentUser.id();

        if (!favoriteRepository.existsByOwnerIdAndMediaItem_Id(
                owner,
                mediaItemId
        )) {
            Favorite favorite = new Favorite();
            favorite.setOwnerId(owner);
            favorite.setMediaItem(mediaItem);
            favoriteRepository.save(favorite);
        }

        return new FavoriteStatusDTO(mediaItemId, true);
    }

    /** Removes a favourite. Removing one that does not exist is fine. */
    public FavoriteStatusDTO remove(String mediaItemId) {

        favoriteRepository.deleteByOwnerIdAndMediaItem_Id(
                currentUser.id(),
                mediaItemId
        );

        return new FavoriteStatusDTO(mediaItemId, false);
    }

    private FavoriteDTO toDTO(Favorite favorite, MediaMetadata metadata) {

        MediaItem item = favorite.getMediaItem();

        List<String> genres = metadata == null
                ? List.of()
                : metadata.getGenres().stream()
                .map(Genre::getName)
                .sorted(Comparator.naturalOrder())
                .limit(MAX_GENRES)
                .toList();

        return new FavoriteDTO(
                item.getId(),
                item.getTitle(),
                item.getCollection().getId(),
                metadata == null ? null : metadata.getYear(),
                metadata == null ? null : metadata.getRuntimeMinutes(),
                genres,
                (item.getCollection().kind().hasFolderPerMovie() ? POSTER_URL : THUMBNAIL_URL)
                        + item.getId(),
                THUMBNAIL_URL + item.getId(),
                favorite.getCreatedAt()
        );
    }
}
