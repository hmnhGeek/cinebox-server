package com.webvideoplayer.player.dto;

import java.util.List;

/**
 * A studio as it is browsed. Movie thumbnails are filled in only when there is
 * no banner. A null position means the default framing.
 */
public record StudioBrowseDTO(
        String id,
        String name,
        long titleCount,
        String bannerUrl,
        Integer bannerPositionX,
        Integer bannerPositionY,
        List<String> thumbnailUrls
) {
}
