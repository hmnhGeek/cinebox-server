package com.webvideoplayer.player.metadata;

/** One match of a search. */
public record SearchResult(
        String id,
        String title,
        String originalTitle,
        Integer year,
        String overview,
        String poster
) {
}
