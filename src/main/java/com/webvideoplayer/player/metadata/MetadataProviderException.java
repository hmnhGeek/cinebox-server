package com.webvideoplayer.player.metadata;

/**
 * A failed call to a metadata provider. The message is written for the user and
 * never contains a key or other setting.
 */
public class MetadataProviderException extends RuntimeException {

    public enum Code {
        NOT_FOUND,
        AUTH_FAILED,
        RATE_LIMITED,
        QUOTA_EXHAUSTED,
        /** The source is refusing automated requests. */
        BLOCKED,
        UNAVAILABLE,
        /* The rest are decided by CineBox, never reported by a provider. */
        TIMEOUT,
        CRASHED,
        BAD_RESPONSE,
        NOT_INSTALLED,
        NOT_READY
    }

    private final Code code;
    private final Integer retryAfterSeconds;

    public MetadataProviderException(Code code, String message) {
        this(code, message, null);
    }

    public MetadataProviderException(Code code, String message, Integer retryAfterSeconds) {
        super(message);
        this.code = code;
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public Code getCode() {
        return code;
    }

    /** How long to wait before trying again, or null when unknown. */
    public Integer getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
