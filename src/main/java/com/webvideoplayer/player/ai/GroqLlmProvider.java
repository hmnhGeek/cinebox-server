package com.webvideoplayer.player.ai;

import com.webvideoplayer.player.services.impl.AiSettingsService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Groq implementation of {@link LlmProvider}, using Groq's
 * OpenAI-compatible chat completions API.
 *
 * The API key comes only from the Settings page and is never logged or
 * returned to callers.
 */
@Slf4j
@Component
public class GroqLlmProvider implements LlmProvider {

    private final AiSettingsService aiSettings;
    private final String model;
    private final RestClient client;

    public GroqLlmProvider(
            AiSettingsService aiSettings,
            @Value("${cinebox.ai.groq.base-url:https://api.groq.com/openai/v1}")
            String baseUrl,
            @Value("${cinebox.ai.groq.model:openai/gpt-oss-120b}")
            String model,
            @Value("${cinebox.ai.groq.timeout-seconds:30}")
            int timeoutSeconds
    ) {
        this.aiSettings = aiSettings;
        this.model = model;

        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();

        JdkClientHttpRequestFactory requestFactory =
                new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(timeoutSeconds));

        this.client = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(requestFactory)
                .build();
    }

    @Override
    public boolean isConfigured() {
        return aiSettings.isActive();
    }

    @Override
    public void verifyApiKey(String apiKey) {
        try {
            client.get()
                    .uri("/models")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientResponseException e) {
            throw new LlmProviderException(
                    "The AI provider rejected the key.",
                    e.getStatusCode().value()
            );
        } catch (RestClientException e) {
            throw new LlmProviderException(
                    "The AI provider could not be reached.", e
            );
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public String complete(List<LlmMessage> messages, boolean jsonMode) {
        String apiKey = aiSettings.isEnabled()
                ? aiSettings.getApiKey().orElse("")
                : "";

        if (apiKey.isEmpty()) {
            throw new LlmProviderException(
                    "The AI provider is not configured.", 0
            );
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("temperature", 0.2);
        // Reasoning models spend part of this budget on hidden thinking.
        body.put("max_tokens", 2500);
        body.put(
                "messages",
                messages.stream()
                        .map(message -> Map.of(
                                "role", message.role(),
                                "content", message.content()
                        ))
                        .toList()
        );

        if (jsonMode) {
            body.put("response_format", Map.of("type", "json_object"));
        }

        try {
            Map<String, Object> response = client.post()
                    .uri("/chat/completions")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(Map.class);

            if (response == null
                    || !(response.get("choices") instanceof List<?> choices)
                    || choices.isEmpty()
                    || !(choices.getFirst() instanceof Map<?, ?> choice)
                    || !(choice.get("message") instanceof Map<?, ?> message)
                    || !(message.get("content") instanceof String content)
                    || content.isBlank()) {
                throw new LlmProviderException(
                        "The AI provider returned an empty response.", 0
                );
            }

            return content;

        } catch (RestClientResponseException e) {
            // Log Groq's error text only: never the request, headers or key.
            String detail = e.getResponseBodyAsString();
            log.warn(
                    "Groq request failed with HTTP {}: {}",
                    e.getStatusCode().value(),
                    detail.length() > 300 ? detail.substring(0, 300) : detail
            );
            throw new LlmProviderException(
                    "The AI provider rejected the request.",
                    e.getStatusCode().value()
            );
        } catch (RestClientException e) {
            log.warn("Groq request failed: {}", e.getClass().getSimpleName());
            throw new LlmProviderException(
                    "The AI provider could not be reached.", e
            );
        }
    }
}
