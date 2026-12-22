package com.webvideoplayer.player.auth;

import java.util.Set;

/** Puts someone on the test's thread, as the session filter does for a request. */
public final class SignedIn {

    private SignedIn() {
    }

    public static void admin() {
        CurrentUser.set(new Viewer(CurrentUser.FIRST_ADMIN_ID, "admin", "Admin", Role.ADMIN, false,
                Set.of(), Set.of()));
    }

    public static void member(Set<String> movieCollectionIds, Set<String> photoCollectionIds) {
        CurrentUser.set(new Viewer("member", "member", "Member", Role.MEMBER, false,
                movieCollectionIds, photoCollectionIds));
    }
}
