
package com.webvideoplayer.player.dto;

import java.util.List;

public record SearchSuggestionsResponse(
        String query,
        List<ActorBrowseDTO> actors,
        List<StudioSuggestion> studios,
        List<SearchSuggestionItem> results,
        boolean hasMore
) {
}
