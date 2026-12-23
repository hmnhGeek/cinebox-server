package com.webvideoplayer.player.auth;

import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Who is making the request, and which collections they may see.
 *
 * <p>Set by {@link SessionFilter} for the length of one request. Background work has no viewer:
 * anything that asks what "the viewer" may see then fails, so a forgotten caller cannot quietly
 * show everything. Background work uses the explicit "all collections" methods instead.
 */
@Component
public class CurrentUser {

    /** The id of the first administrator, which owns everything saved before there were accounts. */
    public static final String FIRST_ADMIN_ID = "local";

    private static final ThreadLocal<Viewer> VIEWER = new ThreadLocal<>();

    public static void set(Viewer viewer) {
        VIEWER.set(viewer);
    }

    public static void clear() {
        VIEWER.remove();
    }

    public Optional<Viewer> find() {
        return Optional.ofNullable(VIEWER.get());
    }

    public Viewer require() {
        Viewer viewer = VIEWER.get();
        if (viewer == null) {
            throw new IllegalStateException("No signed-in user on this thread");
        }
        return viewer;
    }

    public String id() {
        return require().userId();
    }

    public boolean isAdmin() {
        return require().isAdmin();
    }

    public boolean maySeeMovieCollection(String collectionId) {
        Viewer viewer = require();
        return viewer.isAdmin() || viewer.movieCollectionIds().contains(collectionId);
    }

    public boolean maySeePhotoCollection(String collectionId) {
        Viewer viewer = require();
        return viewer.isAdmin() || viewer.photoCollectionIds().contains(collectionId);
    }
}
