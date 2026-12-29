package com.webvideoplayer.player.tmdb;

import com.webvideoplayer.player.metadata.MetadataProviderException;

/**
 * A failed call to TMDB. The message is written for the user and never
 * contains the API key.
 */
public class TmdbException extends MetadataProviderException {

    private final int upstreamStatus;

    public TmdbException(int upstreamStatus, String message) {
        super(codeFor(upstreamStatus), message);
        this.upstreamStatus = upstreamStatus;
    }

    /** HTTP status returned by TMDB, or 0 when it could not be reached. */
    public int getUpstreamStatus() {
        return upstreamStatus;
    }

    private static Code codeFor(int status) {
        return switch (status) {
            case 401, 403 -> Code.AUTH_FAILED;
            case 404 -> Code.NOT_FOUND;
            case 429 -> Code.RATE_LIMITED;
            default -> Code.UNAVAILABLE;
        };
    }
}
