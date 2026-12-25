package com.webvideoplayer.player.dto;

/**
 * A studio with the address of its custom banner, or null when it has none.
 * The position is the part of the picture to keep in view, in percent; null
 * means the default framing.
 */
public record StudioDetailsDTO(
        String id,
        String name,
        String bannerUrl,
        Integer bannerPositionX,
        Integer bannerPositionY) {
}
