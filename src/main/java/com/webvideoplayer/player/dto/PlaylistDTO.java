package com.webvideoplayer.player.dto;

import java.util.List;

public record PlaylistDTO(String id, String name, String description,
                          List<PlaylistEntryDTO> items) {
}
