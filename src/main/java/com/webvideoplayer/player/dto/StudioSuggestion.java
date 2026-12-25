package com.webvideoplayer.player.dto;

/** A null image means the studio has no banner; a null position, the default framing. */
public record StudioSuggestion(
        String id,
        String name,
        String imageUrl,
        Integer imagePositionX,
        Integer imagePositionY
) {
}
