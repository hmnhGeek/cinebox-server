package com.webvideoplayer.player.dto;

import java.time.Instant;
import java.util.List;

/** What the signed-in person has watched, from the collections they can open now. */
public record ProfileSummaryDTO(
        Instant memberSince,
        long watched,
        long inProgress,
        long secondsWatched,
        List<PlaybackProgressDTO> recentlyWatched
) {
}
