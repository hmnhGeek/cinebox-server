package com.webvideoplayer.player.dto;

import java.util.List;

/**
 * Request and response shapes for the AI assistant API.
 */
public final class AssistantDtos {

    private AssistantDtos() {
    }

    /** One earlier turn of the conversation. Role is "user" or "assistant". */
    public record ChatTurn(String role, String content) {
    }

    /**
     * @param playActorId when present, skips the language model and plays
     *                    a random movie featuring this person (used after
     *                    the user picks one of the offered choices)
     */
    public record ChatRequest(
            String message,
            List<ChatTurn> history,
            String playActorId
    ) {
    }

    /**
     * A recommended video with the model's short explanation.
     *
     * @param confidence HIGH, MEDIUM or LOW when identifying a movie from a
     *                   description; null for ordinary recommendations
     */
    public record ChatResult(
            VideoMetadata video,
            String reason,
            String confidence
    ) {

        public ChatResult(VideoMetadata video, String reason) {
            this(video, reason, null);
        }
    }

    /** A person the user can pick when a name is ambiguous. */
    public record ActorOption(
            String id,
            String name,
            String profileImageUrl,
            long movieCount
    ) {
    }

    /** One match the user can choose when importing a movie. */
    public record ImportCandidate(
            String id,
            String title,
            Integer year,
            String overview,
            /* Whether a picture of it can be shown. */
            boolean picture
    ) {
    }

    /**
     * A pending movie import awaiting the user's choice. The file path is
     * kept on the server under {@code token}; only the file name is sent.
     */
    public record ImportPlan(
            String token,
            String fileName,
            String collectionTitle,
            List<ImportCandidate> candidates
    ) {
    }

    /** The user's pick for a pending import. */
    public record ImportConfirmRequest(String token, String id) {
    }

    /**
     * @param action     NONE, PLAY (open {@code playTarget} now),
     *                   CLARIFY (ask the user to pick from {@code options}),
     *                   IMPORT_CONFIRM (show {@code importPlan})
     *                   or PHOTOS (show {@code photos})
     */
    public record ChatResponse(
            String reply,
            List<ChatResult> results,
            String action,
            ChatResult playTarget,
            List<ActorOption> options,
            ImportPlan importPlan,
            List<PhotoCard> photos,
            SlideshowRequest slideshow
    ) {

        public ChatResponse(String reply, List<ChatResult> results, String action, ChatResult playTarget,
                            List<ActorOption> options, ImportPlan importPlan) {
            this(reply, results, action, playTarget, options, importPlan, List.of(), null);
        }

        public static ChatResponse photos(String reply, List<PhotoCard> cards, SlideshowRequest slideshow) {
            return new ChatResponse(reply, List.of(), "PHOTOS", null, List.of(), null, cards, slideshow);
        }

        public ChatResponse(String reply, List<ChatResult> results) {
            this(reply, results, "NONE", null, List.of(), null);
        }

        public static ChatResponse play(String reply, ChatResult target) {
            return new ChatResponse(
                    reply, List.of(), "PLAY", target, List.of(), null
            );
        }

        public static ChatResponse clarify(
                String reply,
                List<ActorOption> options
        ) {
            return new ChatResponse(
                    reply, List.of(), "CLARIFY", null, options, null
            );
        }
    }

    /**
     * A photo collection or album offered in the chat.
     *
     * @param kind      COLLECTION or ALBUM
     * @param slideshow whether this folder has photos of its own to play
     */
    public record PhotoCard(
            String kind,
            String title,
            String meta,
            String collectionId,
            String path,
            com.webvideoplayer.player.photos.PhotoDtos.CoverDTO cover,
            boolean slideshow
    ) {
    }

    /**
     * @param start   whether there is only one album to play, so it can start at once
     * @param music   a track id, "off", or empty for the saved choice
     * @param seconds seconds per photo, or null for the saved choice
     */
    public record SlideshowRequest(boolean start, String music, Integer seconds) {
    }

    public record StatusResponse(boolean enabled) {
    }
}
