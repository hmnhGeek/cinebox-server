package com.webvideoplayer.player.metadata;

/**
 * A failed call to a metadata provider. The message is written for the user and
 * never contains a key or other setting.
 */
public class MetadataProviderException extends RuntimeException {

    public enum Code {
        NOT_FOUND, AUTH_FAILED, RATE_LIMITED, UNAVAILABLE
    }

    private final Code code;

    public MetadataProviderException(Code code, String message) {
        super(message);
        this.code = code;
    }

    public Code getCode() {
        return code;
    }
}
