package com.webvideoplayer.player.auth;

import java.util.Set;

/**
 * The signed-in person, as resolved for one request. The collection sets say what a member was
 * given; they are not consulted for an administrator.
 */
public record Viewer(
        String userId,
        String username,
        String displayName,
        Role role,
        boolean mustChangePassword,
        Set<String> movieCollectionIds,
        Set<String> photoCollectionIds
) {

    public boolean isAdmin() {
        return role == Role.ADMIN;
    }
}
