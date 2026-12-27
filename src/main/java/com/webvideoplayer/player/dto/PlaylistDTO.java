package com.webvideoplayer.player.dto;

import java.util.List;

public record PlaylistDTO(String id, String name, String description, boolean starred,
                          String storyTitle, String storyTagline, String story, String storyMood,
                          List<PlaylistEntryDTO> items) {
}
