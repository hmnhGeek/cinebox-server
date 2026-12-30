package com.webvideoplayer.player.controllers;

import com.webvideoplayer.player.dto.AiSettingsDtos.ConfigResponse;
import com.webvideoplayer.player.dto.AiSettingsDtos.UpdateRequest;
import com.webvideoplayer.player.dto.AssistantDtos.ChatRequest;
import com.webvideoplayer.player.dto.AssistantDtos.ChatResponse;
import com.webvideoplayer.player.dto.AssistantDtos.ImportConfirmRequest;
import com.webvideoplayer.player.dto.TmdbDtos;
import com.webvideoplayer.player.dto.AssistantDtos.StatusResponse;
import com.webvideoplayer.player.services.impl.AssistantConfigService;
import com.webvideoplayer.player.services.impl.AssistantService;
import com.webvideoplayer.player.services.impl.TmdbSettingsService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/assistant")
@RequiredArgsConstructor
public class AssistantController {

    private final AssistantService assistantService;
    private final com.webvideoplayer.player.services.impl.SubtitleImportService subtitleImportService;
    private final AssistantConfigService configService;
    private final TmdbSettingsService tmdbSettingsService;

    /*
     * Lets the UI hide the assistant unless it is switched on and has
     * an API key.
     */
    @GetMapping("/status")
    public StatusResponse getStatus() {
        return new StatusResponse(assistantService.isEnabled());
    }

    /*
     * Natural-language library search.
     *
     * POST /api/v1/assistant/chat
     * { "message": "...", "history": [ { "role": "user", "content": "..." } ] }
     */
    @PostMapping("/chat")
    public ChatResponse chat(@RequestBody ChatRequest request) {
        return assistantService.chat(request);
    }

    /*
     * The user picked a TMDB match for a pending movie import.
     */
    @PostMapping("/import/confirm")
    public ChatResponse confirmImport(
            @RequestBody ImportConfirmRequest request
    ) {
        return assistantService.confirmImport(request);
    }

    public record SubtitleConfirmRequest(String token, String id, String language) {
    }

    /* The user picked the film a subtitle file is for. */
    @PostMapping("/subtitles/confirm")
    public ChatResponse confirmSubtitle(@RequestBody SubtitleConfirmRequest request) {
        return subtitleImportService.confirm(request.token(), request.id(), request.language());
    }

    /* TMDB API key (used for importing movies). Write-only. */
    @GetMapping("/tmdb")
    public TmdbDtos.ConfigResponse getTmdbConfig() {
        return tmdbSettingsService.getConfig();
    }

    @PutMapping("/tmdb")
    public TmdbDtos.ConfigResponse saveTmdbKey(
            @RequestBody TmdbDtos.KeyRequest request
    ) {
        return tmdbSettingsService.saveKey(
                request == null ? null : request.apiKey()
        );
    }

    @DeleteMapping("/tmdb")
    public TmdbDtos.ConfigResponse clearTmdbKey() {
        return tmdbSettingsService.clearKey();
    }

    /*
     * Settings page: current on/off state and a masked key hint.
     * The API key itself is never returned.
     */
    @GetMapping("/config")
    public ConfigResponse getConfig() {
        return configService.getConfig();
    }

    /*
     * PUT /api/v1/assistant/config
     * { "enabled": true, "apiKey": "gsk_..." }   (both fields optional)
     */
    @PutMapping("/config")
    public ConfigResponse updateConfig(@RequestBody UpdateRequest request) {
        return configService.update(request);
    }

    @DeleteMapping("/config/api-key")
    public ConfigResponse clearApiKey() {
        return configService.clearApiKey();
    }

    /*
     * Spring hides exception messages by default. These messages are
     * written for users and never contain secrets, so this controller
     * returns them to let the Settings page explain what went wrong.
     */
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, Object>> handleStatus(
            ResponseStatusException e
    ) {
        return ResponseEntity.status(e.getStatusCode()).body(Map.of(
                "status", e.getStatusCode().value(),
                "message", e.getReason() == null ? "" : e.getReason()
        ));
    }
}
