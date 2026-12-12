package com.webvideoplayer.player.dto;

/** Request and response shapes for the TMDB settings. */
public final class TmdbDtos {

    private TmdbDtos() {
    }

    public record KeyRequest(String apiKey) {

        @Override
        public String toString() {
            return "KeyRequest[apiKey=****]";
        }
    }

    /** The key itself is never returned, only a masked hint. */
    public record ConfigResponse(boolean keyConfigured, String keyHint) {
    }
}
