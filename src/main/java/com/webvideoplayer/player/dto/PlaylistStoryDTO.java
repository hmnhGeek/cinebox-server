package com.webvideoplayer.player.dto;

/** A playlist's story, its title, optional tagline and the mood of its music. A blank story removes it. */
public record PlaylistStoryDTO(String title, String tagline, String story, String mood) {
}
