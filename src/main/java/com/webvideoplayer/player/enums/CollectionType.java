package com.webvideoplayer.player.enums;

/**
 * The kinds of collection, and what each one supports. Code asks about an ability here rather
 * than about a particular kind, so a new kind is described in one place.
 */
public enum CollectionType {

    /** One folder per movie, with its pictures, preview and NFO beside it. */
    MOVIES(true, true),

    /** Video files kept directly in folders and sub-folders. */
    VIDEOS(false, false),

    /** Saved by a newer CineBox. It is listed, and nothing is scanned, written or removed. */
    UNKNOWN(false, false);

    private final boolean filmFeatures;
    private final boolean folderPerMovie;

    CollectionType(boolean filmFeatures, boolean folderPerMovie) {
        this.filmFeatures = filmFeatures;
        this.folderPerMovie = folderPerMovie;
    }

    /** Media bar, dashboard, statistics, Knox and TMDB import. */
    public boolean hasFilmFeatures() {
        return filmFeatures;
    }

    /** Each title owns its folder, so fixed names there (poster, preview, NFO, gallery) are its. */
    public boolean hasFolderPerMovie() {
        return folderPerMovie;
    }

    /** Empty means a collection saved before there was more than one kind. */
    public static CollectionType of(String saved) {
        if (saved == null || saved.isBlank()) {
            return MOVIES;
        }
        for (CollectionType type : values()) {
            if (type.name().equals(saved)) {
                return type;
            }
        }
        return UNKNOWN;
    }
}
