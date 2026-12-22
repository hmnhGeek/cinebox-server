package com.webvideoplayer.player.dto;

import java.time.Instant;
import java.util.List;

public record FavoriteDTO(
        String mediaItemId,
        String title,
        String collectionId,
        Integer year,
        Integer runtimeMinutes,
        List<String> genres,
        String posterUrl,
        String thumbnailUrl,
        Instant addedAt
) {
}
