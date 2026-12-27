package com.webvideoplayer.player.dto;

import java.util.List;

public record PlaylistDTO(String id, String name, String description,
                          String story, String storyMood,
                          List<PlaylistEntryDTO> items) {
}
