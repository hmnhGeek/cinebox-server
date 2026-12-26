package com.webvideoplayer.player.dto;

import java.util.List;

/** What the Explore page features: a few studios and a few actors. */
public record ExploreDTO(
        List<StudioBrowseDTO> studios,
        List<Actor> actors
) {
    /** The tagline is the opening of the biography, or null. */
    public record Actor(
            String id, String name, long titleCount, String backdropUrl, String tagline) {
    }
}
