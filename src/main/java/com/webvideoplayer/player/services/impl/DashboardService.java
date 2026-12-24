package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.auth.CurrentUser;
import com.webvideoplayer.player.dto.CatalogSyncProgress;
import com.webvideoplayer.player.dto.DashboardDTO;
import com.webvideoplayer.player.dto.DashboardDTO.CollectionSummary;
import com.webvideoplayer.player.dto.DashboardDTO.MovieSummary;
import com.webvideoplayer.player.entities.Collection;
import com.webvideoplayer.player.entities.MediaItem;
import com.webvideoplayer.player.enums.CollectionType;
import com.webvideoplayer.player.repositories.DashboardRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class DashboardService {

    static final int RECENTLY_ADDED_LIMIT = 6;
    static final int MISSING_METADATA_LIMIT = 20;

    private final CollectionService collectionService;
    private final DashboardRepository dashboardRepository;
    private final CurrentUser currentUser;

    public DashboardDTO getDashboard() {
        // Availability is checked once, so every number describes the same
        // set of collections and locked folders never contribute anything.
        List<Collection> collections = collectionService.getAllCollections();

        if (collections.isEmpty()) {
            return DashboardDTO.empty();
        }

        // Every collection is listed, for syncing; the numbers count films only.
        List<String> films = collections.stream()
                .filter(collection -> collection.kind().hasFilmFeatures())
                .map(Collection::getId)
                .toList();
        List<String> ids = films.isEmpty() ? List.of("") : films;

        Instant lastScannedAt = dashboardRepository
                .findLastScanned(ids, PageRequest.of(0, 1))
                .stream()
                .findFirst()
                .map(MediaItem::getLastScannedAt)
                .orElse(null);

        List<MovieSummary> recentlyAdded = dashboardRepository
                .findRecentlyAdded(ids, PageRequest.of(0, RECENTLY_ADDED_LIMIT))
                .stream()
                .map(DashboardService::toSummary)
                .toList();

        Page<MediaItem> withoutMetadata = dashboardRepository
                .findWithoutMetadata(ids, PageRequest.of(0, MISSING_METADATA_LIMIT));

        return new DashboardDTO(
                dashboardRepository.countMovies(ids),
                dashboardRepository.sumRuntimeSeconds(ids),
                dashboardRepository.sumFileSizeBytes(ids),
                dashboardRepository.countWatched(ids, currentUser.id()),
                lastScannedAt,
                collections.stream().map(this::toSummary).toList(),
                recentlyAdded,
                withoutMetadata.getTotalElements(),
                withoutMetadata.stream().map(DashboardService::toSummary).toList(),
                videoSummary(collections)
        );
    }

    private DashboardDTO.VideoSummary videoSummary(List<Collection> collections) {
        List<String> ids = collections.stream()
                .filter(collection -> collection.kind() == CollectionType.VIDEOS)
                .map(Collection::getId)
                .toList();

        if (ids.isEmpty()) {
            return DashboardDTO.VideoSummary.none();
        }

        return new DashboardDTO.VideoSummary(
                ids.size(),
                dashboardRepository.countMovies(ids),
                dashboardRepository.sumRuntimeSeconds(ids),
                dashboardRepository.sumFileSizeBytes(ids),
                dashboardRepository.countWatched(ids, currentUser.id()));
    }

    private CollectionSummary toSummary(Collection collection) {
        CatalogSyncProgress progress =
                collectionService.getCatalogSyncProgress(collection.getId());

        return new CollectionSummary(
                collection.getId(),
                collection.getTitle(),
                progress.status(),
                progress.percentage()
        );
    }

    private static MovieSummary toSummary(MediaItem item) {
        return new MovieSummary(
                item.getId(),
                item.getCollection().getId(),
                item.getTitle()
        );
    }
}
