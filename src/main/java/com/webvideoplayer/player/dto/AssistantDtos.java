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

    /**
     * @param action     NONE, PLAY (open {@code playTarget} now) or
     *                   CLARIFY (ask the user to pick from {@code options})
     */
    public record ChatResponse(
            String reply,
            List<ChatResult> results,
            String action,
            ChatResult playTarget,
            List<ActorOption> options
    ) {

        public ChatResponse(String reply, List<ChatResult> results) {
            this(reply, results, "NONE", null, List.of());
        }

        public static ChatResponse play(String reply, ChatResult target) {
            return new ChatResponse(
                    reply, List.of(), "PLAY", target, List.of()
            );
        }

        public static ChatResponse clarify(
                String reply,
                List<ActorOption> options
        ) {
            return new ChatResponse(
                    reply, List.of(), "CLARIFY", null, options
            );
        }
    }

    public record StatusResponse(boolean enabled) {
    }
}
