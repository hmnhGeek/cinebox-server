package com.webvideoplayer.player.ai;

import java.util.List;

/**
 * Provider-neutral contract for a chat-completion language model.
 * The rest of CineBox depends only on this interface, so Groq can be
 * replaced by Ollama, OpenRouter or another provider without changes
 * to the assistant logic.
 */
public interface LlmProvider {

    /** True when the provider has everything it needs to be called. */
    boolean isConfigured();

    /**
     * Sends a conversation and returns the model's text reply.
     *
     * @param jsonMode asks the provider to return a single JSON object
     * @throws LlmProviderException when the provider cannot answer
     */
    String complete(List<LlmMessage> messages, boolean jsonMode);

    record LlmMessage(String role, String content) {

        public static LlmMessage system(String content) {
            return new LlmMessage("system", content);
        }

        public static LlmMessage user(String content) {
            return new LlmMessage("user", content);
        }

        public static LlmMessage assistant(String content) {
            return new LlmMessage("assistant", content);
        }
    }
}
