package com.webvideoplayer.player.dto;

import java.util.List;

/** Tag, people and studio names already in use. */
public record NameSuggestions(List<String> tags, List<String> people, List<String> studios) {
}
