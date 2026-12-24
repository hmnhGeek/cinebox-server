package com.webvideoplayer.player.dto;

import java.util.List;

/**
 * What a change to several items did. {@code tagChanges} lists the films whose NFO file still
 * has to follow; an item that already was as asked is only counted.
 */
public record BulkResult(int updated, int unchanged, List<TagChange> tagChanges) {

    public record TagChange(String mediaItemId, List<String> added, List<String> removed) {
    }
}
