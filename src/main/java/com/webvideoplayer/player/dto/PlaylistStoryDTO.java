package com.webvideoplayer.player.dto;

/** A playlist's story and the mood of the music it is read with. A blank story removes it. */
public record PlaylistStoryDTO(String story, String mood) {
}
