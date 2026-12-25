package com.webvideoplayer.player.dto;

import com.webvideoplayer.player.enums.CollectionSyncStatus;

/** The sync of one collection, as its card shows it. */
public record SyncJobDTO(
        String collectionId,
        String title,
        long runId,
        CollectionSyncStatus status,
        Stage stage,
        int percentage,
        int total,
        int failed
) {

    public enum Stage {
        CATALOG,
        TECHNICAL_INFO
    }

    public boolean running() {
        return status == CollectionSyncStatus.QUEUED || status == CollectionSyncStatus.IN_PROGRESS;
    }
}
