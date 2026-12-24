package com.webvideoplayer.player.dto;

import lombok.Data;

@Data
public class CreateCollectionRequest {
    private String title;
    private String folder;
    private String tagline;
    /** MOVIES (default) or VIDEOS. */
    private String type;
}