package com.webvideoplayer.player.dto;

import java.util.List;

/** A playlist on the list page: how much is in it and a few posters for its cover. */
public record PlaylistSummaryDTO(String id, String name, int count, List<String> posterUrls) {
}
