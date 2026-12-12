package com.webvideoplayer.player.tmdb;

/**
 * A failed call to TMDB. The message is written for the user and never
 * contains the API key.
 */
public class TmdbException extends RuntimeException {

    private final int upstreamStatus;

    public TmdbException(int upstreamStatus, String message) {
        super(message);
        this.upstreamStatus = upstreamStatus;
    }

    /** HTTP status returned by TMDB, or 0 when it could not be reached. */
    public int getUpstreamStatus() {
        return upstreamStatus;
    }
}
