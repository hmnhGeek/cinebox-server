package com.webvideoplayer.player.dto;

import java.util.List;

/** The pictures for a playlist's card, in order; none lets CineBox pick. */
public record PlaylistCoverDTO(List<PlaylistCoverPickDTO> picks) {
}
