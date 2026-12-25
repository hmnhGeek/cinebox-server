package com.webvideoplayer.player.dto;

/** How far the import of a folder into a studio's banner has got. */
public record StudioImportDTO(
        String studioId,
        String studioName,
        String state,
        int total,
        int done,
        int skipped
) {
}
