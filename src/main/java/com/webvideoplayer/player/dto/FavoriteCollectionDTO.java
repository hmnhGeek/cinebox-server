package com.webvideoplayer.player.dto;

/** A collection that holds favourites, for filtering the list. */
public record FavoriteCollectionDTO(String collectionId, String name, long count, String type) {
}
