package com.webvideoplayer.player.dto;

/**
 * A studio and its banner. The first banner fields are the picture the page
 * shows now; pictureId is set when it comes from a folder. The image fields
 * are the single uploaded picture, which is kept while a folder is in use.
 * A null position means the default framing.
 */
public record StudioDetailsDTO(
        String id,
        String name,
        String bannerUrl,
        Integer bannerPositionX,
        Integer bannerPositionY,
        String pictureId,
        boolean folderChosen,
        String imageUrl,
        Integer imagePositionX,
        Integer imagePositionY,
        String thumbnailUrl,
        boolean hasPictures
) {
}
