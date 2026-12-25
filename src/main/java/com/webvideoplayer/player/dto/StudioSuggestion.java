package com.webvideoplayer.player.dto;

/** A null image means no thumbnail was uploaded for the studio. */
public record StudioSuggestion(
        String id,
        String name,
        String imageUrl
) {
}
