package com.webvideoplayer.player.services.impl;

import com.webvideoplayer.player.ai.LlmProvider;
import com.webvideoplayer.player.ai.LlmProviderException;
import com.webvideoplayer.player.dto.AiSettingsDtos.ConfigResponse;
import com.webvideoplayer.player.dto.AiSettingsDtos.UpdateRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.regex.Pattern;

/**
 * Validates and applies changes to the AI assistant configuration.
 * A new API key is checked with Groq before it is saved.
 */
@Service
@RequiredArgsConstructor
public class AssistantConfigService {

    private static final Pattern GROQ_KEY_PATTERN =
            Pattern.compile("gsk_[A-Za-z0-9_-]{16,190}");

    private final AiSettingsService aiSettingsService;
    private final LlmProvider llmProvider;

    public ConfigResponse getConfig() {
        return aiSettingsService.getConfig();
    }

    public ConfigResponse update(UpdateRequest request) {
        if (request == null
                || (request.enabled() == null && request.apiKey() == null)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Nothing to update"
            );
        }

        if (request.apiKey() != null) {
            String apiKey = request.apiKey().trim();

            if (!GROQ_KEY_PATTERN.matcher(apiKey).matches()) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "That doesn't look like a Groq API key "
                                + "(it should start with gsk_)"
                );
            }

            verifyWithProvider(apiKey);
            aiSettingsService.setApiKey(apiKey);
        }

        if (request.enabled() != null) {
            aiSettingsService.setEnabled(request.enabled());
        }

        return aiSettingsService.getConfig();
    }

    public ConfigResponse clearApiKey() {
        aiSettingsService.clearApiKey();
        return aiSettingsService.getConfig();
    }

    private void verifyWithProvider(String apiKey) {
        try {
            llmProvider.verifyApiKey(apiKey);
        } catch (LlmProviderException e) {
            int status = e.getUpstreamStatus();

            if (status == 401 || status == 403) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Groq rejected this API key"
                );
            }

            // Network trouble or a Groq outage should not stop the user
            // from saving a well-formed key.
        }
    }
}
