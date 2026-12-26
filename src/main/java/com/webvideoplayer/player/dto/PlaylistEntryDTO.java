package com.webvideoplayer.player.dto;

public record PlaylistEntryDTO(String mediaItemId, String collectionId, String title, Integer year,
                               String posterUrl, boolean video) {
}
