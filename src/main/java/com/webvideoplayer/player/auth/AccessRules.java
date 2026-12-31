package com.webvideoplayer.player.auth;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Who may call each endpoint, in one place.
 *
 * <p>A route that is not listed here is for administrators only, so a forgotten one is closed,
 * not open; a test also fails until every route has a line.
 */
public final class AccessRules {

    public enum Level {
        /** No sign-in needed. */
        PUBLIC,
        /** Signed in, even with a temporary password still to be changed. */
        OWN_ACCOUNT,
        MEMBER,
        ADMIN
    }

    /** What a named part of the request refers to; a member must be allowed to see it. */
    public enum Target {
        MOVIE_COLLECTION,
        PHOTO_COLLECTION,
        MEDIA_ITEM,
        PERSON
    }

    public record Guard(Target target, String parameter) {
    }

    public record Rule(Level level, List<Guard> guards) {
    }

    private static final Map<String, Rule> RULES = new LinkedHashMap<>();

    private static final Guard COLLECTION_ID = new Guard(Target.MOVIE_COLLECTION, "id");
    private static final Guard COLLECTION_PARAM = new Guard(Target.MOVIE_COLLECTION, "collectionId");
    private static final Guard MEDIA = new Guard(Target.MEDIA_ITEM, "mediaItemId");
    private static final Guard PHOTOS = new Guard(Target.PHOTO_COLLECTION, "id");
    private static final Guard PERSON = new Guard(Target.PERSON, "personId");

    static {
        open("GET /api/v1/auth/status");
        open("POST /api/v1/auth/setup");
        open("POST /api/v1/auth/login");
        open("POST /api/v1/auth/logout");
        open("POST /api/v1/auth/recover");
        admin("POST /api/v1/auth/recovery-code");
        admin("POST /api/v1/auth/recovery-code/saved");
        open("POST /api/v1/device/verify");
        rule(Level.OWN_ACCOUNT, "PUT /api/v1/auth/password");
        member("PUT /api/v1/auth/bio");

        admin("GET /api/v1/users");
        admin("GET /api/v1/users/username-available");
        admin("POST /api/v1/users");
        admin("PUT /api/v1/users/{id}");
        admin("DELETE /api/v1/users/{id}");
        admin("PUT /api/v1/users/{id}/password");
        admin("PUT /api/v1/users/{id}/access");
        admin("GET /api/v1/users/{id}/avatar");
        admin("PUT /api/v1/users/{id}/avatar");
        admin("DELETE /api/v1/users/{id}/avatar");
        member("GET /api/v1/about");
        member("GET /api/v1/auth/avatar");
        member("PUT /api/v1/auth/avatar");
        member("DELETE /api/v1/auth/avatar");

        // Movies
        member("GET /api/v1/collections");
        member("GET /api/v1/collections/{id}", COLLECTION_ID);
        member("GET /api/v1/collections/{id}/videos", COLLECTION_ID);
        member("GET /api/v1/collections/{id}/folders", COLLECTION_ID);
        member("GET /api/v1/collections/thumbnail", MEDIA);
        member("GET /api/v1/collections/preview", MEDIA);
        member("GET /api/v1/collections/poster", MEDIA);
        member("GET /api/v1/collections/video", MEDIA);
        member("GET /api/v1/collections/metadata", MEDIA);
        member("GET /api/v1/collections/backdrop", MEDIA);
        member("GET /api/v1/collections/hero-image", COLLECTION_PARAM);
        admin("POST /api/v1/collections");
        admin("DELETE /api/v1/collections/{id}");
        admin("POST /api/v1/collections/sync");
        admin("GET /api/v1/collections/sync-status");
        admin("GET /api/v1/collections/sync-jobs");
        admin("GET /api/v1/collections/previews");
        admin("POST /api/v1/collections/previews/generate");
        admin("POST /api/v1/collections/previews/start-all");
        admin("GET /api/v1/collections/{collectionId}/previews");
        admin("POST /api/v1/collections/{collectionId}/previews");
        admin("POST /api/v1/collections/{collectionId}/previews/cancel");
        member("GET /api/v1/collections/{collectionId}/videos/{mediaItemId}/gallery", COLLECTION_PARAM, MEDIA);
        member("GET /api/v1/collections/{collectionId}/videos/{mediaItemId}/gallery/{imageId}",
                COLLECTION_PARAM, MEDIA);
        member("GET /api/v1/media-items/{mediaItemId}/albums", MEDIA);
        admin("PUT /api/v1/media-items/{mediaItemId}/albums");
        admin("DELETE /api/v1/media-items/{mediaItemId}/albums");

        member("GET /api/v1/media-bar");
        member("GET /api/v1/media-items/{mediaItemId}/metadata", MEDIA);
        admin("PUT /api/v1/media-items/{mediaItemId}/metadata");
        admin("POST /api/v1/media-items/{mediaItemId}/find-details/search");
        admin("POST /api/v1/media-items/{mediaItemId}/find-details/preview");
        admin("GET /api/v1/media-items/{mediaItemId}/find-details/picture");
        admin("POST /api/v1/media-items/{mediaItemId}/find-details/apply");
        admin("POST /api/v1/media-items/bulk-details");
        admin("POST /api/v1/media-items/bulk-details/remove");
        admin("PUT /api/v1/collections/thumbnail");
        admin("POST /api/v1/media-items/{mediaItemId}/nfo/reimport");
        admin("POST /api/v1/media-items/{mediaItemId}/nfo/sync");
        admin("GET /api/v1/media-items/{mediaItemId}/nfo/status");
        member("GET /api/v1/media-items/{mediaItemId}/technical-info", MEDIA);
        admin("POST /api/v1/media-items/{mediaItemId}/technical-info/sync");

        member("GET /api/v1/playback/continue-watching");
        member("GET /api/v1/playback/summary");
        member("GET /api/v1/playback/media-items/{mediaItemId}/progress", MEDIA);
        member("PUT /api/v1/playback/media-items/{mediaItemId}/progress", MEDIA);
        member("DELETE /api/v1/playback/media-items/{mediaItemId}/progress", MEDIA);
        member("POST /api/v1/playback/media-items/{mediaItemId}/complete", MEDIA);
        member("GET /api/v1/playback/watched");

        member("GET /api/v1/media-items/{mediaItemId}/subtitles", MEDIA);
        member("GET /api/v1/media-items/{mediaItemId}/subtitles/{trackId}", MEDIA);
        admin("POST /api/v1/media-items/{mediaItemId}/subtitles");
        admin("POST /api/v1/assistant/subtitles/confirm");
        member("GET /api/v1/playback/subtitle-preferences");
        member("PUT /api/v1/playback/subtitle-preferences");
        member("GET /api/v1/media-items/{mediaItemId}/chapters", MEDIA);
        member("GET /api/v1/media-items/{mediaItemId}/bookmarks", MEDIA);
        member("POST /api/v1/media-items/{mediaItemId}/bookmarks", MEDIA);
        member("GET /api/v1/bookmarks/{bookmarkId}/frame");
        member("PUT /api/v1/bookmarks/{bookmarkId}");
        member("DELETE /api/v1/bookmarks/{bookmarkId}");

        member("GET /api/v1/diary");
        member("GET /api/v1/diary/years");
        member("GET /api/v1/diary/media-items/{mediaItemId}", MEDIA);
        member("PUT /api/v1/diary/media-items/{mediaItemId}/rating", MEDIA);
        member("DELETE /api/v1/diary/media-items/{mediaItemId}/rating", MEDIA);
        member("POST /api/v1/diary/media-items/{mediaItemId}/entries", MEDIA);
        member("PUT /api/v1/diary/entries/{entryId}");
        member("DELETE /api/v1/diary/entries/{entryId}");

        member("GET /api/v1/favorites");
        member("GET /api/v1/favorites/collections");
        member("GET /api/v1/favorites/ids");
        member("GET /api/v1/favorites/media-items/{mediaItemId}", MEDIA);
        member("PUT /api/v1/favorites/media-items/{mediaItemId}", MEDIA);
        member("DELETE /api/v1/favorites/media-items/{mediaItemId}", MEDIA);

        // Playlists: the service only ever finds the viewer's own.
        member("GET /api/v1/playlists");
        member("POST /api/v1/playlists");
        member("GET /api/v1/playlists/{playlistId}");
        member("PUT /api/v1/playlists/{playlistId}");
        member("DELETE /api/v1/playlists/{playlistId}");
        member("PUT /api/v1/playlists/{playlistId}/story");
        member("PUT /api/v1/playlists/{playlistId}/cover");
        member("PUT /api/v1/playlists/{playlistId}/star");
        member("DELETE /api/v1/playlists/{playlistId}/star");
        member("GET /api/v1/playlists/media-items/{mediaItemId}", MEDIA);
        member("PUT /api/v1/playlists/{playlistId}/media-items/{mediaItemId}", MEDIA);
        member("DELETE /api/v1/playlists/{playlistId}/media-items/{mediaItemId}", MEDIA);

        // Wishlist: the service only ever finds the viewer's own.
        member("GET /api/v1/wishlist");
        member("POST /api/v1/wishlist");
        member("POST /api/v1/wishlist/search");
        member("GET /api/v1/wishlist/search/{token}/{index}/picture");
        member("POST /api/v1/wishlist/from-search");
        member("GET /api/v1/wishlist/{entryId}");
        member("PUT /api/v1/wishlist/{entryId}");
        member("DELETE /api/v1/wishlist/{entryId}");
        member("GET /api/v1/wishlist/{entryId}/library");
        member("PUT /api/v1/wishlist/{entryId}/got");
        member("DELETE /api/v1/wishlist/{entryId}/got");
        member("POST /api/v1/wishlist/{entryId}/dismiss");
        member("GET /api/v1/wishlist/{entryId}/poster");
        member("GET /api/v1/wishlist/{entryId}/backdrop");

        member("GET /api/v1/search/suggestions");
        member("GET /api/v1/search/results");
        member("GET /api/v1/search/studios");
        member("GET /api/v1/discovery/actors");
        member("GET /api/v1/discovery/explore");
        member("GET /api/v1/discovery/studios");
        member("GET /api/v1/discovery/media-items/{mediaItemId}/similar", MEDIA);
        member("GET /api/v1/discovery/tags/{tagId}/videos");
        member("GET /api/v1/discovery/genres/{genreId}/videos");
        member("GET /api/v1/discovery/actors/{personId}/videos", PERSON);
        member("GET /api/v1/discovery/directors/{personId}/videos", PERSON);
        member("GET /api/v1/discovery/studios/{studioId}/videos");

        // These check for themselves that the studio has a film the viewer may see.
        member("GET /api/v1/studios/{studioId}");
        member("GET /api/v1/studios/{studioId}/banner");
        admin("PUT /api/v1/studios/{studioId}/banner");
        admin("PUT /api/v1/studios/{studioId}/banner/position");
        admin("PUT /api/v1/studios/{studioId}/banner/folder");
        admin("GET /api/v1/studio-imports");
        admin("DELETE /api/v1/studio-imports/{studioId}");
        admin("DELETE /api/v1/studios/{studioId}/banner/folder");
        admin("PUT /api/v1/studios/{studioId}/banner/folder/use");
        admin("GET /api/v1/studios/{studioId}/banner/pictures");
        admin("DELETE /api/v1/studios/{studioId}/banner/pictures");
        member("GET /api/v1/studios/{studioId}/banner/pictures/{pictureId}");
        admin("GET /api/v1/studios/{studioId}/banner/pictures/{pictureId}/position");
        admin("PUT /api/v1/studios/{studioId}/banner/pictures/{pictureId}/position");
        admin("PUT /api/v1/studios/{studioId}/banner/pictures/{pictureId}/excluded");
        member("GET /api/v1/studios/{studioId}/thumbnail");
        admin("PUT /api/v1/studios/{studioId}/thumbnail");
        admin("DELETE /api/v1/studios/{studioId}/thumbnail");
        admin("DELETE /api/v1/studios/{studioId}/banner");

        // People
        member("GET /api/v1/people/{personId}/profile", PERSON);
        member("GET /api/v1/people/{personId}/profile/image", PERSON);
        member("GET /api/v1/people/{personId}/profile/hero-image", PERSON);
        admin("PUT /api/v1/people/{personId}/profile");
        admin("DELETE /api/v1/people/{personId}/profile");
        admin("PUT /api/v1/people/{personId}/profile/image");
        admin("PUT /api/v1/people/{personId}/profile/hero-image");
        admin("PUT /api/v1/people/{personId}/profile/{imageType:image|hero-image}/from-album");
        admin("GET /api/v1/people/merge-preview");
        admin("POST /api/v1/people/{personId}/merge");

        // Photos
        member("GET /api/v1/photos/collections");
        member("GET /api/v1/photos/collections/{id}/albums", PHOTOS);
        member("GET /api/v1/photos/collections/{id}/browse", PHOTOS);
        member("GET /api/v1/photos/collections/{id}/images", PHOTOS);
        member("GET /api/v1/photos/collections/{id}/image", PHOTOS);
        member("GET /api/v1/photos/collections/{id}/labels", PHOTOS);
        member("GET /api/v1/photos/collections/{id}/album-labels", PHOTOS);
        member("GET /api/v1/photos/search");
        member("GET /api/v1/photos/settings");
        member("PUT /api/v1/photos/settings");
        member("GET /api/v1/photos/people/{personId}/albums", PERSON);
        member("GET /api/v1/photos/favorites");
        member("GET /api/v1/photos/favorites/keys");
        member("PUT /api/v1/photos/favorites");
        member("DELETE /api/v1/photos/favorites");
        admin("POST /api/v1/photos/collections");
        admin("PUT /api/v1/photos/collections/{id}");
        admin("DELETE /api/v1/photos/collections/{id}");
        admin("GET /api/v1/photos/statistics");
        admin("GET /api/v1/photos/thumbnails");
        admin("GET /api/v1/photos/collections/{id}/thumbnails");
        admin("POST /api/v1/photos/collections/{id}/thumbnails");
        admin("DELETE /api/v1/photos/collections/{id}/thumbnails");
        admin("POST /api/v1/photos/collections/{id}/labels");
        admin("GET /api/v1/photos/collections/{id}/label-suggestions");
        admin("POST /api/v1/photos/collections/{id}/label-names");

        // The service limits a member to their own display choices.
        member("GET /api/v1/settings");
        member("PUT /api/v1/settings");

        member("GET /api/v1/assistant/status");
        member("POST /api/v1/assistant/chat");
        admin("POST /api/v1/assistant/import/confirm");
        admin("POST /api/v1/movies/add/search");
        admin("POST /api/v1/movies/add/confirm");
        admin("GET /api/v1/movies/add/picture");
        admin("GET /api/v1/metadata-providers");
        admin("POST /api/v1/metadata-providers");
        admin("DELETE /api/v1/metadata-providers/{id}");
        admin("POST /api/v1/metadata-providers/{id}/approve");
        admin("POST /api/v1/metadata-providers/{id}/disable");
        admin("PUT /api/v1/metadata-providers/{id}/settings");
        admin("POST /api/v1/metadata-providers/{id}/test");
        admin("GET /api/v1/assistant/tmdb");
        admin("PUT /api/v1/assistant/tmdb");
        admin("DELETE /api/v1/assistant/tmdb");
        admin("GET /api/v1/assistant/config");
        admin("PUT /api/v1/assistant/config");
        admin("DELETE /api/v1/assistant/config/api-key");

        admin("GET /api/v1/dashboard");
        admin("GET /api/v1/dashboard/statistics");
        admin("GET /api/v1/dashboard/sync-all");
        admin("POST /api/v1/dashboard/sync-all");
        admin("GET /api/v1/folders");

        // Backup and restore. All also require this computer (BackupController); restore is open
        // to everyone only while CineBox has no account yet.
        admin("GET /api/v1/backup/status");
        admin("POST /api/v1/backup");
        admin("GET /api/v1/backup/download/{token}");
        open("GET /api/v1/backup/restore");
        open("POST /api/v1/backup/restore");
        open("POST /api/v1/backup/restore/confirm");
        open("POST /api/v1/backup/restore/restart");
        open("DELETE /api/v1/backup/restore");
    }

    private AccessRules() {
    }

    /** The rule for a method and the route pattern Spring matched, or null if none is written. */
    public static Rule find(String method, String pattern) {
        return RULES.get(("HEAD".equals(method) ? "GET" : method) + " " + pattern);
    }

    static Map<String, Rule> all() {
        return Map.copyOf(RULES);
    }

    private static void open(String route) {
        rule(Level.PUBLIC, route);
    }

    private static void member(String route, Guard... guards) {
        rule(Level.MEMBER, route, guards);
    }

    private static void admin(String route) {
        rule(Level.ADMIN, route);
    }

    private static void rule(Level level, String route, Guard... guards) {
        if (RULES.put(route, new Rule(level, List.of(guards))) != null) {
            throw new IllegalStateException("Two rules for " + route);
        }
    }
}
