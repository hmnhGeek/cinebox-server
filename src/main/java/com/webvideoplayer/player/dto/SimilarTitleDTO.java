package com.webvideoplayer.player.dto;

/** One film in a "similar films" row: what a poster needs, and nothing else. */
public record SimilarTitleDTO(String id, String collectionId, String title, Integer year) {
}
