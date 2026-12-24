package com.webvideoplayer.player.dto;

/** A sub-folder of a videos collection: its path, how to show it, and how many videos it holds. */
public record FolderDTO(String path, String label, long count) {
}
