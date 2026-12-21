package com.webvideoplayer.player.services.impl;

import org.springframework.stereotype.Component;

/**
 * Who is making the request.
 *
 * <p>CineBox has no accounts yet, so everything belongs to one implicit
 * owner. Per-user features (favourites today) ask this class instead of
 * hard-coding the owner, so user management only has to change this one
 * place to give every account its own data.
 */
@Component
public class CurrentUser {

    /** The single implicit owner used until accounts exist. */
    public static final String LOCAL_OWNER = "local";

    public String id() {
        return LOCAL_OWNER;
    }
}
