package com.webvideoplayer.player.ai;

/**
 * Raised when a language-model provider cannot produce an answer.
 * Messages never contain credentials or request bodies.
 */
public class LlmProviderException extends RuntimeException {

    private final int upstreamStatus;

    public LlmProviderException(String message, int upstreamStatus) {
        super(message);
        this.upstreamStatus = upstreamStatus;
    }

    public LlmProviderException(String message, Throwable cause) {
        super(message, cause);
        this.upstreamStatus = 0;
    }

    /** HTTP status returned by the provider, or 0 for network failures. */
    public int getUpstreamStatus() {
        return upstreamStatus;
    }
}
