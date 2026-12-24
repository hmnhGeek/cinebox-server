package com.webvideoplayer.player.dto;

import java.util.List;

/** Names to add to several videos at once. */
public record BulkDetails(List<String> ids, List<String> tags, List<String> people,
                          List<String> studios) {
}
