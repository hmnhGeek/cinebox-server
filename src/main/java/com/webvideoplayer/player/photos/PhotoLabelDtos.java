package com.webvideoplayer.player.photos;

import com.webvideoplayer.player.photos.PhotoDtos.CoverDTO;

import java.util.List;

public final class PhotoLabelDtos {

    private PhotoLabelDtos() {
    }

    public record AlbumLabels(String path, String name, int photoCount, CoverDTO cover,
            List<String> people, List<String> tags) {
    }

    /** A name found on albums that matches no actor. */
    public record UnknownName(String name, int albums) {
    }

    public record CollectionLabels(String collectionId, String collectionName, List<AlbumLabels> albums,
            List<UnknownName> unknownNames, List<String> actors, List<String> tags) {
    }

    public record Suggestion(String name, List<String> paths) {
    }

    public record LabelRequest(List<String> paths, List<String> addPeople, List<String> addTags,
            List<String> removePeople, List<String> removeTags) {
    }

    public record NameDecision(String name, boolean create) {
    }

    /** {@code id} is null when the name is not an actor. */
    public record NamedPerson(String name, String id) {
    }

    /** The people and tags on one album. */
    public record OneAlbum(List<NamedPerson> people, List<String> tags) {
    }

    public record PersonAlbum(String collectionId, String collectionName, String path, String name,
            int photoCount, CoverDTO cover) {
    }
}
