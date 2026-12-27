package com.webvideoplayer.player.dto;

import java.util.List;

/** A playlist on the list page: how much is in it, its picture, and whether it has a star. */
public record PlaylistSummaryDTO(String id, String name, int count, List<String> posterUrls,
                                 boolean starred, boolean hasStory,
                                 List<PlaylistCoverPickDTO> coverPicks) {
}
