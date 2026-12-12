package com.webvideoplayer.player.dto;

/**
 * Request and response shapes for the AI assistant configuration API.
 *
 * The API key is write-only: it is never returned to the browser. Only a
 * masked hint (the last four characters) is exposed.
 */
public final class AiSettingsDtos {

    private AiSettingsDtos() {
    }

    /**
     * Partial update: any field left null is not changed.
     */
    public record UpdateRequest(Boolean enabled, String apiKey) {

        // Keep the key out of logs if this object is ever printed.
        @Override
        public String toString() {
            return "UpdateRequest[enabled=" + enabled
                    + ", apiKey=" + (apiKey == null ? "null" : "***") + "]";
        }
    }

    /**
     * @param enabled       the user's on/off switch
     * @param keyConfigured whether a usable API key exists
     * @param keySource     SETTINGS or NONE
     * @param keyHint       masked key, for example "gsk_••••9xYz", or null
     * @param active        true when the assistant is switched on AND has a
     *                      key, i.e. it is available in the app
     */
    public record ConfigResponse(
            boolean enabled,
            boolean keyConfigured,
            String keySource,
            String keyHint,
            boolean active
    ) {
    }
}
