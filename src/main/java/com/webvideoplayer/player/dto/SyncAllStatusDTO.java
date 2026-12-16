package com.webvideoplayer.player.dto;

import java.util.List;

/**
 * State of the "sync all collections" job. {@code runId} changes with every
 * run and is 0 until the first one; {@code problems} holds the titles of
 * collections that were skipped or did not finish cleanly.
 */
public record SyncAllStatusDTO(
        long runId,
        boolean running,
        String collectionTitle,
        String label,
        int percent,
        List<String> problems
) {

    public static SyncAllStatusDTO idle() {
        return new SyncAllStatusDTO(0, false, null, null, 0, List.of());
    }
}
