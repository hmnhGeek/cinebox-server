package com.webvideoplayer.player.metadata;

import java.util.List;
import java.util.Optional;

/**
 * A source of film details. The rest of CineBox knows only this, so it does the
 * searching, choosing and writing the same way whatever the source is.
 *
 * A provider only answers questions: it never touches the library. A call that
 * fails throws {@link MetadataProviderException}.
 */
public interface MetadataProvider {

    /** Short, stable and file-name safe. Recorded in the NFO as the origin of the details. */
    String id();

    /** As shown to people. */
    String name();

    /** Why this provider can't be used yet, written for the user; empty when it can. */
    Optional<String> notReadyReason();

    List<SearchResult> search(String title, Integer year);

    MovieDetails details(String itemId);

    /** The picture's bytes (JPEG or PNG), or null when there is none to use. */
    byte[] image(String reference, ImageKind kind);

    enum ImageKind {
        POSTER, BACKDROP
    }
}
