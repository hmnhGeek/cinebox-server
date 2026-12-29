package com.webvideoplayer.player.dto;

import com.webvideoplayer.player.dto.AssistantDtos.ImportCandidate;

import java.util.List;
import java.util.Map;

/** What passes between the screen and "Find details". */
public final class FindDetailsDtos {

    private FindDetailsDtos() {
    }

    /** The matches for a search; {@code token} is null when there are none. */
    public record Matches(String token, String message, List<ImportCandidate> candidates) {
    }

    /**
     * One thing the chosen match can change.
     *
     * @param list     a list, which can be added to as well as replaced
     * @param selected taken unless the user says otherwise: only when nothing is there now
     */
    public record Row(String key, String label, boolean list,
                      List<String> current, List<String> found, boolean selected) {
    }

    public record Picture(String key, String label, boolean hasCurrent, boolean selected) {
    }

    public record Preview(String token, String title, List<Row> rows, List<Picture> pictures) {
    }

    public record PreviewRequest(String token, String candidateId) {
    }

    /**
     * @param take     the single values and pictures to apply
     * @param lists    "add" or "replace" for each list to change; the others are kept
     */
    public record ApplyRequest(String token, List<String> take, Map<String, String> lists) {
    }

    public record Applied(String message, VideoMetadata metadata) {
    }
}
