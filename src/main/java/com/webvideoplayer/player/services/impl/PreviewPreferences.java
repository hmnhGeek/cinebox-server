package com.webvideoplayer.player.services.impl;

/** The user's choices that affect preview creation. */
public interface PreviewPreferences {

    /** Create missing previews automatically after a collection sync. */
    boolean autoCreateAfterSync();

    /** Encode two movies at a time instead of one. */
    boolean fasterCreation();
}
