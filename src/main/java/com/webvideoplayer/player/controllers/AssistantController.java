package com.webvideoplayer.player.controllers;

import com.webvideoplayer.player.dto.AssistantDtos.ChatRequest;
import com.webvideoplayer.player.dto.AssistantDtos.ChatResponse;
import com.webvideoplayer.player.dto.AssistantDtos.StatusResponse;
import com.webvideoplayer.player.services.impl.AssistantService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/assistant")
@RequiredArgsConstructor
public class AssistantController {

    private final AssistantService assistantService;

    /*
     * Lets the UI hide the assistant when no API key is configured.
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
}
