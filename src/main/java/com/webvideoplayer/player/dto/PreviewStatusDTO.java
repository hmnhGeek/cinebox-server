package com.webvideoplayer.player.dto;

import java.util.List;

/**
 * Preview generation status for one collection.
 *
 * <p>{@code state} is one of IDLE, QUEUED, RUNNING, CANCELLING, COMPLETED,
 * CANCELLED or FAILED. The coverage numbers always describe the folders on
 * disk, so they stay correct after a restart.</p>
 */
public record PreviewStatusDTO(
        String collectionId,
        String state,
        boolean active,
        int totalMovies,
        int withPreview,
        int missing,
        int unavailable,
        int toCreate,
        int created,
        int failed,
        int percent,
        int maxConcurrent,
        Long startedAt,
        Long finishedAt,
        String message,
        List<RunningItem> running,
        List<String> queuedIds,
        List<Failure> failures
) {

    public record RunningItem(String mediaItemId, String title, int percent) {
    }

    public record Failure(String mediaItemId, String title, String reason) {
    }
}
