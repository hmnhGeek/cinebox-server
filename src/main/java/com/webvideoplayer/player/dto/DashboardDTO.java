package com.webvideoplayer.player.dto;

import com.webvideoplayer.player.enums.CollectionSyncStatus;

import java.time.Instant;
import java.util.List;

/**
 * Everything the dashboard shows about the library. Only collections whose
 * folders are currently available are included. No file paths are exposed.
 */
public record DashboardDTO(
        long movies,
        long totalRuntimeSeconds,
        long totalSizeBytes,
        long watched,
        Instant lastScannedAt,
        List<CollectionSummary> collections,
        List<MovieSummary> recentlyAdded,
        long missingMetadata,
        List<MovieSummary> missingMetadataMovies,
        VideoSummary videos
) {

    /** Videos collections, counted apart from films. */
    public record VideoSummary(
            int collections,
            long videos,
            long totalRuntimeSeconds,
            long totalSizeBytes,
            long watched
    ) {
        public static VideoSummary none() {
            return new VideoSummary(0, 0, 0, 0, 0);
        }
    }

    public record CollectionSummary(
            String id,
            String title,
            CollectionSyncStatus syncStatus,
            int syncPercent
    ) {
    }

    public record MovieSummary(
            String mediaItemId,
            String collectionId,
            String title
    ) {
    }

    public static DashboardDTO empty() {
        return new DashboardDTO(
                0, 0, 0, 0, null, List.of(), List.of(), 0, List.of(), VideoSummary.none()
        );
    }
}
