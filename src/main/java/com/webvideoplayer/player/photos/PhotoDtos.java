package com.webvideoplayer.player.photos;

import java.util.List;

public final class PhotoDtos {

    private PhotoDtos() {
    }

    /**
     * {@code description} is optional: leave it out to keep the current one, send an empty
     * string to remove it.
     */
    public record NameRequest(String name, String description) {
    }

    /** {@code name} is optional and defaults to the folder's own name. */
    public record CreateCollectionRequest(String name, String folder, String description) {
    }

    /** A photo that can be used as a cover: where it is and which file. */
    public record CoverDTO(String collectionId, String path, String imageId) {
    }

    /** A collection card: one folder, its albums (sub-folders) and a cover mix. */
    public record CollectionDTO(
            String id,
            String name,
            String folder,
            boolean available,
            String description,
            int albumCount,
            int photoCount,
            List<CoverDTO> covers) {
    }

    public record Crumb(String name, String path) {
    }

    /** A sub-folder, shown as an album card. */
    public record SubAlbumDTO(
            String path,
            String name,
            int photoCount,
            int subAlbumCount,
            long modifiedAt,
            List<CoverDTO> covers) {
    }

    /** What is inside one folder of a collection: its sub-folders (albums) and how many photos it holds. */
    public record BrowseDTO(
            String collectionId,
            String collectionName,
            String collectionDescription,
            String path,
            String name,
            List<Crumb> breadcrumb,
            int photoCount,
            List<SubAlbumDTO> albums,
            List<CoverDTO> covers) {
    }

    public record ImageDTO(
            String id,
            String name,
            int width,
            int height,
            long sizeBytes,
            long modifiedAt) {
    }

    public record ImagePageDTO(
            int page,
            int size,
            long totalImages,
            int totalPages,
            boolean hasNext,
            List<ImageDTO> images) {
    }

    // ---- statistics ----

    public record CollectionStat(String id, String name, int albums, long photos, long sizeBytes) {
    }

    public record AlbumStat(String collectionId, String collectionName, String path, String name,
            long photos, long sizeBytes) {
    }

    /** Totals over all photo collections that can be reached. */
    public record PhotoStatsDTO(
            int collections,
            int albums,
            long photos,
            long sizeBytes,
            List<CollectionStat> perCollection,
            List<AlbumStat> biggestAlbums,
            boolean counting,
            boolean partial) {
    }

    // ---- thumbnails task ----

    /** Progress of preparing the thumbnails of one collection. */
    public record ThumbnailJobDTO(
            String collectionId,
            String collectionName,
            String state,
            long total,
            long done,
            long failed) {
    }

    // ---- search ----

    public record CollectionHit(String id, String name, int albumCount, int photoCount, CoverDTO cover) {
    }

    public record AlbumHit(String collectionId, String collectionName, String path, String name,
            int photoCount, CoverDTO cover) {
    }

    /** Every album of one collection; {@code reading} while the folders are still being read. */
    public record AlbumListDTO(List<AlbumHit> albums, boolean reading) {
    }

    public record PhotoHit(String collectionId, String collectionName, String path, String albumName,
            String imageId, String name) {
    }

    public record PhotoSearchDTO(
            String query,
            List<CollectionHit> collections,
            List<AlbumHit> albums,
            List<PhotoHit> photos,
            boolean truncated,
            boolean reading) {
    }

    // ---- settings ----

    /** Photo preferences. Every field is optional when updating. */
    public record PhotoSettingsDTO(
            Integer slideshowSeconds,
            String slideshowMusic,
            Integer slideshowVolume,
            String density,
            Boolean showOnHome) {
    }
}
